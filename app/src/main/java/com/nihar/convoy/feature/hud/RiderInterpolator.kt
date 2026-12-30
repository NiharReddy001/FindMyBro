package com.nihar.convoy.feature.hud

import com.nihar.convoy.core.model.GeoMath

/**
 * Pure Kotlin 1000ms linear + shortest-arc bearing interpolator for rider chevrons.
 */
object RiderInterpolator {
    const val DEFAULT_DURATION_MS: Long = 1_000L

    data class Track(
        val from: InterpolatedPose,
        val to: InterpolatedPose,
        val startedAtMs: Long,
        val durationMs: Long = DEFAULT_DURATION_MS,
    )

    fun updateTrack(
        existing: Track?,
        target: InterpolatedPose,
        nowMs: Long,
        durationMs: Long = DEFAULT_DURATION_MS,
    ): Track {
        if (existing == null) {
            return Track(from = target, to = target, startedAtMs = nowMs, durationMs = durationMs)
        }
        val unchanged = existing.to.lat == target.lat &&
            existing.to.lng == target.lng &&
            existing.to.bearingDeg == target.bearingDeg
        if (unchanged) return existing

        val current = sample(existing, nowMs)
        return Track(from = current, to = target, startedAtMs = nowMs, durationMs = durationMs)
    }

    fun sample(track: Track, nowMs: Long): InterpolatedPose {
        val elapsed = (nowMs - track.startedAtMs).coerceAtLeast(0L)
        val rawT = if (track.durationMs > 0L) {
            (elapsed.toDouble() / track.durationMs.toDouble()).coerceIn(0.0, 1.0)
        } else {
            1.0
        }
        val t = 1.0 - (1.0 - rawT) * (1.0 - rawT)
        return InterpolatedPose(
            lat = track.from.lat + (track.to.lat - track.from.lat) * t,
            lng = track.from.lng + (track.to.lng - track.from.lng) * t,
            bearingDeg = lerpBearingDeg(track.from.bearingDeg, track.to.bearingDeg, t),
        )
    }

    fun lerpBearingDeg(fromDeg: Double, toDeg: Double, fraction: Double): Double {
        val t = fraction.coerceIn(0.0, 1.0)
        val start = GeoMath.normalizeBearingDegrees(fromDeg)
        val end = GeoMath.normalizeBearingDegrees(toDeg)
        var delta = end - start
        if (delta > 180.0) delta -= 360.0
        if (delta < -180.0) delta += 360.0
        return GeoMath.normalizeBearingDegrees(start + delta * t)
    }
}
