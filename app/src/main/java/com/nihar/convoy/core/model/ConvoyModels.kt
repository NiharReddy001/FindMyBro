package com.nihar.convoy.core.model

/**
 * Rider telemetry freshness bucket (docs/DESIGN.md).
 */
enum class PresenceStatus {
    LIVE,
    STALE,
    LOST,
    ;

    companion object {
        fun fromAgeMs(ageMs: Long): PresenceStatus = when {
            ageMs < ConvoyConstants.PRESENCE_STALE_THRESHOLD_MS -> LIVE
            ageMs <= ConvoyConstants.PRESENCE_LOST_THRESHOLD_MS -> STALE
            else -> LOST
        }
    }
}

/**
 * Glove-safe quick signals in the bottom dock (docs/DESIGN.md).
 */
enum class SignalType {
    FUEL,
    STOP,
    HAZARD,
    WAIT,
}

/**
 * Map camera behavior modes for the OLED HUD.
 */
enum class CameraMode {
    FOLLOW,
    ALL,
    FREE_PAN,
}

/**
 * Realtime transport connection lifecycle state.
 */
enum class ConnectionHealth {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR,
}

/**
 * Single telemetry sample emitted by a rider device.
 * All timestamps are UTC epoch milliseconds.
 */
data class RiderTelemetry(
    val riderId: String,
    val callsign: String,
    val lat: Double,
    val lng: Double,
    val speedMps: Double = 0.0,
    val bearingDeg: Double = 0.0,
    val accuracyMeters: Float = 0f,
    val batteryPercent: Int? = null,
    val isEcoThermal: Boolean = false,
    val timestampMs: Long,
) {
    val position: GeoPoint
        get() = GeoPoint(lat = lat, lng = lng)

    val speedKmh: Double
        get() = GeoMath.speedMpsToKmh(speedMps)

    val cardinalHeading: String
        get() = GeoMath.cardinalDirection(bearingDeg)

    fun presenceAt(nowMs: Long): PresenceStatus =
        PresenceStatus.fromAgeMs((nowMs - timestampMs).coerceAtLeast(0L))
}

/**
 * Enriched rider snapshot used by HUD rendering and rider list sheets.
 */
data class RiderState(
    val telemetry: RiderTelemetry,
    val isLeader: Boolean = false,
    val isSelf: Boolean = false,
    val presence: PresenceStatus = PresenceStatus.LIVE,
    val distanceFromSelfMeters: Double? = null,
    val bearingFromSelfDeg: Double? = null,
) {
    val riderId: String
        get() = telemetry.riderId

    val callsign: String
        get() = telemetry.callsign
}

/**
 * Authenticated session returned by room creation/join endpoints (docs/PROTOCOL.md).
 */
data class RoomSession(
    val roomCode: String,
    val riderId: String,
    val callsign: String,
    val isLeader: Boolean,
    val wsToken: String,
    val serverUrl: String = "",
    val createdAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
)

/**
 * Broadcast quick-signal event displayed as a transient HUD banner.
 */
data class QuickSignal(
    val id: String,
    val riderId: String,
    val callsign: String,
    val type: SignalType,
    val lat: Double? = null,
    val lng: Double? = null,
    val timestampMs: Long,
    val message: String? = null,
)

/**
 * Complete snapshot of an active convoy room.
 */
data class ConvoyRoom(
    val roomCode: String,
    val session: RoomSession,
    val riders: Map<String, RiderState> = emptyMap(),
    val latestSignal: QuickSignal? = null,
    val spreadMeters: Double = 0.0,
    val connectionHealth: ConnectionHealth = ConnectionHealth.DISCONNECTED,
    val serverTimeMs: Long? = null,
    val lastError: TransportError? = null,
) {
    val totalRiderCount: Int
        get() = riders.size

    val liveRiderCount: Int
        get() = riders.values.count { it.presence == PresenceStatus.LIVE }

    val selfRider: RiderState?
        get() = riders[session.riderId]
}
