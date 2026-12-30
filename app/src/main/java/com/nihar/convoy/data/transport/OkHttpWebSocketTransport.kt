package com.nihar.convoy.data.transport

import android.util.Log
import com.nihar.convoy.core.model.ConnectionHealth
import com.nihar.convoy.core.model.ConvoyConstants
import com.nihar.convoy.core.model.ConvoyRoom
import com.nihar.convoy.core.model.ConvoyTransport
import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.QuickSignal
import com.nihar.convoy.core.model.RiderTelemetry
import com.nihar.convoy.core.model.RoomSession
import com.nihar.convoy.core.model.SignalType
import com.nihar.convoy.core.model.TransportError
import com.nihar.convoy.core.model.TransportException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Real REST + WebSocket [ConvoyTransport] built on OkHttp and kotlinx-serialization.
 *
 * Implements exponential reconnect backoff (`1s..15s` with jitter) and strictly follows
 * the `camelCase` UTC-ms wire contract defined in `docs/PROTOCOL.md`.
 */
class OkHttpWebSocketTransport(
    private val baseUrl: String,
    private val okHttpClient: OkHttpClient = defaultOkHttpClient(),
    private val json: kotlinx.serialization.json.Json = ConvoyJson,
    private val backoff: ReconnectBackoff = ReconnectBackoff(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
    private val warnLogger: (String) -> Unit = { msg -> runCatching { Log.w(WS_LOG_TAG, msg) } },
) : ConvoyTransport {

    private val lock = Any()
    private val normalizedBaseUrl: String = baseUrl.trimEnd('/')

    // Separate REST client sharing the pool/dispatcher with 65s timeouts for Render free-tier cold starts.
    // The WebSocket client retains readTimeout = 0 and pingInterval = 20s untouched.
    internal val restHttpClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(ROOM_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(ROOM_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(ROOM_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val _connectionHealth = MutableStateFlow(ConnectionHealth.DISCONNECTED)
    override val connectionHealth: StateFlow<ConnectionHealth> = _connectionHealth.asStateFlow()

    private val _roomState = MutableStateFlow<ConvoyRoom?>(null)
    override val roomState: StateFlow<ConvoyRoom?> = _roomState.asStateFlow()

    private val _signals = MutableSharedFlow<QuickSignal>(
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val signals: Flow<QuickSignal> = _signals.asSharedFlow()

    private val _errors = MutableSharedFlow<TransportError>(
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val errors: Flow<TransportError> = _errors.asSharedFlow()

    private var activeSession: RoomSession? = null
    private var activeSocket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var shouldStayConnected: Boolean = false
    private var leaderRiderId: String? = null

    override suspend fun createRoom(callsign: String): Result<RoomSession> {
        val normalized = ConvoyConstants.normalizeCallsign(callsign)
        if (!ConvoyConstants.isValidCallsign(normalized)) {
            return Result.failure(
                TransportException(
                    TransportError.Validation(
                        "Callsign must be 2-16 chars (A-Z, 0-9, '-', '_')",
                    ),
                ),
            )
        }
        val body = json.encodeToString(CreateRoomRequest(callsign = normalized))
        return executeRoomPost(url = "$normalizedBaseUrl/v1/rooms", jsonBody = body, roomCode = null)
    }

    override suspend fun joinRoom(roomCode: String, callsign: String): Result<RoomSession> {
        val normalizedCode = ConvoyConstants.normalizeRoomCode(roomCode)
        if (!ConvoyConstants.isValidRoomCode(normalizedCode)) {
            return Result.failure(
                TransportException(
                    TransportError.Validation("Room code must be 6 valid characters"),
                ),
            )
        }
        val normalizedCallsign = ConvoyConstants.normalizeCallsign(callsign)
        if (!ConvoyConstants.isValidCallsign(normalizedCallsign)) {
            return Result.failure(
                TransportException(
                    TransportError.Validation(
                        "Callsign must be 2-16 chars (A-Z, 0-9, '-', '_')",
                    ),
                ),
            )
        }
        val body = json.encodeToString(
            JoinRoomRequest(roomCode = normalizedCode, callsign = normalizedCallsign),
        )
        return executeRoomPost(
            url = "$normalizedBaseUrl/v1/rooms/$normalizedCode/join",
            jsonBody = body,
            roomCode = normalizedCode,
        )
    }

    override suspend fun connect(session: RoomSession): Result<Unit> {
        val wsUrl = buildWebSocketUrl(session)
            ?: return Result.failure(
                TransportException(
                    TransportError.Validation("Invalid server URL: ${session.serverUrl.ifEmpty { normalizedBaseUrl }}"),
                ),
            )

        synchronized(lock) {
            reconnectJob?.cancel()
            reconnectJob = null
            activeSocket?.close(NORMAL_CLOSURE_CODE, "Replacing connection")
            activeSocket = null

            activeSession = session
            leaderRiderId = if (session.isLeader) session.riderId else leaderRiderId
            shouldStayConnected = true
            backoff.reset()
            _connectionHealth.value = ConnectionHealth.CONNECTING
            _roomState.value = ConvoyRoom(
                roomCode = session.roomCode,
                session = session,
                connectionHealth = ConnectionHealth.CONNECTING,
            )
        }

        openSocket(wsUrl, session)
        return Result.success(Unit)
    }

    override suspend fun sendTelemetry(telemetry: RiderTelemetry): Result<Unit> {
        val socket = synchronized(lock) { activeSocket }
        val session = synchronized(lock) { activeSession }
            ?: return failure(TransportError.Validation("No active room session"))

        if (socket == null || _connectionHealth.value != ConnectionHealth.CONNECTED) {
            return failure(TransportError.Network("WebSocket is not connected"))
        }

        val normalizedTelemetry = if (telemetry.riderId.isEmpty()) {
            telemetry.copy(riderId = session.riderId, callsign = session.callsign)
        } else {
            telemetry
        }

        val frameText = ConvoyWireCodec.encodeClientFrame(
            frame = ClientFrame.Telemetry(normalizedTelemetry, timestampMs = normalizedTelemetry.timestampMs),
            json = json,
        )

        return if (socket.send(frameText)) {
            updateRoom { current ->
                ConvoyRoomReducer.applyTelemetry(
                    current = current,
                    incoming = normalizedTelemetry,
                    nowMs = clock(),
                    leaderRiderId = leaderRiderId,
                )
            }
            Result.success(Unit)
        } else {
            val err = TransportError.Network("Failed to enqueue telemetry frame")
            emitError(err)
            failure(err)
        }
    }

    override suspend fun sendSignal(
        type: SignalType,
        lat: Double?,
        lng: Double?,
        message: String?,
    ): Result<Unit> {
        val socket = synchronized(lock) { activeSocket }
        val session = synchronized(lock) { activeSession }
            ?: return failure(TransportError.Validation("No active room session"))

        if (socket == null || _connectionHealth.value != ConnectionHealth.CONNECTED) {
            return failure(TransportError.Network("WebSocket is not connected"))
        }

        val now = clock()
        val signal = QuickSignal(
            id = UUID.randomUUID().toString(),
            riderId = session.riderId,
            callsign = session.callsign,
            type = type,
            lat = lat,
            lng = lng,
            timestampMs = now,
            message = message,
        )
        val frameText = ConvoyWireCodec.encodeClientFrame(
            frame = ClientFrame.Signal(signal = signal, timestampMs = now),
            json = json,
        )

        return if (socket.send(frameText)) {
            updateRoom { it.copy(latestSignal = signal) }
            _signals.tryEmit(signal)
            Result.success(Unit)
        } else {
            val err = TransportError.Network("Failed to enqueue signal frame")
            emitError(err)
            failure(err)
        }
    }

    override suspend fun leaveRoom(): Result<Unit> {
        val (socket, session) = synchronized(lock) {
            shouldStayConnected = false
            reconnectJob?.cancel()
            reconnectJob = null
            val pair = activeSocket to activeSession
            activeSocket = null
            activeSession = null
            leaderRiderId = null
            pair
        }

        if (socket != null && session != null) {
            runCatching {
                val leaveFrame = ConvoyWireCodec.encodeClientFrame(
                    frame = ClientFrame.Leave(
                        roomCode = session.roomCode,
                        riderId = session.riderId,
                        timestampMs = clock(),
                    ),
                    json = json,
                )
                socket.send(leaveFrame)
            }
            socket.close(NORMAL_CLOSURE_CODE, "Left convoy room")
        }

        backoff.reset()
        _connectionHealth.value = ConnectionHealth.DISCONNECTED
        _roomState.value = null
        return Result.success(Unit)
    }

    override suspend fun disconnect() {
        val socket = synchronized(lock) {
            shouldStayConnected = false
            reconnectJob?.cancel()
            reconnectJob = null
            val current = activeSocket
            activeSocket = null
            current
        }
        socket?.close(NORMAL_CLOSURE_CODE, "Client disconnected")
        backoff.reset()
        _connectionHealth.value = ConnectionHealth.DISCONNECTED
        updateRoom { it.copy(connectionHealth = ConnectionHealth.DISCONNECTED) }
    }

    /**
     * Decodes a raw incoming JSON envelope and updates room state, signal stream, or error stream.
     * Exposed `internal` so unit tests can verify framing and state reduction directly on JVM.
     */
    internal fun handleIncomingFrame(rawText: String) {
        val frame = try {
            ConvoyWireCodec.decodeServerFrame(rawText, json)
        } catch (e: SerializationException) {
            warnLogger("Malformed WebSocket frame: ${e.message} | raw=$rawText")
            emitError(TransportError.Serialization("Malformed WebSocket frame: ${e.message}", e))
            return
        } catch (e: IllegalArgumentException) {
            warnLogger("Invalid WebSocket JSON: ${e.message} | raw=$rawText")
            emitError(TransportError.Serialization("Invalid WebSocket JSON: ${e.message}", e))
            return
        }

        val now = clock()
        when (frame) {
            is ServerFrame.RoomSnapshot -> {
                val snapshot = frame.snapshot
                val effectiveTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: now
                leaderRiderId = snapshot.leaderId.ifBlank { null } ?: leaderRiderId
                val ridersWithTelemetry = snapshot.riders.filter { it.telemetry != null }
                val telemetryMap = ridersWithTelemetry.associate { state ->
                    val rawTel = state.telemetry!!.toDomain()
                    val tel = if (rawTel.timestampMs > 0L) {
                        rawTel
                    } else {
                        rawTel.copy(timestampMs = state.lastSeenMs.takeIf { it > 0L } ?: effectiveTimeMs)
                    }
                    state.riderId to tel
                }
                val presenceOverrides = ridersWithTelemetry.associate { state ->
                    state.riderId to state.presence.toDomain()
                }
                val latestSig = snapshot.latestSignal?.toDomain()
                updateRoom { current ->
                    val riders = ConvoyRoomReducer.rebuildRiders(
                        telemetryByRiderId = telemetryMap,
                        selfRiderId = current.session.riderId,
                        leaderRiderId = leaderRiderId,
                        nowMs = effectiveTimeMs,
                        presenceOverrides = presenceOverrides,
                    )
                    val spread = if (snapshot.spreadMeters > 0.0) {
                        snapshot.spreadMeters
                    } else {
                        GeoMath.convoySpreadMeters(telemetryMap.values)
                    }
                    current.copy(
                        roomCode = snapshot.roomCode.ifBlank { current.roomCode },
                        riders = riders,
                        latestSignal = latestSig ?: current.latestSignal,
                        spreadMeters = spread,
                        serverTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: current.serverTimeMs,
                    )
                }
            }
            is ServerFrame.TelemetryUpdate -> {
                if (frame.isLeader) {
                    leaderRiderId = frame.telemetry.riderId
                }
                val effectiveTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: now
                updateRoom { current ->
                    ConvoyRoomReducer.applyTelemetry(
                        current = current,
                        incoming = frame.telemetry,
                        nowMs = effectiveTimeMs,
                        leaderRiderId = leaderRiderId,
                        presenceOverride = frame.presence,
                        spreadMetersOverride = frame.spreadMeters.takeIf { it > 0.0 },
                    ).copy(
                        serverTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: current.serverTimeMs,
                    )
                }
            }
            is ServerFrame.SignalBroadcast -> {
                updateRoom { current ->
                    current.copy(
                        latestSignal = frame.signal,
                        serverTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: current.serverTimeMs,
                    )
                }
                _signals.tryEmit(frame.signal)
            }
            is ServerFrame.RiderJoined -> {
                val joined = frame.rider
                if (joined.isLeader) {
                    leaderRiderId = joined.riderId
                }
                val rawTel = joined.telemetry?.toDomain()
                if (rawTel != null) {
                    val effectiveTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: now
                    val tel = if (rawTel.timestampMs > 0L) {
                        rawTel
                    } else {
                        rawTel.copy(timestampMs = joined.lastSeenMs.takeIf { it > 0L } ?: effectiveTimeMs)
                    }
                    updateRoom { current ->
                        ConvoyRoomReducer.applyTelemetry(
                            current = current,
                            incoming = tel,
                            nowMs = effectiveTimeMs,
                            leaderRiderId = leaderRiderId,
                            presenceOverride = joined.presence.toDomain(),
                        ).copy(
                            serverTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: current.serverTimeMs,
                        )
                    }
                } else {
                    updateRoom { current ->
                        current.copy(
                            serverTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: current.serverTimeMs,
                        )
                    }
                }
            }
            is ServerFrame.RiderLeft -> {
                leaderRiderId = frame.newLeaderId?.ifBlank { null }
                    ?: leaderRiderId.takeUnless { it == frame.riderId }
                updateRoom { current ->
                    ConvoyRoomReducer.removeRider(
                        current = current,
                        riderId = frame.riderId,
                        nowMs = now,
                        leaderRiderIdOverride = leaderRiderId,
                        spreadMetersOverride = frame.spreadMeters.takeIf { it > 0.0 },
                    ).copy(
                        serverTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: current.serverTimeMs,
                    )
                }
            }
            is ServerFrame.PresenceUpdate -> {
                updateRoom { current ->
                    ConvoyRoomReducer.applyPresenceUpdate(
                        current = current,
                        riderId = frame.riderId,
                        status = frame.status,
                    ).copy(
                        serverTimeMs = frame.serverTimeMs.takeIf { it > 0L } ?: current.serverTimeMs,
                    )
                }
            }
            is ServerFrame.Pong -> {
                updateRoom { it.copy(serverTimeMs = frame.pongServerTimeMs) }
            }
            is ServerFrame.ServerError -> {
                val msg = frame.code?.let { "[$it] ${frame.message}" } ?: frame.message
                warnLogger("Server error frame: $msg")
                emitError(
                    TransportError.Server(
                        statusCode = 0,
                        message = msg,
                    ),
                )
            }
            is ServerFrame.Unknown -> {
                warnLogger("Unknown WebSocket frame type '${frame.type}': ${frame.raw}")
            }
        }
    }

    internal fun buildWebSocketUrl(session: RoomSession): String? {
        val rawBase = session.serverUrl.ifBlank { normalizedBaseUrl }.trimEnd('/')
        val httpUrl = rawBase.toHttpUrlOrNull() ?: return null
        val wsScheme = when (httpUrl.scheme) {
            "https" -> "wss"
            "http" -> "ws"
            else -> return null
        }
        return httpUrl.newBuilder()
            .addPathSegments("v1/ws")
            .addQueryParameter("roomCode", session.roomCode)
            .build()
            .toString()
            .replaceFirst(Regex("^https?://"), "$wsScheme://")
    }

    private fun openSocket(wsUrl: String, session: RoomSession) {
        val request = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer ${session.wsToken}")
            .build()

        synchronized(lock) {
            if (!shouldStayConnected) return
            val socket = okHttpClient.newWebSocket(request, createSocketListener(wsUrl, session))
            activeSocket = socket
        }
    }

    private fun createSocketListener(wsUrl: String, session: RoomSession): WebSocketListener =
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!isCurrentSocket(webSocket)) return
                backoff.reset()
                _connectionHealth.value = ConnectionHealth.CONNECTED
                updateRoom { it.copy(connectionHealth = ConnectionHealth.CONNECTED, lastError = null) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!isCurrentSocket(webSocket)) return
                handleIncomingFrame(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(NORMAL_CLOSURE_CODE, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!isCurrentSocket(webSocket)) return
                handleDisconnect(
                    wsUrl = wsUrl,
                    session = session,
                    error = if (code != NORMAL_CLOSURE_CODE) {
                        TransportError.Network("WebSocket closed ($code): $reason")
                    } else {
                        null
                    },
                )
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!isCurrentSocket(webSocket)) return
                val error = when {
                    response != null && (response.code == 401 || response.code == 403) ->
                        TransportError.Auth("WebSocket auth rejected", statusCode = response.code, cause = t)
                    t is SocketTimeoutException ->
                        TransportError.Timeout("WebSocket timed out", cause = t)
                    else ->
                        TransportError.Network(t.message ?: "WebSocket connection failed", cause = t)
                }
                handleDisconnect(wsUrl = wsUrl, session = session, error = error)
            }
        }

    private fun handleDisconnect(
        wsUrl: String,
        session: RoomSession,
        error: TransportError?,
    ) {
        val shouldReconnect: Boolean
        synchronized(lock) {
            activeSocket = null
            shouldReconnect = shouldStayConnected && activeSession == session
        }

        if (error != null) {
            emitError(error)
        }

        if (!shouldReconnect) {
            _connectionHealth.value = ConnectionHealth.DISCONNECTED
            updateRoom { it.copy(connectionHealth = ConnectionHealth.DISCONNECTED) }
            return
        }

        // Auth rejections won't succeed on blind retry — surface error and stop reconnecting.
        if (error is TransportError.Auth) {
            synchronized(lock) {
                shouldStayConnected = false
            }
            _connectionHealth.value = ConnectionHealth.ERROR
            updateRoom { it.copy(connectionHealth = ConnectionHealth.ERROR, lastError = error) }
            return
        }

        val delayMs = backoff.nextDelayMs()
        _connectionHealth.value = ConnectionHealth.RECONNECTING
        updateRoom { it.copy(connectionHealth = ConnectionHealth.RECONNECTING, lastError = error) }

        synchronized(lock) {
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(delayMs)
                val stillActive = synchronized(lock) {
                    shouldStayConnected && activeSession == session
                }
                if (stillActive) {
                    openSocket(wsUrl, session)
                }
            }
        }
    }

    private fun isCurrentSocket(webSocket: WebSocket): Boolean =
        synchronized(lock) { activeSocket === webSocket }

    private suspend fun executeRoomPost(
        url: String,
        jsonBody: String,
        roomCode: String?,
    ): Result<RoomSession> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .build()

        try {
            restHttpClient.newCall(request).execute().use { response ->
                val rawBody = response.body.string()
                if (!response.isSuccessful) {
                    val serverMessage = runCatching {
                        json.decodeFromString<ErrorResponse>(rawBody)
                    }.getOrNull()?.let { it.message ?: it.error } ?: rawBody.ifBlank { response.message }

                    val error = when (response.code) {
                        400, 422 -> TransportError.Validation(serverMessage)
                        401, 403 -> TransportError.Auth(serverMessage, statusCode = response.code)
                        404 -> if (roomCode != null) {
                            TransportError.RoomNotFound(roomCode, serverMessage)
                        } else {
                            TransportError.Server(response.code, serverMessage)
                        }
                        else -> TransportError.Server(response.code, serverMessage)
                    }
                    emitError(error)
                    return@withContext failure(error)
                }

                val parsed = json.decodeFromString<RoomSessionResponse>(rawBody)
                Result.success(parsed.toDomain(serverUrl = normalizedBaseUrl))
            }
        } catch (e: SocketTimeoutException) {
            val error = TransportError.Timeout("Request timed out", cause = e)
            emitError(error)
            failure(error)
        } catch (e: SerializationException) {
            val error = TransportError.Serialization("Failed to decode room response", cause = e)
            emitError(error)
            failure(error)
        } catch (e: IOException) {
            val error = TransportError.Network(e.message ?: "Network request failed", cause = e)
            emitError(error)
            failure(error)
        }
    }

    private fun updateRoom(transform: (ConvoyRoom) -> ConvoyRoom) {
        synchronized(lock) {
            val current = _roomState.value ?: return
            _roomState.value = transform(current)
        }
    }

    private fun emitError(error: TransportError) {
        updateRoom { it.copy(lastError = error) }
        _errors.tryEmit(error)
    }

    private fun <T> failure(error: TransportError): Result<T> =
        Result.failure(TransportException(error))

    /**
     * Seeds room state directly for JVM unit tests without opening a network socket.
     */
    internal fun seedRoomStateForTest(session: RoomSession) {
        synchronized(lock) {
            activeSession = session
            leaderRiderId = if (session.isLeader) session.riderId else leaderRiderId
            _roomState.value = ConvoyRoom(
                roomCode = session.roomCode,
                session = session,
                connectionHealth = ConnectionHealth.CONNECTED,
            )
        }
    }

    companion object {
        private const val WS_LOG_TAG = "ConvoyWS"
        private const val NORMAL_CLOSURE_CODE = 1000
        internal const val ROOM_HTTP_TIMEOUT_SECONDS = 65L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // Required for long-lived WebSocket connections
            .writeTimeout(10, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
