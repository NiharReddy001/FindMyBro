package com.nihar.convoy.data.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectBackoffTest {

    @Test
    fun exponentialProgressionFrom1sTo15sWithNeutralJitter() {
        val backoff = ReconnectBackoff(randomProvider = { 0.5 })

        val expected = listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 15_000L)
        val actual = expected.map { backoff.nextDelayMs() }

        assertEquals(expected, actual)
        assertEquals(6, backoff.currentAttempt())
    }

    @Test
    fun jitterStaysWithinConfiguredBoundsAndRange() {
        val minJitter = ReconnectBackoff(randomProvider = { 0.0 })
        val maxJitter = ReconnectBackoff(randomProvider = { 1.0 })

        // Attempt 0: exp = 1000 -> clamped min is 1000, max is 1250
        assertEquals(1_000L, minJitter.delayForAttempt(0))
        assertEquals(1_250L, maxJitter.delayForAttempt(0))

        // Attempt 2: exp = 4000 -> +/- 25% = [3000, 5000]
        assertEquals(3_000L, minJitter.delayForAttempt(2))
        assertEquals(5_000L, maxJitter.delayForAttempt(2))

        // Attempt 5: exp = 15000 -> clamped max is 15000, min is 11250
        assertEquals(11_250L, minJitter.delayForAttempt(5))
        assertEquals(15_000L, maxJitter.delayForAttempt(5))
    }

    @Test
    fun resetRestartsSequenceAtInitialDelay() {
        val backoff = ReconnectBackoff(randomProvider = { 0.5 })
        backoff.nextDelayMs()
        backoff.nextDelayMs()
        backoff.nextDelayMs()
        assertEquals(3, backoff.currentAttempt())

        backoff.reset()
        assertEquals(0, backoff.currentAttempt())
        assertEquals(1_000L, backoff.nextDelayMs())
    }

    @Test
    fun extremeAttemptCountsNeverOverflowOrLeaveBounds() {
        val backoff = ReconnectBackoff(randomProvider = { 0.9 })
        val neg = backoff.delayForAttempt(-10)
        val huge = backoff.delayForAttempt(Int.MAX_VALUE)

        assertTrue(neg in 1_000L..15_000L)
        assertTrue(huge in 1_000L..15_000L)
    }
}
