package com.nihar.convoy.data.transport

import com.nihar.convoy.core.model.PresenceStatus
import com.nihar.convoy.core.model.QuickSignal
import com.nihar.convoy.core.model.RiderTelemetry
import com.nihar.convoy.core.model.RoomSession
import com.nihar.convoy.core.model.SignalType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * Shared JSON codec matching `docs/PROTOCOL.md`:
 * - strictly `camelCase` keys
 * - UTC epoch millisecond `Long` timestamps
 * - forward-compatible unknown key ignoring
 */
val ConvoyJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

// --- REST DTOs (docs/PROTOCOL.md) ---

@Serializable
data class HealthResponse(
    val status: String,
    val redis: String,
    val serverTimeMs: Long,
)

@Serializable
data class CreateRoomRequest(
    val callsign: String,
)

@Serializable
data class JoinRoomRequest(
    val roomCode: String,
    val callsign: String,
)

@Serializable
data class RoomSessionResponse(
    val roomCode: String,
    val riderId: String,
    val callsign: String,
    val isLeader: Boolean,
    val wsToken: String,
    val createdAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
) {
    fun toDomain(serverUrl: String): RoomSession = RoomSession(
        roomCode = roomCode,
        riderId = riderId,
        callsign = callsign,
        isLeader = isLeader,
        wsToken = wsToken,
        serverUrl = serverUrl,
        createdAtMs = createdAtMs,
        expiresAtMs = expiresAtMs,
    )
}

@Serializable
data class ErrorResponse(
    val error: String? = null,
    val message: String? = null,
)

// --- WebSocket Payload DTOs (camelCase, UTC epoch ms) ---

@Serializable
data class RiderTelemetryWire(
    val riderId: String,
    val callsign: String,
    val lat: Double,
    val lng: Double,
    val speedMps: Double = 0.0,
    val bearingDeg: Double = 0.0,
    val accuracyMeters: Float = 0f,
    val batteryPercent: Int? = null,
    val isEcoThermal: Boolean = false,
    val timestampMs: Long,
) {
    fun toDomain(): RiderTelemetry = RiderTelemetry(
        riderId = riderId,
        callsign = callsign,
        lat = lat,
        lng = lng,
        speedMps = speedMps,
        bearingDeg = bearingDeg,
        accuracyMeters = accuracyMeters,
        batteryPercent = batteryPercent,
        isEcoThermal = isEcoThermal,
        timestampMs = timestampMs,
    )

    companion object {
        fun fromDomain(model: RiderTelemetry): RiderTelemetryWire = RiderTelemetryWire(
            riderId = model.riderId,
            callsign = model.callsign,
            lat = model.lat,
            lng = model.lng,
            speedMps = model.speedMps,
            bearingDeg = model.bearingDeg,
            accuracyMeters = model.accuracyMeters,
            batteryPercent = model.batteryPercent,
            isEcoThermal = model.isEcoThermal,
            timestampMs = model.timestampMs,
        )
    }
}

@Serializable
enum class SignalTypeWire {
    @SerialName("FUEL")
    FUEL,

    @SerialName("STOP")
    STOP,

    @SerialName("HAZARD")
    HAZARD,

    @SerialName("WAIT")
    WAIT,
    ;

    fun toDomain(): SignalType = when (this) {
        FUEL -> SignalType.FUEL
        STOP -> SignalType.STOP
        HAZARD -> SignalType.HAZARD
        WAIT -> SignalType.WAIT
    }

    companion object {
        fun fromDomain(type: SignalType): SignalTypeWire = when (type) {
            SignalType.FUEL -> FUEL
            SignalType.STOP -> STOP
            SignalType.HAZARD -> HAZARD
            SignalType.WAIT -> WAIT
        }
    }
}

@Serializable
data class QuickSignalWire(
    val id: String,
    val riderId: String,
    val callsign: String,
    val type: SignalTypeWire,
    val lat: Double? = null,
    val lng: Double? = null,
    val timestampMs: Long,
    val message: String? = null,
) {
    fun toDomain(): QuickSignal = QuickSignal(
        id = id,
        riderId = riderId,
        callsign = callsign,
        type = type.toDomain(),
        lat = lat,
        lng = lng,
        timestampMs = timestampMs,
        message = message,
    )

    companion object {
        fun fromDomain(model: QuickSignal): QuickSignalWire = QuickSignalWire(
            id = model.id,
            riderId = model.riderId,
            callsign = model.callsign,
            type = SignalTypeWire.fromDomain(model.type),
            lat = model.lat,
            lng = model.lng,
            timestampMs = model.timestampMs,
            message = model.message,
        )
    }
}

@Serializable
enum class PresenceStatusWire {
    @SerialName("LIVE")
    LIVE,

    @SerialName("STALE")
    STALE,

    @SerialName("LOST")
    LOST,
    ;

    fun toDomain(): PresenceStatus = when (this) {
        LIVE -> PresenceStatus.LIVE
        STALE -> PresenceStatus.STALE
        LOST -> PresenceStatus.LOST
    }

