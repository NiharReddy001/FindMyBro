package com.nihar.convoy.core.model

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure-Kotlin transport contract implemented by real WebSocket/REST transport
 * and fake/simulated transport in `com.nihar.convoy.data`.
 */
interface ConvoyTransport {
    val connectionHealth: StateFlow<ConnectionHealth>
    val roomState: StateFlow<ConvoyRoom?>
    val signals: Flow<QuickSignal>
    val errors: Flow<TransportError>

    suspend fun createRoom(callsign: String): Result<RoomSession>

    suspend fun joinRoom(roomCode: String, callsign: String): Result<RoomSession>

    suspend fun connect(session: RoomSession): Result<Unit>

    suspend fun sendTelemetry(telemetry: RiderTelemetry): Result<Unit>

    suspend fun sendSignal(
        type: SignalType,
        lat: Double? = null,
        lng: Double? = null,
        message: String? = null,
    ): Result<Unit>

    suspend fun leaveRoom(): Result<Unit>

    suspend fun disconnect()
}
