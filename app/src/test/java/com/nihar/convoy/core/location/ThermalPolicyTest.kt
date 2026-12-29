package com.nihar.convoy.core.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalPolicyTest {

    @Test
    fun normalCadenceForNoneLightAndModerateFromColdStart() {
        for (status in listOf(
            ThermalPolicy.THERMAL_STATUS_NONE,
            ThermalPolicy.THERMAL_STATUS_LIGHT,
            ThermalPolicy.THERMAL_STATUS_MODERATE,
        )) {
            val cadence = ThermalPolicy.resolveCadence(statusCode = status, currentlyEco = false)
            assertEquals(1_500L, cadence.activeIntervalMs)
            assertEquals(8_000L, cadence.stationaryIntervalMs)
            assertFalse(cadence.isEcoThermal)
            assertEquals(status, cadence.thermalStatusCode)
        }
    }

    @Test
    fun ecoCadenceForSevereCriticalEmergencyAndShutdown() {
        for (status in listOf(
            ThermalPolicy.THERMAL_STATUS_SEVERE,
            ThermalPolicy.THERMAL_STATUS_CRITICAL,
            ThermalPolicy.THERMAL_STATUS_EMERGENCY,
            ThermalPolicy.THERMAL_STATUS_SHUTDOWN,
        )) {
            val cadence = ThermalPolicy.resolveCadence(statusCode = status, currentlyEco = false)
            assertEquals(3_000L, cadence.activeIntervalMs)
            assertEquals(12_000L, cadence.stationaryIntervalMs)
            assertTrue(cadence.isEcoThermal)
            assertEquals(status, cadence.thermalStatusCode)
        }
    }

    @Test
    fun hysteresisHoldsEcoAtModerateAndRecoversAtLight() {
        val enteredEco = ThermalPolicy.resolveCadence(
            statusCode = ThermalPolicy.THERMAL_STATUS_SEVERE,
            currentlyEco = false,
        )
        assertTrue(enteredEco.isEcoThermal)

        // Cooling from SEVERE -> MODERATE keeps ECO active to prevent flapping
        val atModerate = ThermalPolicy.resolveCadence(
            statusCode = ThermalPolicy.THERMAL_STATUS_MODERATE,
            currentlyEco = enteredEco.isEcoThermal,
        )
        assertTrue(atModerate.isEcoThermal)
        assertEquals(3_000L, atModerate.activeIntervalMs)
        assertEquals(12_000L, atModerate.stationaryIntervalMs)

        // Cooling down to LIGHT recovers normal cadence
        val atLight = ThermalPolicy.resolveCadence(
            statusCode = ThermalPolicy.THERMAL_STATUS_LIGHT,
            currentlyEco = atModerate.isEcoThermal,
        )
        assertFalse(atLight.isEcoThermal)
        assertEquals(1_500L, atLight.activeIntervalMs)
        assertEquals(8_000L, atLight.stationaryIntervalMs)
    }

    @Test
    fun bothStationaryIntervalsStayUnder15sStaleThreshold() {
        val normal = ThermalPolicy.resolveCadence(ThermalPolicy.THERMAL_STATUS_NONE, currentlyEco = false)
        val eco = ThermalPolicy.resolveCadence(ThermalPolicy.THERMAL_STATUS_SEVERE, currentlyEco = false)
        assertTrue(normal.stationaryIntervalMs < 15_000L)
        assertTrue(eco.stationaryIntervalMs < 15_000L)
    }
}
