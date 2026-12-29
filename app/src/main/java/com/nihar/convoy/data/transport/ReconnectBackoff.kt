package com.nihar.convoy.data.transport

import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Exponential reconnect backoff bounded to `[initialDelayMs, maxDelayMs]` (default `1s..15s`)
 * with symmetric bounded jitter to prevent convoy-wide thundering herds on reconnect.
 */
class ReconnectBackoff(
    val initialDelayMs: Long = DEFAULT_INITIAL_DELAY_MS,
    val maxDelayMs: Long = DEFAULT_MAX_DELAY_MS,
    val multiplier: Double = DEFAULT_MULTIPLIER,
    val jitterRatio: Double = DEFAULT_JITTER_RATIO,
    private val randomProvider: () -> Double = { Random.nextDouble() },
) {
    init {
        require(initialDelayMs > 0L) { "initialDelayMs must be > 0" }
        require(maxDelayMs >= initialDelayMs) { "maxDelayMs must be >= initialDelayMs" }
        require(multiplier >= 1.0) { "multiplier must be >= 1.0" }
        require(jitterRatio in 0.0..1.0) { "jitterRatio must be in [0.0, 1.0]" }
    }

    private var attemptCount: Int = 0

    @Synchronized
    fun nextDelayMs(): Long {
        val delay = delayForAttempt(attemptCount)
        if (attemptCount < Int.MAX_VALUE) {
            attemptCount += 1
        }
        return delay
    }

    @Synchronized
    fun reset() {
        attemptCount = 0
    }

    @Synchronized
    fun currentAttempt(): Int = attemptCount

    fun delayForAttempt(attempt: Int): Long {
        val safeAttempt = attempt.coerceIn(0, MAX_EXPONENT)
        val exponential = (initialDelayMs.toDouble() * multiplier.pow(safeAttempt))
            .coerceAtMost(maxDelayMs.toDouble())
        val unitRandom = randomProvider().coerceIn(0.0, 1.0)
        val jitterOffset = exponential * jitterRatio * (unitRandom * 2.0 - 1.0)
        return (exponential + jitterOffset)
            .roundToLong()
            .coerceIn(initialDelayMs, maxDelayMs)
    }

    companion object {
        const val DEFAULT_INITIAL_DELAY_MS: Long = 1_000L
        const val DEFAULT_MAX_DELAY_MS: Long = 15_000L
        const val DEFAULT_MULTIPLIER: Double = 2.0
        const val DEFAULT_JITTER_RATIO: Double = 0.25
        private const val MAX_EXPONENT: Int = 30
    }
}
