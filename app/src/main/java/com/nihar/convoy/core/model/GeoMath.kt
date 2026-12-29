package com.nihar.convoy.core.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geographic coordinate pair in WGS-84 decimal degrees.
 */
data class GeoPoint(
    val lat: Double,
    val lng: Double,
) {
    fun isValid(): Boolean =
        lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0
}

/**
 * Axis-aligned geographic bounding box in WGS-84 decimal degrees.
 */
data class GeoBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
) {
    val center: GeoPoint
        get() = GeoPoint(
            lat = (minLat + maxLat) / 2.0,
            lng = (minLng + maxLng) / 2.0,
        )
}

/**
 * Pure Kotlin geodesy and telemetry formatting helpers.
 */
object GeoMath {
    private val CARDINAL_DIRECTIONS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

    fun haversineDistanceMeters(
        lat1: Double,
        lng1: Double,
        lat2: Double,
        lng2: Double,
    ): Double {
        val dLat = (lat2 - lat1).toRadians()
        val dLng = (lng2 - lng1).toRadians()
        val rLat1 = lat1.toRadians()
        val rLat2 = lat2.toRadians()

        val sinHalfLat = sin(dLat / 2.0)
        val sinHalfLng = sin(dLng / 2.0)
        val a = (sinHalfLat * sinHalfLat) +
            (cos(rLat1) * cos(rLat2) * sinHalfLng * sinHalfLng)
        val clampedA = a.coerceIn(0.0, 1.0)
        val c = 2.0 * asin(sqrt(clampedA))
        return ConvoyConstants.EARTH_RADIUS_METERS * c
    }

    fun haversineDistanceMeters(from: GeoPoint, to: GeoPoint): Double =
        haversineDistanceMeters(from.lat, from.lng, to.lat, to.lng)

    /**
     * Initial forward azimuth (bearing) from point 1 to point 2, normalized to [0, 360).
     */
    fun initialBearingDegrees(
        lat1: Double,
        lng1: Double,
        lat2: Double,
        lng2: Double,
    ): Double {
        val rLat1 = lat1.toRadians()
        val rLat2 = lat2.toRadians()
        val dLng = (lng2 - lng1).toRadians()

        val y = sin(dLng) * cos(rLat2)
        val x = (cos(rLat1) * sin(rLat2)) - (sin(rLat1) * cos(rLat2) * cos(dLng))
        return normalizeBearingDegrees(atan2(y, x).toDegrees())
    }

    fun initialBearingDegrees(from: GeoPoint, to: GeoPoint): Double =
        initialBearingDegrees(from.lat, from.lng, to.lat, to.lng)

    fun normalizeBearingDegrees(degrees: Double): Double {
        if (!degrees.isFinite()) return 0.0
        val mod = degrees % 360.0
        return if (mod < 0.0) mod + 360.0 else mod
    }

    fun cardinalDirection(bearingDegrees: Double): String {
        val normalized = normalizeBearingDegrees(bearingDegrees)
        val index = ((normalized + 22.5) / 45.0).toInt() % CARDINAL_DIRECTIONS.size
        return CARDINAL_DIRECTIONS[index]
    }

    fun speedMpsToKmh(speedMps: Double): Double {
        if (!speedMps.isFinite() || speedMps <= 0.0) return 0.0
        return speedMps * ConvoyConstants.METERS_PER_SECOND_TO_KMH
    }

    /**
     * Formats distance for OLED HUD glanceability: e.g. `320m`, `1.4km`, `12km`.
     */
    fun formatDistance(meters: Double): String {
        if (!meters.isFinite() || meters < 0.0) return "0m"
        return when {
            meters < 1_000.0 -> "${meters.roundToInt()}m"
            meters < 10_000.0 -> {
                val tenths = (meters / 100.0).roundToInt()
                val whole = tenths / 10
                val frac = abs(tenths % 10)
                if (frac == 0) "${whole}.0km" else "$whole.${frac}km"
            }
            else -> "${(meters / 1_000.0).roundToInt()}km"
        }
    }

    /**
     * Maximum pairwise separation across the convoy in meters (`0.0` if fewer than 2 valid fixes).
     */
    fun convoySpreadMeters(riders: Collection<RiderTelemetry>): Double {
        val points = riders.mapNotNull { it.position.takeIf(GeoPoint::isValid) }
        if (points.size < 2) return 0.0

        var maxDistance = 0.0
        for (i in 0 until points.size - 1) {
            for (j in i + 1 until points.size) {
                val d = haversineDistanceMeters(points[i], points[j])
                if (d > maxDistance) {
                    maxDistance = d
                }
            }
        }
        return maxDistance
    }

    fun calculateBounds(points: Collection<GeoPoint>): GeoBounds? {
        val valid = points.filter(GeoPoint::isValid)
        if (valid.isEmpty()) return null

        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLng = Double.POSITIVE_INFINITY
        var maxLng = Double.NEGATIVE_INFINITY

        for (p in valid) {
            if (p.lat < minLat) minLat = p.lat
            if (p.lat > maxLat) maxLat = p.lat
            if (p.lng < minLng) minLng = p.lng
            if (p.lng > maxLng) maxLng = p.lng
        }
        return GeoBounds(minLat = minLat, maxLat = maxLat, minLng = minLng, maxLng = maxLng)
    }

    private fun Double.toRadians(): Double = this * PI / 180.0
    private fun Double.toDegrees(): Double = this * 180.0 / PI
}
