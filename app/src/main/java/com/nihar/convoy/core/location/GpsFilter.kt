package com.nihar.convoy.core.location

import com.nihar.convoy.core.model.ConvoyConstants
import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.GeoPoint

/**
 * Raw GPS sample decoupled from `android.location.Location` for pure JVM testability.
 */
data class RawLocationFix(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float,
    val speedMps: Double,
    val bearingDeg: Double? = null,
    val timestampMs: Long,
)

/**
 * Sanitized location fix emitted by [GpsFilter].
 */
data class FilteredLocation(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float,
    val speedMps: Double,
    val bearingDeg: Double,
    val timestampMs: Long,
    val isStationary: Boolean,
    val bearingLocked: Boolean,
)

enum class GpsRejectionReason {
    INVALID_COORDINATES,
    POOR_ACCURACY,
    OUT_OF_ORDER_TIMESTAMP,
}

sealed interface GpsFilterResult {
    /** Meaningful movement or initial valid fix; anchor coordinates updated. */
    data class Accepted(val fix: FilteredLocation) : GpsFilterResult

    /**
     * Inside stationary deadband (speed < 4 km/h and displacement < 8 m).
     * Coordinates stay pinned to the last anchor, speed clamps to 0, and bearing stays locked.
     * The fresh [FilteredLocation.timestampMs] lets callers send low-rate keepalive heartbeats.
     */
    data class Held(val fix: FilteredLocation) : GpsFilterResult

    /** Fix dropped by validation or accuracy gate. */
    data class Rejected(val reason: GpsRejectionReason) : GpsFilterResult
}

/**
 * Filters raw GPS fixes for motorcycle convoy tracking:
 * - Drops fixes with accuracy worse than [maxAccuracyMeters] (default 25 m).
 * - Applies a [deadbandSpeedKmh] (4 km/h) + [deadbandMeters] (8 m) stationary deadband
 *   that pins coordinates and locks heading to eliminate traffic-light drift and chevron spin.
 */
class GpsFilter(
    val maxAccuracyMeters: Float = DEFAULT_MAX_ACCURACY_METERS,
    val deadbandSpeedKmh: Double = DEFAULT_DEADBAND_SPEED_KMH,
    val deadbandMeters: Double = DEFAULT_DEADBAND_METERS,
) {
    private val minSpeedMps: Double = deadbandSpeedKmh / ConvoyConstants.METERS_PER_SECOND_TO_KMH

    private var anchor: FilteredLocation? = null
    private var lockedBearingDeg: Double = 0.0
    private var lastTimestampMs: Long? = null

    @Synchronized
    fun filter(raw: RawLocationFix): GpsFilterResult {
        if (!GeoPoint(raw.lat, raw.lng).isValid()) {
            return GpsFilterResult.Rejected(GpsRejectionReason.INVALID_COORDINATES)
        }

        if (!raw.accuracyMeters.isFinite() || raw.accuracyMeters < 0f || raw.accuracyMeters > maxAccuracyMeters) {
            return GpsFilterResult.Rejected(GpsRejectionReason.POOR_ACCURACY)
        }

        val prevTimestamp = lastTimestampMs
        if (prevTimestamp != null && raw.timestampMs < prevTimestamp) {
            return GpsFilterResult.Rejected(GpsRejectionReason.OUT_OF_ORDER_TIMESTAMP)
        }

        val speedMps = if (raw.speedMps.isFinite() && raw.speedMps > 0.0) raw.speedMps else 0.0
        val currentAnchor = anchor

        if (currentAnchor == null) {
            val initialBearing = raw.bearingDeg
                ?.takeIf { it.isFinite() }
                ?.let(GeoMath::normalizeBearingDegrees)
                ?: 0.0
            val stationary = speedMps < minSpeedMps
            lockedBearingDeg = initialBearing
            val accepted = FilteredLocation(
                lat = raw.lat,
                lng = raw.lng,
                accuracyMeters = raw.accuracyMeters,
                speedMps = if (stationary) 0.0 else speedMps,
                bearingDeg = initialBearing,
                timestampMs = raw.timestampMs,
                isStationary = stationary,
                bearingLocked = stationary,
            )
            anchor = accepted
            lastTimestampMs = raw.timestampMs
            return GpsFilterResult.Accepted(accepted)
        }

        val displacementMeters = GeoMath.haversineDistanceMeters(
            lat1 = currentAnchor.lat,
            lng1 = currentAnchor.lng,
            lat2 = raw.lat,
            lng2 = raw.lng,
        )

        val insideDeadband = speedMps < minSpeedMps && displacementMeters < deadbandMeters
        lastTimestampMs = raw.timestampMs

        if (insideDeadband) {
            val held = FilteredLocation(
                lat = currentAnchor.lat,
                lng = currentAnchor.lng,
                accuracyMeters = raw.accuracyMeters,
                speedMps = 0.0,
                bearingDeg = lockedBearingDeg,
                timestampMs = raw.timestampMs,
                isStationary = true,
                bearingLocked = true,
            )
            return GpsFilterResult.Held(held)
        }

        val rawBearing = raw.bearingDeg?.takeIf { it.isFinite() }?.let(GeoMath::normalizeBearingDegrees)
        val bearingLocked: Boolean
        val nextBearing = when {
            rawBearing != null && speedMps >= minSpeedMps -> {
                bearingLocked = false
                rawBearing
            }
            displacementMeters >= deadbandMeters -> {
                bearingLocked = false
                GeoMath.initialBearingDegrees(
                    lat1 = currentAnchor.lat,
                    lng1 = currentAnchor.lng,
                    lat2 = raw.lat,
                    lng2 = raw.lng,
                )
            }
            else -> {
                bearingLocked = true
                lockedBearingDeg
            }
        }
        lockedBearingDeg = nextBearing

        val accepted = FilteredLocation(
            lat = raw.lat,
            lng = raw.lng,
            accuracyMeters = raw.accuracyMeters,
            speedMps = if (speedMps < minSpeedMps) 0.0 else speedMps,
            bearingDeg = nextBearing,
            timestampMs = raw.timestampMs,
            isStationary = speedMps < minSpeedMps,
            bearingLocked = bearingLocked,
        )
        anchor = accepted
        return GpsFilterResult.Accepted(accepted)
    }

    @Synchronized
    fun reset() {
        anchor = null
        lockedBearingDeg = 0.0
        lastTimestampMs = null
    }

    companion object {
        const val DEFAULT_MAX_ACCURACY_METERS: Float = 25f
        const val DEFAULT_DEADBAND_SPEED_KMH: Double = 4.0
        const val DEFAULT_DEADBAND_METERS: Double = 8.0
    }
}
