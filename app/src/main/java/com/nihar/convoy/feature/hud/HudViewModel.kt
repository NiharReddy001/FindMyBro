package com.nihar.convoy.feature.hud

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.nihar.convoy.core.audio.ConvoyAudioCueManager
import com.nihar.convoy.core.audio.ConvoyCueType
import com.nihar.convoy.core.location.FilteredLocation
import com.nihar.convoy.core.location.LocationCadence
import com.nihar.convoy.core.location.toRiderTelemetry
import com.nihar.convoy.core.model.CameraMode
import com.nihar.convoy.core.model.ConnectionHealth
import com.nihar.convoy.core.model.ConvoyConstants
import com.nihar.convoy.core.model.ConvoyRoom
import com.nihar.convoy.core.model.ConvoyTransport
import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.GeoPoint
import com.nihar.convoy.core.model.PresenceStatus
import com.nihar.convoy.core.model.QuickSignal
import com.nihar.convoy.core.model.RiderState
import com.nihar.convoy.core.model.SignalType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates the live monochrome OLED HUD:
 * - Room snapshot projection + 1s presence staleness ageing (`LIVE`/`STALE`/`LOST`)
 * - 6s transient signal banner & audio cue dispatch (without HFP/SCO)
 * - `FOLLOW` / `ALL` / `FREE_PAN` camera state machine
 * - Forwarding filtered GPS fixes to the active [ConvoyTransport]
 */