    companion object {
        fun fromDomain(status: PresenceStatus): PresenceStatusWire = when (status) {
            PresenceStatus.LIVE -> LIVE
            PresenceStatus.STALE -> STALE
            PresenceStatus.LOST -> LOST
        }
    }
}

@Serializable
data class RiderStateWire(
    val riderId: String,
    val callsign: String,
    val isLeader: Boolean = false,
    val presence: PresenceStatusWire = PresenceStatusWire.LIVE,
    val joinedAtMs: Long = 0L,
    val lastSeenMs: Long = 0L,
    val telemetry: RiderTelemetryWire? = null,
)

@Serializable
data class LeavePayloadWire(
    val roomCode: String,
    val riderId: String,
)

@Serializable
data class RoomSnapshotWire(
    val roomCode: String,
    val leaderId: String = "",
    val spreadMeters: Double = 0.0,
    val riders: List<RiderStateWire> = emptyList(),
    val latestSignal: QuickSignalWire? = null,
)

@Serializable
data class TelemetryUpdateWire(
    val telemetry: RiderTelemetryWire,
    val presence: PresenceStatusWire = PresenceStatusWire.LIVE,
    val isLeader: Boolean = false,
    val lastSeenMs: Long = 0L,
    val spreadMeters: Double = 0.0,
)

@Serializable
data class RiderJoinedWire(
    val rider: RiderStateWire,
)

@Serializable
data class RiderLeftWire(
    val riderId: String,
    val callsign: String = "",
    val reason: String = "",
    val newLeaderId: String? = null,
    val spreadMeters: Double = 0.0,
)

@Serializable
data class PresenceUpdateWire(
    val riderId: String,
    val callsign: String = "",
    val status: PresenceStatusWire,
    val previousStatus: PresenceStatusWire? = null,
    val lastSeenMs: Long = 0L,
)

@Serializable
data class PongWire(
    val serverTimeMs: Long,
)

@Serializable
data class WsErrorWire(
    val code: String? = null,
    val message: String,
)

@Serializable
data class WsEnvelope(
    val type: String,
    val roomCode: String? = null,
    val serverTimeMs: Long? = null,
    val timestampMs: Long? = null,
    val payload: JsonObject? = null,
)

// --- Typed Client / Server Frames ---

sealed interface ClientFrame {
    val type: String
    val timestampMs: Long

    data class Telemetry(
        val telemetry: RiderTelemetry,
        override val timestampMs: Long = telemetry.timestampMs,
    ) : ClientFrame {
        override val type: String = TYPE_TELEMETRY
    }

    data class Signal(
        val signal: QuickSignal,
        override val timestampMs: Long = signal.timestampMs,
    ) : ClientFrame {
        override val type: String = TYPE_SIGNAL
    }

    data class Ping(
        override val timestampMs: Long,
    ) : ClientFrame {
        override val type: String = TYPE_PING
    }

    data class Leave(
        val roomCode: String,
        val riderId: String,
        override val timestampMs: Long,
    ) : ClientFrame {
        override val type: String = TYPE_LEAVE
    }
}

sealed interface ServerFrame {
    val serverTimeMs: Long

    data class RoomSnapshot(
        val snapshot: RoomSnapshotWire,
        val roomCode: String? = null,
        override val serverTimeMs: Long,
    ) : ServerFrame

    data class TelemetryUpdate(
        val telemetry: RiderTelemetry,
        val presence: PresenceStatus,
        val isLeader: Boolean,
        val lastSeenMs: Long,
        val spreadMeters: Double,
        override val serverTimeMs: Long,
    ) : ServerFrame

    data class SignalBroadcast(
        val signal: QuickSignal,
        override val serverTimeMs: Long,
    ) : ServerFrame

    data class RiderJoined(
        val rider: RiderStateWire,
        override val serverTimeMs: Long,
    ) : ServerFrame

    data class RiderLeft(
        val riderId: String,
        val callsign: String,
        val reason: String,
        val newLeaderId: String?,
        val spreadMeters: Double,
        override val serverTimeMs: Long,
    ) : ServerFrame

    data class PresenceUpdate(
        val riderId: String,
        val callsign: String,
        val status: PresenceStatus,
        val previousStatus: PresenceStatus?,
        val lastSeenMs: Long,
        override val serverTimeMs: Long,
    ) : ServerFrame

    data class Pong(
        val pongServerTimeMs: Long,
        override val serverTimeMs: Long,
    ) : ServerFrame

    data class ServerError(
        val code: String?,
        val message: String,
        override val serverTimeMs: Long,
    ) : ServerFrame

    data class Unknown(
        val type: String,
        val raw: String,
        override val serverTimeMs: Long,
    ) : ServerFrame
}

const val TYPE_ROOM_SNAPSHOT: String = "room_snapshot"
const val TYPE_TELEMETRY: String = "telemetry"
const val TYPE_TELEMETRY_UPDATE: String = "telemetry_update"
const val TYPE_SIGNAL: String = "signal"
const val TYPE_SIGNAL_BROADCAST: String = "signal_broadcast"
const val TYPE_RIDER_JOINED: String = "rider_joined"
const val TYPE_RIDER_LEFT: String = "rider_left"
const val TYPE_PRESENCE_UPDATE: String = "presence_update"
const val TYPE_PING: String = "ping"
const val TYPE_PONG: String = "pong"
const val TYPE_LEAVE: String = "leave"
const val TYPE_ERROR: String = "error"

