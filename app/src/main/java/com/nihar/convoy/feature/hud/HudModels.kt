package com.nihar.convoy.feature.hud

import com.nihar.convoy.core.model.CameraMode
import com.nihar.convoy.core.model.ConnectionHealth
import com.nihar.convoy.core.model.GeoPoint
import com.nihar.convoy.core.model.PresenceStatus
import com.nihar.convoy.core.model.RiderState
import com.nihar.convoy.core.model.SignalType

data class SignalBannerState(
    val id: String,
    val riderId: String,
    val callsign: String,
    val type: SignalType,
    val lat: Double?,
    val lng: Double?,
    val distanceMeters: Double?,
    val shownAtMs: Long,
    val expiresAtMs: Long,
)

data class RiderDisplayItem(
    val riderId: String,
    val callsign: String,
    val lat: Double,
    val lng: Double,
    val speedMps: Double,
    val bearingDeg: Double,
    val isLeader: Boolean,
    val isSelf: Boolean,
    val presence: PresenceStatus,
    val ageMs: Long,
    val distanceFromSelfMeters: Double?,
    val batteryPercent: Int?,
    val isEcoThermal: Boolean,
)

sealed interface CameraCommand {
    val sequence: Long

    data class FollowTarget(
        override val sequence: Long,
        val lat: Double,
        val lng: Double,
        val bearingDeg: Double,
    ) : CameraCommand

    data class FitBounds(
        override val sequence: Long,
        val points: List<GeoPoint>,
    ) : CameraCommand

    data class FocusPoint(
        override val sequence: Long,
        val lat: Double,
        val lng: Double,
        val zoom: Float = 15.5f,
    ) : CameraCommand
}

data class InterpolatedPose(
    val lat: Double,
    val lng: Double,
    val bearingDeg: Double,
)

data class OffScreenPointer(
    val riderId: String,
    val callsign: String,
    val presence: PresenceStatus,
    val distanceMeters: Double?,
    val xPx: Float,
    val yPx: Float,
    val arrowAngleDeg: Float,
)

data class HudUiState(
    val roomCode: String = "",
    val selfRiderId: String = "",
    val isDemoMode: Boolean = false,
    val riders: List<RiderDisplayItem> = emptyList(),
    val liveRiderCount: Int = 0,
    val totalRiderCount: Int = 0,
    val spreadMeters: Double = 0.0,
    val selfSpeedMps: Double? = null,
    val selfHeadingLabel: String = "--",
    val isEcoThermal: Boolean = false,
    val isMuted: Boolean = false,
    val hasLocationPermission: Boolean = false,
    val connectionHealth: ConnectionHealth = ConnectionHealth.CONNECTING,
    val cameraMode: CameraMode = CameraMode.FOLLOW,
    val isRiderSheetOpen: Boolean = false,
    val activeBanner: SignalBannerState? = null,
    val cameraCommand: CameraCommand? = null,
    val lastSentSignalType: SignalType? = null,
    val lastError: String? = null,
)
