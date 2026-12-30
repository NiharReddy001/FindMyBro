package com.nihar.convoy.data.transport

import com.nihar.convoy.core.model.ConvoyRoom
import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.PresenceStatus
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
        presenceOverrides: Map<String, PresenceStatus> = emptyMap(),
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
                presence = presenceOverrides[riderId] ?: telemetry.presenceAt(nowMs),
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
        presenceOverride: PresenceStatus? = null,
        spreadMetersOverride: Double? = null,
    ): ConvoyRoom {
        val telemetryMap = current.riders.mapValues { it.value.telemetry }.toMutableMap()
        telemetryMap[incoming.riderId] = incoming
        val presenceOverrides = current.riders.mapValues { it.value.presence }.toMutableMap()
        if (presenceOverride != null) {
            presenceOverrides[incoming.riderId] = presenceOverride
        } else {
            presenceOverrides.remove(incoming.riderId)
        }
        val riders = rebuildRiders(
            telemetryByRiderId = telemetryMap,
            selfRiderId = current.session.riderId,
            leaderRiderId = leaderRiderId,
            nowMs = nowMs,
            presenceOverrides = presenceOverrides,
        )
        return current.copy(
            riders = riders,
            spreadMeters = spreadMetersOverride ?: GeoMath.convoySpreadMeters(telemetryMap.values),
        )
    }

    fun applyPresenceUpdate(
        current: ConvoyRoom,
        riderId: String,
        status: PresenceStatus,
    ): ConvoyRoom {
        val existing = current.riders[riderId] ?: return current
        val updated = current.riders.toMutableMap()
        updated[riderId] = existing.copy(presence = status)
        return current.copy(riders = updated)
    }

    fun removeRider(
        current: ConvoyRoom,
        riderId: String,
        nowMs: Long,
        leaderRiderIdOverride: String? = null,
        spreadMetersOverride: Double? = null,
    ): ConvoyRoom {
        val remaining = current.riders.filterKeys { it != riderId }
        val telemetryMap = remaining.mapValues { it.value.telemetry }
        val presenceOverrides = remaining.mapValues { it.value.presence }
        val leaderId = leaderRiderIdOverride
            ?: remaining.values.firstOrNull { it.isLeader }?.riderId
        val riders = rebuildRiders(
            telemetryByRiderId = telemetryMap,
            selfRiderId = current.session.riderId,
            leaderRiderId = leaderId,
            nowMs = nowMs,
            presenceOverrides = presenceOverrides,
        )
        return current.copy(
            riders = riders,
            spreadMeters = spreadMetersOverride ?: GeoMath.convoySpreadMeters(telemetryMap.values),
        )
    }
}