/**
 * Encodes outgoing [ClientFrame]s and decodes incoming WebSocket JSON envelopes
 * matching the Go server contract in `server/internal/protocol/types.go`.
 */
object ConvoyWireCodec {
    fun encodeClientFrame(frame: ClientFrame, json: Json = ConvoyJson): String {
        val payload: JsonObject? = when (frame) {
            is ClientFrame.Telemetry -> json.encodeToJsonElement(
                RiderTelemetryWire.fromDomain(frame.telemetry),
            ).jsonObject
            is ClientFrame.Signal -> json.encodeToJsonElement(
                QuickSignalWire.fromDomain(frame.signal),
            ).jsonObject
            is ClientFrame.Leave -> json.encodeToJsonElement(
                LeavePayloadWire(roomCode = frame.roomCode, riderId = frame.riderId),
            ).jsonObject
            is ClientFrame.Ping -> null
        }
        val envelope = WsEnvelope(
            type = frame.type,
            timestampMs = frame.timestampMs,
            payload = payload,
        )
        return json.encodeToString(envelope)
    }

    fun decodeServerFrame(raw: String, json: Json = ConvoyJson): ServerFrame {
        val envelope = json.decodeFromString<WsEnvelope>(raw)
        val payload = envelope.payload
        val serverTimeMs = envelope.serverTimeMs ?: envelope.timestampMs ?: 0L
        return when (envelope.type) {
            TYPE_ROOM_SNAPSHOT -> {
                val obj = requirePayload(envelope.type, payload)
                ServerFrame.RoomSnapshot(
                    snapshot = json.decodeFromJsonElement<RoomSnapshotWire>(obj),
                    roomCode = envelope.roomCode,
                    serverTimeMs = serverTimeMs,
                )
            }
            TYPE_TELEMETRY_UPDATE -> {
                val obj = requirePayload(envelope.type, payload)
                val update = json.decodeFromJsonElement<TelemetryUpdateWire>(obj)
                ServerFrame.TelemetryUpdate(
                    telemetry = update.telemetry.toDomain(),
                    presence = update.presence.toDomain(),
                    isLeader = update.isLeader,
                    lastSeenMs = update.lastSeenMs,
                    spreadMeters = update.spreadMeters,
                    serverTimeMs = serverTimeMs,
                )
            }
            TYPE_SIGNAL_BROADCAST -> {
                val obj = requirePayload(envelope.type, payload)
                ServerFrame.SignalBroadcast(
                    signal = json.decodeFromJsonElement<QuickSignalWire>(obj).toDomain(),
                    serverTimeMs = serverTimeMs,
                )
            }
            TYPE_RIDER_JOINED -> {
                val obj = requirePayload(envelope.type, payload)
                val joined = json.decodeFromJsonElement<RiderJoinedWire>(obj)
                ServerFrame.RiderJoined(
                    rider = joined.rider,
                    serverTimeMs = serverTimeMs,
                )
            }
            TYPE_RIDER_LEFT -> {
                val obj = requirePayload(envelope.type, payload)
                val left = json.decodeFromJsonElement<RiderLeftWire>(obj)
                ServerFrame.RiderLeft(
                    riderId = left.riderId,
                    callsign = left.callsign,
                    reason = left.reason,
                    newLeaderId = left.newLeaderId,
                    spreadMeters = left.spreadMeters,
                    serverTimeMs = serverTimeMs,
                )
            }
            TYPE_PRESENCE_UPDATE -> {
                val obj = requirePayload(envelope.type, payload)
                val presence = json.decodeFromJsonElement<PresenceUpdateWire>(obj)
                ServerFrame.PresenceUpdate(
                    riderId = presence.riderId,
                    callsign = presence.callsign,
                    status = presence.status.toDomain(),
                    previousStatus = presence.previousStatus?.toDomain(),
                    lastSeenMs = presence.lastSeenMs,
                    serverTimeMs = serverTimeMs,
                )
            }
            TYPE_PONG -> {
                val pongTime = if (payload != null) {
                    json.decodeFromJsonElement<PongWire>(payload).serverTimeMs
                } else {
                    serverTimeMs
                }
                ServerFrame.Pong(
                    pongServerTimeMs = pongTime,
                    serverTimeMs = serverTimeMs,
                )
            }
            TYPE_ERROR -> {
                val obj = requirePayload(envelope.type, payload)
                val err = json.decodeFromJsonElement<WsErrorWire>(obj)
                ServerFrame.ServerError(
                    code = err.code,
                    message = err.message,
                    serverTimeMs = serverTimeMs,
                )
            }
            else -> ServerFrame.Unknown(
                type = envelope.type,
                raw = raw,
                serverTimeMs = serverTimeMs,
            )
        }
    }

    private fun requirePayload(type: String, payload: JsonObject?): JsonObject =
        payload ?: throw SerializationException("Missing payload for frame type '$type'")
}
