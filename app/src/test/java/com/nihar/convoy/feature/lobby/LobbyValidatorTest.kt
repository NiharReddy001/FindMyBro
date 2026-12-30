package com.nihar.convoy.feature.lobby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LobbyValidatorTest {
    @Test
    fun callsignSanitizationAndValidation() {
        assertEquals("NIHAR_01", LobbyValidator.sanitizeCallsignInput("nihar_01!@#"))
        assertNull(LobbyValidator.validateCallsign("NIHAR_01"))
        assertNotNull(LobbyValidator.validateCallsign("N"))
        assertNotNull(LobbyValidator.validateCallsign(""))
    }

    @Test
    fun roomCodeFiltersAmbiguousCharacters() {
        assertEquals("K7M2P9", LobbyValidator.sanitizeRoomCodeInput("k7o0i1m2p9"))
        assertNull(LobbyValidator.validateRoomCode("K7M2P9"))
        assertNotNull(LobbyValidator.validateRoomCode("K7M2"))
        assertNotNull(LobbyValidator.validateRoomCode("K7M2O0"))
    }

    @Test
    fun serverUrlValidation() {
        assertNull(LobbyValidator.validateServerUrl("https://convoy.example.com"))
        assertNull(LobbyValidator.validateServerUrl("http://10.0.2.2:8080"))
        assertNotNull(LobbyValidator.validateServerUrl("ws://10.0.2.2:8080"))
        assertNotNull(LobbyValidator.validateServerUrl(""))
    }

    @Test
    fun friendProofLobbyDefaults() {
        val state = LobbyUiState()
        assertEquals("https://YOUR-RENDER-APP.onrender.com", LobbyUiState.DEFAULT_SERVER_URL)
        assertEquals(LobbyUiState.DEFAULT_SERVER_URL, state.serverUrl)
        assertEquals(false, state.demoModeEnabled)
        assertNull(LobbyValidator.validateServerUrl(LobbyUiState.DEFAULT_SERVER_URL))
    }
}
