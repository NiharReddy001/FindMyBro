package com.nihar.convoy.feature.hud

import org.junit.Assert.assertEquals
import org.junit.Test

class RiderInterpolatorTest {
    @Test
    fun lerpBearing_wrapsShortestArcAcrossNorth() {
        val mid = RiderInterpolator.lerpBearingDeg(350.0, 10.0, 0.5)
        assertEquals(0.0, mid, 0.01)

        val reverseMid = RiderInterpolator.lerpBearingDeg(10.0, 350.0, 0.5)
        assertEquals(0.0, reverseMid, 0.01)
    }

    @Test
    fun sample_returnsExactEndpoints() {
        val from = InterpolatedPose(17.4400, 78.3800, 350.0)
        val to = InterpolatedPose(17.4500, 78.3900, 10.0)
        val track = RiderInterpolator.Track(from = from, to = to, startedAtMs = 1_000L, durationMs = 1_000L)

        val start = RiderInterpolator.sample(track, 1_000L)
        assertEquals(from.lat, start.lat, 1e-7)
        assertEquals(from.lng, start.lng, 1e-7)
        assertEquals(350.0, start.bearingDeg, 0.01)

        val end = RiderInterpolator.sample(track, 2_000L)
        assertEquals(to.lat, end.lat, 1e-7)
        assertEquals(to.lng, end.lng, 1e-7)
        assertEquals(10.0, end.bearingDeg, 0.01)

        val afterEnd = RiderInterpolator.sample(track, 5_000L)
        assertEquals(to.lat, afterEnd.lat, 1e-7)
        assertEquals(to.lng, afterEnd.lng, 1e-7)
    }
}
