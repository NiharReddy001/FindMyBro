package com.nihar.convoy.data.transport

import com.nihar.convoy.core.model.ConnectionHealth
import com.nihar.convoy.core.model.ConvoyConstants
import com.nihar.convoy.core.model.ConvoyRoom
import com.nihar.convoy.core.model.ConvoyTransport
import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.GeoPoint
import com.nihar.convoy.core.model.QuickSignal
import com.nihar.convoy.core.model.RiderTelemetry
import com.nihar.convoy.core.model.RoomSession
import com.nihar.convoy.core.model.SignalType
import com.nihar.convoy.core.model.TransportError
import com.nihar.convoy.core.model.TransportException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Offline simulated [ConvoyTransport] driving 3 riders along a continuous Hyderabad corridor
 * (HITEC City -> Durgam Cheruvu -> Jubilee Hills -> KBR Park -> Banjara Hills -> Necklace Road -> HITEC City)
 * for offline OLED HUD development and verification.
 */
class FakeConvoyTransport(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val tickIntervalMs: Long = 1_500L,
    private val autoTick: Boolean = true,
    private val emitSimulatedSignals: Boolean = true,
    private val signalIntervalTicks: Int = 16,
    private val clock: () -> Long = System::currentTimeMillis,
) : ConvoyTransport {

    private data class SimulatedRiderSpec(
        val riderId: String,
        val callsign: String,
        val startProgress: Double,
        val speedMps: Double,
        val startBattery: Int,
        val accuracyMeters: Float,
    )

    private val lock = Any()

    private val _connectionHealth = MutableStateFlow(ConnectionHealth.DISCONNECTED)
    override val connectionHealth: StateFlow<ConnectionHealth> = _connectionHealth.asStateFlow()

    private val _roomState = MutableStateFlow<ConvoyRoom?>(null)
    override val roomState: StateFlow<ConvoyRoom?> = _roomState.asStateFlow()

    private val _signals = MutableSharedFlow<QuickSignal>(
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val signals: Flow<QuickSignal> = _signals.asSharedFlow()

    private val _errors = MutableSharedFlow<TransportError>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val errors: Flow<TransportError> = _errors.asSharedFlow()

    private var tickJob: Job? = null
    private var tickCount: Int = 0
    private val riderProgress = mutableMapOf<String, Double>()
    private val riderBattery = mutableMapOf<String, Int>()
    private var lastSelfTelemetry: RiderTelemetry? = null

    override suspend fun createRoom(callsign: String): Result<RoomSession> {
        val normalized = ConvoyConstants.normalizeCallsign(callsign)
        if (!ConvoyConstants.isValidCallsign(normalized)) {
            return Result.failure(
                TransportException(
                    TransportError.Validation("Callsign must be 2-16 chars (A-Z, 0-9, '-', '_')"),
                ),
            )
        }
        val now = clock()
        return Result.success(
            RoomSession(
                roomCode = OFFLINE_ROOM_CODE,
                riderId = "self-${UUID.randomUUID().toString().take(8)}",
                callsign = normalized,
                isLeader = true,
                wsToken = "offline-fake-token",
                serverUrl = "offline://hyderabad",
                createdAtMs = now,
                expiresAtMs = now + ConvoyConstants.WS_TOKEN_TTL_MS,
            ),
        )
    }

    override suspend fun joinRoom(roomCode: String, callsign: String): Result<RoomSession> {
        val normalizedCode = ConvoyConstants.normalizeRoomCode(roomCode)
        if (!ConvoyConstants.isValidRoomCode(normalizedCode)) {
            return Result.failure(
                TransportException(TransportError.Validation("Room code must be 6 valid characters")),
            )
        }
        val normalizedCallsign = ConvoyConstants.normalizeCallsign(callsign)
        if (!ConvoyConstants.isValidCallsign(normalizedCallsign)) {
            return Result.failure(
                TransportException(
                    TransportError.Validation("Callsign must be 2-16 chars (A-Z, 0-9, '-', '_')"),
                ),
            )
        }
        val now = clock()
        return Result.success(
            RoomSession(
                roomCode = normalizedCode,
                riderId = "self-${UUID.randomUUID().toString().take(8)}",
                callsign = normalizedCallsign,
                isLeader = false,
                wsToken = "offline-fake-token",
                serverUrl = "offline://hyderabad",
                createdAtMs = now,
                expiresAtMs = now + ConvoyConstants.WS_TOKEN_TTL_MS,
            ),
        )
    }

    override suspend fun connect(session: RoomSession): Result<Unit> {
        synchronized(lock) {
            tickJob?.cancel()
            tickCount = 0
            lastSelfTelemetry = null
            SIMULATED_RIDERS.forEach { spec ->
                riderProgress[spec.riderId] = spec.startProgress
                riderBattery[spec.riderId] = spec.startBattery
            }

            _connectionHealth.value = ConnectionHealth.CONNECTED
            val now = clock()
            val initialMap = buildSimulatedTelemetryMap(now)
            val leaderId = if (session.isLeader) session.riderId else SIMULATED_RIDERS.first().riderId
            val riders = ConvoyRoomReducer.rebuildRiders(
                telemetryByRiderId = initialMap,
                selfRiderId = session.riderId,
                leaderRiderId = leaderId,
                nowMs = now,
            )
            _roomState.value = ConvoyRoom(
                roomCode = session.roomCode,
                session = session,
                riders = riders,
                spreadMeters = GeoMath.convoySpreadMeters(initialMap.values),
                connectionHealth = ConnectionHealth.CONNECTED,
                serverTimeMs = now,
            )

            if (autoTick) {
                tickJob = scope.launch {
                    while (isActive) {
                        delay(tickIntervalMs)
                        advanceSimulation(tickIntervalMs)
                    }
                }
            }
        }
        return Result.success(Unit)
    }

    override suspend fun sendTelemetry(telemetry: RiderTelemetry): Result<Unit> {
        val now = clock()
        synchronized(lock) {
            val current = _roomState.value ?: return Result.failure(
                TransportException(TransportError.Network("Offline transport not connected")),
            )
            val updated = telemetry.copy(
                riderId = current.session.riderId,
                callsign = current.session.callsign,
                timestampMs = telemetry.timestampMs.takeIf { it > 0L } ?: now,
            )
            lastSelfTelemetry = updated
            val leaderId = if (current.session.isLeader) {
                current.session.riderId
            } else {
                SIMULATED_RIDERS.first().riderId
            }
            _roomState.value = ConvoyRoomReducer.applyTelemetry(
                current = current,
                incoming = updated,
                nowMs = now,
                leaderRiderId = leaderId,
            )
        }
        return Result.success(Unit)
    }

    override suspend fun sendSignal(
        type: SignalType,
        lat: Double?,
        lng: Double?,
        message: String?,
    ): Result<Unit> {
        val signal = synchronized(lock) {
            val current = _roomState.value ?: return Result.failure(
                TransportException(TransportError.Network("Offline transport not connected")),
            )
            val self = lastSelfTelemetry
            QuickSignal(
                id = UUID.randomUUID().toString(),
                riderId = current.session.riderId,
                callsign = current.session.callsign,
                type = type,
                lat = lat ?: self?.lat,
                lng = lng ?: self?.lng,
                timestampMs = clock(),
                message = message,
            ).also { emitted ->
                _roomState.value = current.copy(latestSignal = emitted)
            }
        }
        _signals.tryEmit(signal)
        return Result.success(Unit)
    }

    override suspend fun leaveRoom(): Result<Unit> {
        synchronized(lock) {
            tickJob?.cancel()
            tickJob = null
            lastSelfTelemetry = null
            _connectionHealth.value = ConnectionHealth.DISCONNECTED
            _roomState.value = null
        }
        return Result.success(Unit)
    }

    override suspend fun disconnect() {
        synchronized(lock) {
            tickJob?.cancel()
            tickJob = null
            _connectionHealth.value = ConnectionHealth.DISCONNECTED
            _roomState.value = _roomState.value?.copy(connectionHealth = ConnectionHealth.DISCONNECTED)
        }
    }

    /**
     * Advances all 3 simulated Hyderabad riders along the loop by [deltaMs].
     * Callable directly from unit tests for deterministic motion checks.
     */
    fun advanceSimulation(deltaMs: Long) {
        val signalToEmit: QuickSignal?
        synchronized(lock) {
            val current = _roomState.value ?: return
            val dtSeconds = (deltaMs.coerceAtLeast(0L)).toDouble() / 1_000.0
            tickCount += 1

            for (spec in SIMULATED_RIDERS) {
                val prev = riderProgress[spec.riderId] ?: spec.startProgress
                val next = (prev + (spec.speedMps * dtSeconds)) % ROUTE_LENGTH_METERS
                riderProgress[spec.riderId] = next
                if (tickCount % BATTERY_DRAIN_TICKS == 0) {
                    val batt = riderBattery[spec.riderId] ?: spec.startBattery
                    riderBattery[spec.riderId] = (batt - 1).coerceAtLeast(15)
                }
            }

            val now = clock()
            val telemetryMap = buildSimulatedTelemetryMap(now).toMutableMap()
            lastSelfTelemetry?.let { telemetryMap[it.riderId] = it }

            val leaderId = if (current.session.isLeader) {
                current.session.riderId
            } else {
                SIMULATED_RIDERS.first().riderId
            }
            val riders = ConvoyRoomReducer.rebuildRiders(
                telemetryByRiderId = telemetryMap,
                selfRiderId = current.session.riderId,
                leaderRiderId = leaderId,
                nowMs = now,
            )

            signalToEmit = if (emitSimulatedSignals && signalIntervalTicks > 0 && tickCount % signalIntervalTicks == 0) {
                val senderIndex = (tickCount / signalIntervalTicks) % SIMULATED_RIDERS.size
                val sender = SIMULATED_RIDERS[senderIndex]
                val senderTelemetry = telemetryMap[sender.riderId]
                val type = SIMULATED_SIGNAL_CYCLE[(tickCount / signalIntervalTicks) % SIMULATED_SIGNAL_CYCLE.size]
                QuickSignal(
                    id = "sim-$tickCount-${sender.riderId}",
                    riderId = sender.riderId,
                    callsign = sender.callsign,
                    type = type,
                    lat = senderTelemetry?.lat,
                    lng = senderTelemetry?.lng,
                    timestampMs = now,
                )
            } else {
                null
            }

            _roomState.value = current.copy(
                riders = riders,
                latestSignal = signalToEmit ?: current.latestSignal,
                spreadMeters = GeoMath.convoySpreadMeters(telemetryMap.values),
                connectionHealth = ConnectionHealth.CONNECTED,
                serverTimeMs = now,
            )
        }

        if (signalToEmit != null) {
            _signals.tryEmit(signalToEmit)
        }
    }

    private fun buildSimulatedTelemetryMap(nowMs: Long): Map<String, RiderTelemetry> =
        SIMULATED_RIDERS.associate { spec ->
            val distanceMeters = riderProgress[spec.riderId] ?: spec.startProgress
            val (point, bearing) = sampleRoute(distanceMeters)
            spec.riderId to RiderTelemetry(
                riderId = spec.riderId,
                callsign = spec.callsign,
                lat = point.lat,
                lng = point.lng,
                speedMps = spec.speedMps,
                bearingDeg = bearing,
                accuracyMeters = spec.accuracyMeters,
                batteryPercent = riderBattery[spec.riderId] ?: spec.startBattery,
                isEcoThermal = false,
                timestampMs = nowMs,
            )
        }

    companion object {
        const val OFFLINE_ROOM_CODE: String = "HYD247"
        private const val BATTERY_DRAIN_TICKS: Int = 40

        // Closed Hyderabad riding loop: HITEC City -> Durgam Cheruvu -> Jubilee Hills ->
        // KBR Park -> Banjara Hills -> Necklace Road -> Begumpet -> Madhapur -> HITEC City
        val HYDERABAD_LOOP: List<GeoPoint> = listOf(
            GeoPoint(17.4435, 78.3772), // HITEC City / Cyber Towers
            GeoPoint(17.4319, 78.3894), // Durgam Cheruvu Cable Bridge
            GeoPoint(17.4311, 78.4071), // Jubilee Hills Road No. 36
            GeoPoint(17.4209, 78.4243), // KBR Park south edge
            GeoPoint(17.4156, 78.4483), // Banjara Hills Road No. 12
            GeoPoint(17.4239, 78.4660), // Khairatabad / Hussain Sagar west
            GeoPoint(17.4337, 78.4748), // Necklace Road
            GeoPoint(17.4448, 78.4606), // Begumpet
            GeoPoint(17.4504, 78.4210), // Punjagutta / Yousufguda corridor
            GeoPoint(17.4483, 78.3915), // Madhapur
        )

        private val SEGMENT_LENGTHS_METERS: DoubleArray = DoubleArray(HYDERABAD_LOOP.size) { i ->
            val from = HYDERABAD_LOOP[i]
            val to = HYDERABAD_LOOP[(i + 1) % HYDERABAD_LOOP.size]
            GeoMath.haversineDistanceMeters(from, to)
        }

        val ROUTE_LENGTH_METERS: Double = SEGMENT_LENGTHS_METERS.sum()

        private val SIMULATED_RIDERS = listOf(
            SimulatedRiderSpec(
                riderId = "sim-arjun",
                callsign = "ARJUN",
                startProgress = 1_100.0,
                speedMps = 13.8, // ~50 km/h
                startBattery = 88,
                accuracyMeters = 5.5f,
            ),
            SimulatedRiderSpec(
                riderId = "sim-kavya",
                callsign = "KAVYA",
                startProgress = 650.0,
                speedMps = 12.6, // ~45 km/h
                startBattery = 79,
                accuracyMeters = 6.2f,
            ),
            SimulatedRiderSpec(
                riderId = "sim-rohan",
                callsign = "ROHAN",
                startProgress = 0.0,
                speedMps = 11.4, // ~41 km/h
                startBattery = 71,
                accuracyMeters = 7.8f,
            ),
        )

        private val SIMULATED_SIGNAL_CYCLE = listOf(
            SignalType.WAIT,
            SignalType.FUEL,
            SignalType.HAZARD,
            SignalType.STOP,
        )

        private fun sampleRoute(distanceMeters: Double): Pair<GeoPoint, Double> {
            var remaining = ((distanceMeters % ROUTE_LENGTH_METERS) + ROUTE_LENGTH_METERS) % ROUTE_LENGTH_METERS
            for (i in HYDERABAD_LOOP.indices) {
                val segLen = SEGMENT_LENGTHS_METERS[i]
                if (remaining <= segLen || i == HYDERABAD_LOOP.lastIndex) {
                    val from = HYDERABAD_LOOP[i]
                    val to = HYDERABAD_LOOP[(i + 1) % HYDERABAD_LOOP.size]
                    val fraction = if (segLen > 0.0) (remaining / segLen).coerceIn(0.0, 1.0) else 0.0
                    val lat = from.lat + (to.lat - from.lat) * fraction
                    val lng = from.lng + (to.lng - from.lng) * fraction
                    val bearing = GeoMath.initialBearingDegrees(from, to)
                    return GeoPoint(lat, lng) to bearing
                }
                remaining -= segLen
            }
            val start = HYDERABAD_LOOP.first()
            return start to GeoMath.initialBearingDegrees(start, HYDERABAD_LOOP[1])
        }
    }
}
