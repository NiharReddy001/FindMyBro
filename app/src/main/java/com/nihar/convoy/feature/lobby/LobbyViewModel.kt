package com.nihar.convoy.feature.lobby

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.nihar.convoy.core.model.ConvoyConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Manages Lobby input sanitization, validation, demo/live transport toggle,
 * permission denial recovery state, and battery-card visibility.
 */
class LobbyViewModel(
    initialCallsign: String = "",
    initialDemoMode: Boolean = false,
    initialServerUrl: String = LobbyUiState.DEFAULT_SERVER_URL,
    private val onPersistPreferences: (callsign: String, demoMode: Boolean, serverUrl: String) -> Unit = { _, _, _ -> },
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        LobbyUiState(
            callsign = LobbyValidator.sanitizeCallsignInput(initialCallsign),
            demoModeEnabled = initialDemoMode,
            serverUrl = initialServerUrl.ifBlank { LobbyUiState.DEFAULT_SERVER_URL },
        ),
    )
    val uiState: StateFlow<LobbyUiState> = _uiState.asStateFlow()

    fun onCallsignChanged(raw: String) {
        val clean = LobbyValidator.sanitizeCallsignInput(raw)
        _uiState.update {
            it.copy(callsign = clean, callsignError = null, generalError = null)
        }
    }

    fun onRoomCodeChanged(raw: String) {
        val clean = LobbyValidator.sanitizeRoomCodeInput(raw)
        _uiState.update {
            it.copy(roomCode = clean, roomCodeError = null, generalError = null)
        }
    }

    fun onDemoModeChanged(enabled: Boolean) {
        _uiState.update {
            it.copy(
                demoModeEnabled = enabled,
                serverUrlError = null,
                generalError = null,
                locationPermissionDenied = false,
            )
        }
        val state = _uiState.value
        onPersistPreferences(state.callsign, state.demoModeEnabled, state.serverUrl.trim())
    }

    fun onServerUrlChanged(raw: String) {
        _uiState.update {
            it.copy(serverUrl = raw.trimStart(), serverUrlError = null, generalError = null)
        }
    }

    fun updateBatteryOptimizationStatus(isIgnored: Boolean) {
        _uiState.update { it.copy(isBatteryOptimizationIgnored = isIgnored) }
    }

    fun dismissBatteryCard() {
        _uiState.update { it.copy(isBatteryCardDismissed = true) }
    }

    fun prepareAction(action: LobbyAction): PendingLobbyAction? {
        val current = _uiState.value
        if (current.isSubmitting) return null

        val callsignErr = LobbyValidator.validateCallsign(current.callsign)
        val roomCodeErr = if (action == LobbyAction.JOIN) {
            LobbyValidator.validateRoomCode(current.roomCode)
        } else {
            null
        }
        val serverErr = if (!current.demoModeEnabled) {
            LobbyValidator.validateServerUrl(current.serverUrl)
        } else {
            null
        }

        if (callsignErr != null || roomCodeErr != null || serverErr != null) {
            _uiState.update {
                it.copy(
                    callsignError = callsignErr,
                    roomCodeError = roomCodeErr,
                    serverUrlError = serverErr,
                    generalError = null,
                )
            }
            return null
        }

        val normalizedCallsign = ConvoyConstants.normalizeCallsign(current.callsign)
        val normalizedCode = if (action == LobbyAction.JOIN) {
            ConvoyConstants.normalizeRoomCode(current.roomCode)
        } else {
            null
        }
        val normalizedUrl = current.serverUrl.trim().trimEnd('/')

        onPersistPreferences(normalizedCallsign, current.demoModeEnabled, normalizedUrl)
        _uiState.update {
            it.copy(
                callsign = normalizedCallsign,
                roomCode = normalizedCode ?: it.roomCode,
                serverUrl = normalizedUrl,
                callsignError = null,
                roomCodeError = null,
                serverUrlError = null,
                generalError = null,
                locationPermissionDenied = false,
            )
        }
        return PendingLobbyAction(
            action = action,
            callsign = normalizedCallsign,
            roomCode = normalizedCode,
            demoMode = current.demoModeEnabled,
            serverUrl = normalizedUrl,
        )
    }

    fun setSubmitting(submitting: Boolean) {
        _uiState.update {
            it.copy(
                isSubmitting = submitting,
                isWakingServer = if (submitting) it.isWakingServer else false,
            )
        }
    }

    fun setWakingServer(waking: Boolean) {
        _uiState.update {
            if (it.isSubmitting) it.copy(isWakingServer = waking) else it
        }
    }

    fun onLocationPermissionDenied(demoMode: Boolean) {
        _uiState.update {
            it.copy(
                isSubmitting = false,
                isWakingServer = false,
                locationPermissionDenied = true,
                generalError = if (demoMode) {
                    "Location denied — demo riders still run, without self GPS."
                } else {
                    "Precise location is required for live convoy GPS. Grant permission to continue."
                },
            )
        }
    }

    fun showError(message: String) {
        _uiState.update {
            it.copy(isSubmitting = false, isWakingServer = false, generalError = message)
        }
    }

    fun clearError() {
        _uiState.update {
            it.copy(generalError = null, locationPermissionDenied = false)
        }
    }

    class Factory(
        private val initialCallsign: String,
        private val initialDemoMode: Boolean,
        private val initialServerUrl: String,
        private val onPersistPreferences: (callsign: String, demoMode: Boolean, serverUrl: String) -> Unit,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(LobbyViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return LobbyViewModel(
                initialCallsign = initialCallsign,
                initialDemoMode = initialDemoMode,
                initialServerUrl = initialServerUrl,
                onPersistPreferences = onPersistPreferences,
            ) as T
        }
    }
}
