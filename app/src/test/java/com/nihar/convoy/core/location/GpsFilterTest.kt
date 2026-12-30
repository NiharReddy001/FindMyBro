package com.nihar.convoy.core.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsFilterTest {

    @Test
    fun rejectsFixesExceeding25mAccuracyGate() {
        val filter = GpsFilter()

        val poor = filter.filter(
            RawLocationFix(17.4401, 78.3489, accuracyMeters = 25.1f, speedMps = 12.0, bearingDeg = 90.0, timestampMs = 1_000L),
        )
        val nanAcc = filter.filter(
            RawLocationFix(17.4401, 78.3489, accuracyMeters = Float.NaN, speedMps = 12.0, bearingDeg = 90.0, timestampMs = 2_000L),
        )
        val negAcc = filter.filter(
            RawLocationFix(17.4401, 78.3489, accuracyMeters = -1f, speedMps = 12.0, bearingDeg = 90.0, timestampMs = 3_000L),
        )
        val exactBoundary = filter.filter(
            RawLocationFix(17.4401, 78.3489, accuracyMeters = 25.0f, speedMps = 12.0, bearingDeg = 90.0, timestampMs = 4_000L),
        )

        assertEquals(GpsFilterResult.Rejected(GpsRejectionReason.POOR_ACCURACY), poor)
        assertEquals(GpsFilterResult.Rejected(GpsRejectionReason.POOR_ACCURACY), nanAcc)
        assertEquals(GpsFilterResult.Rejected(GpsRejectionReason.POOR_ACCURACY), negAcc)
        assertTrue(exactBoundary is GpsFilterResult.Accepted)
    }

    @Test
    fun rejectsInvalidCoordinatesAndOutOfOrderTimestamps() {
        val filter = GpsFilter()

        val badLat = filter.filter(
            RawLocationFix(95.0, 78.3489, accuracyMeters = 5f, speedMps = 5.0, bearingDeg = 0.0, timestampMs = 1_000L),
        )
        assertEquals(GpsFilterResult.Rejected(GpsRejectionReason.INVALID_COORDINATES), badLat)

        assertTrue(
            filter.filter(
                RawLocationFix(17.4401, 78.3489, accuracyMeters = 5f, speedMps = 5.0, bearingDeg = 45.0, timestampMs = 5_000L),
            ) is GpsFilterResult.Accepted,
        )

        val older = filter.filter(
            RawLocationFix(17.4410, 78.3490, accuracyMeters = 5f, speedMps = 5.0, bearingDeg = 50.0, timestampMs = 4_000L),
        )
        assertEquals(GpsFilterResult.Rejected(GpsRejectionReason.OUT_OF_ORDER_TIMESTAMP), older)
    }

    @Test
    fun deadbandPinsPositionClampsSpeedAndLocksBearingBelow4KmhAnd8m() {
        val filter = GpsFilter()

        // Initial moving fix heading 142.5 deg at ~43 km/h
        val first = filter.filter(
            RawLocationFix(
                lat = 17.440100,
                lng = 78.348900,
                accuracyMeters = 6f,
                speedMps = 12.0,
                bearingDeg = 142.5,
                timestampMs = 1_000L,
            ),
        ) as GpsFilterResult.Accepted

        // ~4m GPS drift northward with speed = 2.5 km/h (~0.69 m/s) and noisy bearing 315 deg
        val drifted = filter.filter(
            RawLocationFix(
                lat = 17.440136,
                lng = 78.348900,
                accuracyMeters = 8f,
                speedMps = 0.69,
                bearingDeg = 315.0,
                timestampMs = 2_500L,
            ),
        )

        assertTrue("Expected Held inside deadband, got $drifted", drifted is GpsFilterResult.Held)
        val held = (drifted as GpsFilterResult.Held).fix
        assertEquals(first.fix.lat, held.lat, 0.0)
        assertEquals(first.fix.lng, held.lng, 0.0)
        assertEquals(0.0, held.speedMps, 0.0)
        assertEquals(142.5, held.bearingDeg, 0.001)
        assertEquals(2_500L, held.timestampMs)
        assertTrue(held.isStationary)
        assertTrue(held.bearingLocked)
    }

    @Test
    fun exitsDeadbandWhenSpeedReaches4KmhEvenIfDisplacementSmall() {
        val filter = GpsFilter()
        filter.filter(
            RawLocationFix(17.440100, 78.348900, accuracyMeters = 5f, speedMps = 10.0, bearingDeg = 90.0, timestampMs = 1_000L),
        )

        // ~2m move, but speed is exactly 4.0 km/h (1.1112 m/s)
        val accelerating = filter.filter(
            RawLocationFix(17.440100, 78.348918, accuracyMeters = 5f, speedMps = 4.0 / 3.6, bearingDeg = 98.0, timestampMs = 2_000L),
        )

        assertTrue(accelerating is GpsFilterResult.Accepted)
        val fix = (accelerating as GpsFilterResult.Accepted).fix
        assertEquals(17.440100, fix.lat, 1e-6)
        assertEquals(78.348918, fix.lng, 1e-6)
        assertEquals(98.0, fix.bearingDeg, 0.001)
        assertFalse(fix.isStationary)
        assertFalse(fix.bearingLocked)
    }

    @Test
    fun exitsDeadbandWhenDisplacementExceeds8mAndComputesBearingIfMissing() {
        val filter = GpsFilter()
        filter.filter(
            RawLocationFix(17.440000, 78.348900, accuracyMeters = 5f, speedMps = 0.0, bearingDeg = 180.0, timestampMs = 1_000L),
        )

        // ~15m east (~0.000142 deg lng at 17.44 N), low speed and null bearing
        val moved = filter.filter(
            RawLocationFix(17.440000, 78.349042, accuracyMeters = 5f, speedMps = 0.5, bearingDeg = null, timestampMs = 4_000L),
        )

        assertTrue(moved is GpsFilterResult.Accepted)
        val fix = (moved as GpsFilterResult.Accepted).fix
        assertEquals(17.440000, fix.lat, 1e-6)
        assertEquals(78.349042, fix.lng, 1e-6)
        // Moving due east -> bearing near 90 deg
        assertEquals(90.0, fix.bearingDeg, 1.0)
        assertFalse(fix.bearingLocked)
    }

    @Test
    fun resetClearsAnchorAndLockedBearing() {
        val filter = GpsFilter()
        filter.filter(
            RawLocationFix(17.4400, 78.3489, accuracyMeters = 5f, speedMps = 10.0, bearingDeg = 200.0, timestampMs = 5_000L),
        )

        filter.reset()

        val afterReset = filter.filter(
            RawLocationFix(17.4400, 78.3489, accuracyMeters = 5f, speedMps = 0.0, bearingDeg = 25.0, timestampMs = 1_000L),
        )
        assertTrue(afterReset is GpsFilterResult.Accepted)
        assertEquals(25.0, (afterReset as GpsFilterResult.Accepted).fix.bearingDeg, 0.001)
    }
}