class HudViewModel(
    private val transport: ConvoyTransport,
    private val audioCueManager: ConvoyAudioCueManager,
    private val isDemoMode: Boolean,
    private val hasLocationPermission: Boolean,
    private val batteryProvider: () -> Int?,
    private val onLeaveCompleted: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        HudUiState(
            isDemoMode = isDemoMode,
            isMuted = audioCueManager.isMuted.value,
            hasLocationPermission = hasLocationPermission,
            connectionHealth = transport.connectionHealth.value,
        ),
    )
    val uiState: StateFlow<HudUiState> = _uiState.asStateFlow()

    private val previousPresence = mutableMapOf<String, PresenceStatus>()
    private var lastHealth: ConnectionHealth? = null
    private var seenInitialSnapshot = false
    private var bannerJob: Job? = null
    private var signalFlashJob: Job? = null
    private var cameraSeq: Long = 0L
    private var isLeaving = false

    init {
        observeRoom()
        observeSignals()
        observeErrors()
        observeHealth()
        observeAudioMute()
        startPresenceTicker()
    }

    private fun observeRoom() {
        viewModelScope.launch {
            transport.roomState.collect { room ->
                if (room != null) {
                    applyRoomSnapshot(room, clock(), emitCameraFollow = true)
                }
            }
        }
    }

    private fun observeSignals() {
        viewModelScope.launch {
            transport.signals.collect { signal ->
                showSignalBanner(signal)
                audioCueManager.playSignalCue(signal.type)
            }
        }
    }

    private fun observeErrors() {
        viewModelScope.launch {
            transport.errors.collect { err ->
                _uiState.update { it.copy(lastError = err.message) }
            }
        }
    }

    private fun observeHealth() {
        viewModelScope.launch {
            transport.connectionHealth.collect { health ->
                val prev = lastHealth
                lastHealth = health
                if (prev != null && prev != health && !isLeaving) {
                    when {
                        health == ConnectionHealth.CONNECTED && prev != ConnectionHealth.CONNECTED ->
                            audioCueManager.playCue(ConvoyCueType.CONNECTED)
                        (health == ConnectionHealth.DISCONNECTED || health == ConnectionHealth.ERROR) &&
                            prev == ConnectionHealth.CONNECTED ->
                            audioCueManager.playCue(ConvoyCueType.DISCONNECTED)
                    }
                }
                _uiState.update { it.copy(connectionHealth = health) }
            }
        }
    }

    private fun observeAudioMute() {
        viewModelScope.launch {
            audioCueManager.isMuted.collect { muted ->
                _uiState.update { it.copy(isMuted = muted) }
            }
        }
    }

    private fun startPresenceTicker() {
        viewModelScope.launch {
            while (isActive) {
                delay(1_000L)
                val room = transport.roomState.value ?: continue
                applyRoomSnapshot(room, clock(), emitCameraFollow = false)
            }
        }
    }

    private fun applyRoomSnapshot(
        room: ConvoyRoom,
        nowMs: Long,
        emitCameraFollow: Boolean,
    ) {
        val selfId = room.session.riderId
        val items = room.riders.values
            .map { rider -> toDisplayItem(rider, nowMs) }
            .sortedWith(
                compareByDescending<RiderDisplayItem> { it.isSelf }
                    .thenByDescending { it.isLeader }
                    .thenBy { it.presence.ordinal }
                    .thenBy { it.distanceFromSelfMeters ?: Double.MAX_VALUE }
                    .thenBy { it.callsign },
            )

        if (seenInitialSnapshot) {
            for (item in items) {
                if (item.isSelf) continue
                val prev = previousPresence[item.riderId]
                if (prev != null && prev != item.presence) {
                    when {
                        prev == PresenceStatus.LIVE && item.presence == PresenceStatus.STALE ->
                            audioCueManager.playCue(ConvoyCueType.RIDER_STALE)
                        item.presence == PresenceStatus.LOST ->
                            audioCueManager.playCue(ConvoyCueType.RIDER_LOST)
                    }
                }
            }
        }
        seenInitialSnapshot = true
        previousPresence.clear()
        for (item in items) {
            previousPresence[item.riderId] = item.presence
        }

        val selfItem = items.firstOrNull { it.isSelf }
        val liveCount = items.count { it.presence == PresenceStatus.LIVE }

        val followTarget = if (emitCameraFollow && _uiState.value.cameraMode == CameraMode.FOLLOW) {
            selfItem ?: items.firstOrNull { it.presence == PresenceStatus.LIVE } ?: items.firstOrNull()
        } else {
            null
        }

        val nextCameraCmd = if (followTarget != null) {
            CameraCommand.FollowTarget(
                sequence = ++cameraSeq,
                lat = followTarget.lat,
                lng = followTarget.lng,
                bearingDeg = followTarget.bearingDeg,
            )
        } else {
            null
        }

        _uiState.update { current ->
            current.copy(
                roomCode = room.roomCode,
                selfRiderId = selfId,
                riders = items,
                liveRiderCount = liveCount,
                totalRiderCount = items.size,
                spreadMeters = room.spreadMeters,
                selfSpeedMps = selfItem?.speedMps,
                selfHeadingLabel = selfItem?.let { GeoMath.cardinalDirection(it.bearingDeg) } ?: "--",
                connectionHealth = room.connectionHealth,
                cameraCommand = nextCameraCmd ?: current.cameraCommand,
                lastError = if (room.connectionHealth == ConnectionHealth.CONNECTED) null else current.lastError,
            )
        }
    }

    private fun toDisplayItem(rider: RiderState, nowMs: Long): RiderDisplayItem {
        val t = rider.telemetry
        val ageMs = (nowMs - t.timestampMs).coerceAtLeast(0L)
        return RiderDisplayItem(
            riderId = rider.riderId,
            callsign = rider.callsign,
            lat = t.lat,
            lng = t.lng,
            speedMps = t.speedMps,
            bearingDeg = t.bearingDeg,
            isLeader = rider.isLeader,
            isSelf = rider.isSelf,
            presence = PresenceStatus.fromAgeMs(ageMs),
            ageMs = ageMs,
            distanceFromSelfMeters = rider.distanceFromSelfMeters,
            batteryPercent = t.batteryPercent,
            isEcoThermal = t.isEcoThermal,
        )
    }

    private fun showSignalBanner(signal: QuickSignal) {
        val now = clock()
        val room = transport.roomState.value
        val selfId = room?.session?.riderId
        val distanceMeters = if (signal.riderId == selfId) {
            null
        } else {
            val selfTelemetry = room?.selfRider?.telemetry
            val targetLat = signal.lat ?: room?.riders?.get(signal.riderId)?.telemetry?.lat
            val targetLng = signal.lng ?: room?.riders?.get(signal.riderId)?.telemetry?.lng
            if (selfTelemetry != null && targetLat != null && targetLng != null) {
                GeoMath.haversineDistanceMeters(selfTelemetry.lat, selfTelemetry.lng, targetLat, targetLng)
            } else {
                room?.riders?.get(signal.riderId)?.distanceFromSelfMeters
            }
        }

        val banner = SignalBannerState(
            id = signal.id,
            riderId = signal.riderId,
            callsign = signal.callsign,
            type = signal.type,
            lat = signal.lat ?: room?.riders?.get(signal.riderId)?.telemetry?.lat,
            lng = signal.lng ?: room?.riders?.get(signal.riderId)?.telemetry?.lng,
            distanceMeters = distanceMeters,
            shownAtMs = now,
            expiresAtMs = now + ConvoyConstants.SIGNAL_BANNER_DURATION_MS,
        )
        _uiState.update { it.copy(activeBanner = banner) }

        bannerJob?.cancel()
        bannerJob = viewModelScope.launch {
            delay(ConvoyConstants.SIGNAL_BANNER_DURATION_MS)
            _uiState.update { current ->
                if (current.activeBanner?.id == banner.id) current.copy(activeBanner = null) else current
            }
        }
    }

    fun onLocationFix(fix: FilteredLocation) {
        val room = transport.roomState.value ?: return
        val telemetry = fix.toRiderTelemetry(
            riderId = room.session.riderId,
            callsign = room.session.callsign,
            batteryPercent = batteryProvider(),
            isEcoThermal = _uiState.value.isEcoThermal,
        )
        viewModelScope.launch {
            transport.sendTelemetry(telemetry)
        }
    }

    fun onThermalCadenceChanged(cadence: LocationCadence) {
        _uiState.update { it.copy(isEcoThermal = cadence.isEcoThermal) }
    }

    fun onToggleMute() {
        audioCueManager.toggleMute()
    }

    fun onSendSignal(type: SignalType) {
        val self = _uiState.value.riders.firstOrNull { it.isSelf }
        _uiState.update { it.copy(lastSentSignalType = type) }
        signalFlashJob?.cancel()
        signalFlashJob = viewModelScope.launch {
            delay(380L)
            _uiState.update { it.copy(lastSentSignalType = null) }
        }
        viewModelScope.launch {
            transport.sendSignal(
                type = type,
                lat = self?.lat,
                lng = self?.lng,
            )
        }
    }

    fun onCameraModeButtonTap() {
        val state = _uiState.value
        when (state.cameraMode) {
            CameraMode.FOLLOW -> {
                val points = state.riders.map { GeoPoint(it.lat, it.lng) }
                _uiState.update {
                    it.copy(
                        cameraMode = CameraMode.ALL,
                        cameraCommand = if (points.isNotEmpty()) {
                            CameraCommand.FitBounds(sequence = ++cameraSeq, points = points)
                        } else {
                            it.cameraCommand
                        },
                    )
                }
            }
            CameraMode.ALL, CameraMode.FREE_PAN -> {
                val target = state.riders.firstOrNull { it.isSelf }
                    ?: state.riders.firstOrNull { it.presence == PresenceStatus.LIVE }
                    ?: state.riders.firstOrNull()
                _uiState.update {
                    it.copy(
                        cameraMode = CameraMode.FOLLOW,
                        cameraCommand = target?.let { rider ->
                            CameraCommand.FollowTarget(
                                sequence = ++cameraSeq,
                                lat = rider.lat,
                                lng = rider.lng,
                                bearingDeg = rider.bearingDeg,
                            )
                        } ?: it.cameraCommand,
                    )
                }
            }
        }
    }

    fun onManualMapPan() {
        if (_uiState.value.cameraMode != CameraMode.FREE_PAN) {
            _uiState.update { it.copy(cameraMode = CameraMode.FREE_PAN) }
        }
    }

    fun onFocusRider(riderId: String) {
        val target = _uiState.value.riders.firstOrNull { it.riderId == riderId } ?: return
        _uiState.update {
            it.copy(
                cameraMode = CameraMode.FREE_PAN,
                isRiderSheetOpen = false,
                cameraCommand = CameraCommand.FocusPoint(
                    sequence = ++cameraSeq,
                    lat = target.lat,
                    lng = target.lng,
                ),
            )
        }
    }

    fun onBannerTapped() {
        val banner = _uiState.value.activeBanner ?: return
        val lat = banner.lat
        val lng = banner.lng
        if (lat != null && lng != null) {
            _uiState.update {
                it.copy(
                    cameraMode = CameraMode.FREE_PAN,
                    cameraCommand = CameraCommand.FocusPoint(
                        sequence = ++cameraSeq,
                        lat = lat,
                        lng = lng,
                    ),
                )
            }
        } else {
            onFocusRider(banner.riderId)
        }
    }

    fun onOpenRiderSheet() {
        _uiState.update { it.copy(isRiderSheetOpen = true) }
    }

    fun onDismissRiderSheet() {
        _uiState.update { it.copy(isRiderSheetOpen = false) }
    }

    fun onLeaveRide() {
        if (isLeaving) return
        isLeaving = true
        viewModelScope.launch {
            runCatching { transport.leaveRoom() }
            onLeaveCompleted()
        }
    }

    class Factory(
        private val transport: ConvoyTransport,
        private val audioCueManager: ConvoyAudioCueManager,
        private val isDemoMode: Boolean,
        private val hasLocationPermission: Boolean,
        private val batteryProvider: () -> Int?,
        private val onLeaveCompleted: () -> Unit,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(HudViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return HudViewModel(
                transport = transport,
                audioCueManager = audioCueManager,
                isDemoMode = isDemoMode,
                hasLocationPermission = hasLocationPermission,
                batteryProvider = batteryProvider,
                onLeaveCompleted = onLeaveCompleted,
            ) as T
        }
    }
}
