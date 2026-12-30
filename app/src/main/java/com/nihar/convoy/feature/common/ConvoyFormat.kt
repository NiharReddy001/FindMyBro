package com.nihar.convoy.feature.common

import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.PresenceStatus
import kotlin.math.roundToInt

/**
 * Pure Kotlin formatting helpers shared across Lobby, HUD, and unit tests.
 */
object ConvoyFormat {
    fun formatSpeedKmh(speedMps: Double): String =
        GeoMath.speedMpsToKmh(speedMps).roundToInt().coerceAtLeast(0).toString()

    fun formatSpreadTag(spreadMeters: Double): String =
        "${GeoMath.formatDistance(spreadMeters)} SPREAD"

    fun formatPresenceAge(presence: PresenceStatus, ageMs: Long): String {
        val secs = (ageMs / 1_000L).coerceAtLeast(0L)
        return when (presence) {
            PresenceStatus.LIVE -> "LIVE"
            PresenceStatus.STALE -> "STALE ${secs}s"
            PresenceStatus.LOST -> if (secs >= 60L) "LOST ${secs / 60L}m" else "LOST ${secs}s"
        }
    }

    fun formatSignalBannerText(
        callsign: String,
        signalName: String,
        distanceMeters: Double?,
    ): String = buildString {
        append(callsign.uppercase())
        append("  •  ")
        append(signalName.uppercase())
        if (distanceMeters != null && distanceMeters.isFinite() && distanceMeters >= 0.0) {
            append("  •  ")
            append(GeoMath.formatDistance(distanceMeters))
        }
    }
}
