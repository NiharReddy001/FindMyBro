package com.nihar.convoy.feature.lobby

import com.nihar.convoy.core.model.ConvoyConstants

enum class LobbyAction {
    CREATE,
    JOIN,
}

data class PendingLobbyAction(
    val action: LobbyAction,
    val callsign: String,
    val roomCode: String?,
    val demoMode: Boolean,
    val serverUrl: String,
)

data class LobbyUiState(
    val callsign: String = "",
    val roomCode: String = "",
    val demoModeEnabled: Boolean = false,
    val serverUrl: String = DEFAULT_SERVER_URL,
    val isSubmitting: Boolean = false,
    val isWakingServer: Boolean = false,
    val callsignError: String? = null,
    val roomCodeError: String? = null,
    val serverUrlError: String? = null,
    val generalError: String? = null,
    val locationPermissionDenied: Boolean = false,
    val isBatteryOptimizationIgnored: Boolean = true,
    val isBatteryCardDismissed: Boolean = false,
) {
    val showBatteryCard: Boolean
        get() = !isBatteryOptimizationIgnored && !isBatteryCardDismissed

    companion object {
        const val DEFAULT_SERVER_URL: String = "https://YOUR-RENDER-APP.onrender.com"
    }
}

/**
 * Pure Kotlin input sanitizer and validator for the Lobby screen.
 */
object LobbyValidator {
    fun sanitizeCallsignInput(raw: String): String =
        raw.uppercase()
            .filter { it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
            .take(ConvoyConstants.CALLSIGN_MAX_LENGTH)

    fun sanitizeRoomCodeInput(raw: String): String =
        raw.uppercase()
            .filter { it in ConvoyConstants.ROOM_CODE_ALPHABET }
            .take(ConvoyConstants.ROOM_CODE_LENGTH)

    fun validateCallsign(callsign: String): String? {
        val normalized = ConvoyConstants.normalizeCallsign(callsign)
        return when {
            normalized.isEmpty() -> "Enter a callsign (2-16 chars)."
            normalized.length < ConvoyConstants.CALLSIGN_MIN_LENGTH -> "Minimum 2 characters."
            !ConvoyConstants.isValidCallsign(normalized) -> "Use A-Z, 0-9, '-' or '_' only."
            else -> null
        }
    }

    fun validateRoomCode(roomCode: String): String? {
        val normalized = ConvoyConstants.normalizeRoomCode(roomCode)
        return when {
            normalized.isEmpty() -> "Enter a 6-character code."
            normalized.length != ConvoyConstants.ROOM_CODE_LENGTH -> "Room code must be 6 characters."
            !ConvoyConstants.isValidRoomCode(normalized) -> "Invalid character (no O, 0, I, 1)."
            else -> null
        }
    }

    fun validateServerUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return "Enter a server URL (https:// or http://)."
        val lower = trimmed.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return "URL must start with https:// or http://."
        }
        val withoutScheme = trimmed.substringAfter("://")
        val host = withoutScheme.substringBefore("/").substringBefore("?").trim()
        if (host.isEmpty() || host.contains(" ")) {
            return "Enter a valid host address."
        }
        return null
    }
}
