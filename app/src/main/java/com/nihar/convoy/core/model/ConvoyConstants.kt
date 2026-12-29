package com.nihar.convoy.core.model

/**
 * Shared protocol, presence, and HUD timing constants for FindMyBro2.
 *
 * Pure Kotlin — zero Android SDK dependencies.
 */
object ConvoyConstants {
    // Room code & callsign rules (docs/PROTOCOL.md)
    const val ROOM_CODE_LENGTH: Int = 6
    const val ROOM_CODE_ALPHABET: String = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val CALLSIGN_MIN_LENGTH: Int = 2
    const val CALLSIGN_MAX_LENGTH: Int = 16
    val CALLSIGN_REGEX: Regex = Regex("^[A-Z0-9_-]{$CALLSIGN_MIN_LENGTH,$CALLSIGN_MAX_LENGTH}$")

    // Auth / token lifetime
    const val WS_TOKEN_TTL_MS: Long = 12L * 60L * 60L * 1000L

    // Presence staleness thresholds (docs/DESIGN.md)
    const val PRESENCE_STALE_THRESHOLD_MS: Long = 15_000L
    const val PRESENCE_LOST_THRESHOLD_MS: Long = 60_000L

    // Telemetry cadence
    const val DEFAULT_TICK_INTERVAL_MS: Long = 2_000L
    const val ECO_TICK_INTERVAL_MS: Long = 5_000L
    const val MAX_CONVOY_RIDERS: Int = 25

    // HUD interaction & banner timing (docs/DESIGN.md)
    const val SIGNAL_BANNER_DURATION_MS: Long = 6_000L
    const val LEAVE_HOLD_DURATION_MS: Long = 1_200L

    // Geodesy & units
    const val EARTH_RADIUS_METERS: Double = 6_371_000.0
    const val METERS_PER_SECOND_TO_KMH: Double = 3.6
    const val DEFAULT_CENTER_LAT: Double = 17.3850
    const val DEFAULT_CENTER_LNG: Double = 78.4867

    fun normalizeCallsign(raw: String): String = raw.trim().uppercase()

    fun isValidCallsign(callsign: String): Boolean =
        CALLSIGN_REGEX.matches(normalizeCallsign(callsign))

    fun normalizeRoomCode(raw: String): String = raw.trim().uppercase()

    fun isValidRoomCode(roomCode: String): Boolean {
        val normalized = normalizeRoomCode(roomCode)
        return normalized.length == ROOM_CODE_LENGTH &&
            normalized.all { it in ROOM_CODE_ALPHABET }
    }
}
