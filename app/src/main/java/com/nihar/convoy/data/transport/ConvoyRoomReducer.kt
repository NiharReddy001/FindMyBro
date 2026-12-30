package com.nihar.convoy.data.transport

import com.nihar.convoy.core.model.ConvoyRoom
import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.RiderState
import com.nihar.convoy.core.model.RiderTelemetry

/**
 * Pure helper that recomputes per-rider presence, relative distance/bearing from self,
 * and total convoy spread whenever room telemetry updates.
 */
internal object ConvoyRoomReducer {
    fun rebuildRiders(
        telemetryByRiderId: Map<String, RiderTelemetry>,
        selfRiderId: String,
        leaderRiderId: String?,
        nowMs: Long,
    ): Map<String, RiderState> {
        val selfTelemetry = telemetryByRiderId[selfRiderId]
        return telemetryByRiderId.mapValues { (riderId, telemetry) ->
            val isSelf = riderId == selfRiderId
            val distance = if (!isSelf && selfTelemetry != null) {
                GeoMath.haversineDistanceMeters(
                    lat1 = selfTelemetry.lat,
                    lng1 = selfTelemetry.lng,
                    lat2 = telemetry.lat,
                    lng2 = telemetry.lng,
                )
            } else {
                null
            }
            val bearing = if (!isSelf && selfTelemetry != null) {
                GeoMath.initialBearingDegrees(
                    lat1 = selfTelemetry.lat,
                    lng1 = selfTelemetry.lng,
                    lat2 = telemetry.lat,
                    lng2 = telemetry.lng,
                )
            } else {
                null
            }
            RiderState(
                telemetry = telemetry,
                isLeader = leaderRiderId != null && riderId == leaderRiderId,
                isSelf = isSelf,
                presence = telemetry.presenceAt(nowMs),
                distanceFromSelfMeters = distance,
                bearingFromSelfDeg = bearing,
            )
        }
    }

    fun applyTelemetry(
        current: ConvoyRoom,
        incoming: RiderTelemetry,
        nowMs: Long,
        leaderRiderId: String? = current.riders.values.firstOrNull { it.isLeader }?.riderId,
    ): ConvoyRoom {
        val telemetryMap = current.riders.mapValues { it.value.telemetry }.toMutableMap()
        telemetryMap[incoming.riderId] = incoming
        val riders = rebuildRiders(
            telemetryByRiderId = telemetryMap,
            selfRiderId = current.session.riderId,
            leaderRiderId = leaderRiderId,
            nowMs = nowMs,
        )
        return current.copy(
            riders = riders,
            spreadMeters = GeoMath.convoySpreadMeters(telemetryMap.values),
        )
    }

    fun removeRider(
        current: ConvoyRoom,
        riderId: String,
        nowMs: Long,
    ): ConvoyRoom {
        val telemetryMap = current.riders
            .filterKeys { it != riderId }
            .mapValues { it.value.telemetry }
        val leaderId = current.riders.values
            .firstOrNull { it.isLeader && it.riderId != riderId }
            ?.riderId
        val riders = rebuildRiders(
            telemetryByRiderId = telemetryMap,
            selfRiderId = current.session.riderId,
            leaderRiderId = leaderId,
            nowMs = nowMs,
        )
        return current.copy(
            riders = riders,
            spreadMeters = GeoMath.convoySpreadMeters(telemetryMap.values),
        )
    }
}
