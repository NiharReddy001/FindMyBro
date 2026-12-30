package com.nihar.convoy.data.transport

import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.PresenceStatus
import com.nihar.convoy.core.model.QuickSignal
import com.nihar.convoy.core.model.RiderTelemetry
import com.nihar.convoy.core.model.RoomSession
import com.nihar.convoy.core.model.SignalType
import com.nihar.convoy.core.model.TransportError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConvoyWireProtocolTest {

    @Test
    fun restDtosUseCamelCaseAndUtcEpochMs() {
        val reqJson = ConvoyJson.encodeToString(CreateRoomRequest(callsign = "NIHAR"))
        assertEquals("""{"callsign":"NIHAR"}""", reqJson)

        val rawResponse = """
            {
              "roomCode": "K7M2P9",
              "riderId": "9f3c2a10-8b2d-4c11-a011-2c91f4d0e112",
              "callsign": "NIHAR",
              "isLeader": true,
              "wsToken": "payload.sig",
              "createdAtMs": 1767052800000,
              "expiresAtMs": 1767096000000,
              "extraFutureField": "ignored"
            }
        """.trimIndent()
        val parsed = ConvoyJson.decodeFromString<RoomSessionResponse>(rawResponse)
        assertEquals("K7M2P9", parsed.roomCode)
        assertEquals("NIHAR", parsed.callsign)
        assertTrue(parsed.isLeader)
        assertEquals("payload.sig", parsed.wsToken)
        assertEquals(1767052800000L, parsed.createdAtMs)
        assertEquals(1767096000000L, parsed.expiresAtMs)

        val health = ConvoyJson.decodeFromString<HealthResponse>(
            """{"status":"ok","redis":"ok","serverTimeMs":1767052800000}""",
        )
        assertEquals(1767052800000L, health.serverTimeMs)
    }

    @Test
    fun clientOutboundFramesMatchGoInboundEnvelope() {
        val telemetry = RiderTelemetry(
            riderId = "u1",
            callsign = "NIHAR",
            lat = 17.4401,
            lng = 78.3489,
            speedMps = 14.2,
            bearingDeg = 142.5,
            accuracyMeters = 6.5f,
            batteryPercent = 84,
            isEcoThermal = true,
            timestampMs = 1767052800000L,
        )

        val telEncoded = ConvoyWireCodec.encodeClientFrame(ClientFrame.Telemetry(telemetry))
        val telRoot = ConvoyJson.parseToJsonElement(telEncoded).jsonObject
        assertEquals("telemetry", telRoot["type"]!!.jsonPrimitive.content)
        assertEquals(1767052800000L, telRoot["timestampMs"]!!.jsonPrimitive.long)
        assertFalse(telRoot.containsKey("serverTimeMs"))

        val telPayload = telRoot["payload"]!!.jsonObject
        assertTrue(telPayload.containsKey("riderId"))
        assertTrue(telPayload.containsKey("speedMps"))
        assertTrue(telPayload.containsKey("bearingDeg"))
        assertTrue(telPayload.containsKey("accuracyMeters"))
        assertTrue(telPayload.containsKey("batteryPercent"))
        assertTrue(telPayload.containsKey("isEcoThermal"))
        assertTrue(telPayload.containsKey("timestampMs"))
        assertEquals("NIHAR", telPayload["callsign"]!!.jsonPrimitive.content)

        val signal = QuickSignal(
            id = "sig-1",
            riderId = "u1",
            callsign = "NIHAR",
            type = SignalType.HAZARD,
            lat = 17.4319,
            lng = 78.3894,
            timestampMs = 1767052812000L,
            message = "Pothole ahead",
        )
        val sigEncoded = ConvoyWireCodec.encodeClientFrame(ClientFrame.Signal(signal))
        val sigRoot = ConvoyJson.parseToJsonElement(sigEncoded).jsonObject
        assertEquals("signal", sigRoot["type"]!!.jsonPrimitive.content)
        assertEquals(1767052812000L, sigRoot["timestampMs"]!!.jsonPrimitive.long)
        assertEquals("HAZARD", sigRoot["payload"]!!.jsonObject["type"]!!.jsonPrimitive.content)

        val leaveEncoded = ConvoyWireCodec.encodeClientFrame(
            ClientFrame.Leave(roomCode = "K7M2P9", riderId = "u1", timestampMs = 1767052815000L),
        )
        val leaveRoot = ConvoyJson.parseToJsonElement(leaveEncoded).jsonObject
        assertEquals("leave", leaveRoot["type"]!!.jsonPrimitive.content)
        assertEquals("K7M2P9", leaveRoot["payload"]!!.jsonObject["roomCode"]!!.jsonPrimitive.content)
    }

    @Test
    fun unknownAndMalformedFramesLogWarningWithoutCrashing() = runTest {
        val warnings = mutableListOf<String>()
        val transport = OkHttpWebSocketTransport(
            baseUrl = "https://convoy.example.com",
            scope = backgroundScope,
            warnLogger = { warnings += it },
        )
        transport.seedRoomStateForTest(
            RoomSession(
                roomCode = "K7M2P9",
                riderId = "self-1",
                callsign = "NIHAR",
                isLeader = true,
                wsToken = "tok",
                serverUrl = "https://convoy.example.com",
            ),
        )

        val unknownRaw = """{"type":"route_preview_v2","roomCode":"K7M2P9","serverTimeMs":1767052899000,"payload":{"foo":"bar"}}"""
        val decoded = ConvoyWireCodec.decodeServerFrame(unknownRaw)
        assertTrue(decoded is ServerFrame.Unknown)
        assertEquals("route_preview_v2", (decoded as ServerFrame.Unknown).type)

        transport.handleIncomingFrame(unknownRaw)
        transport.handleIncomingFrame("{not valid json")
        assertEquals(2, warnings.size)
        assertTrue(warnings[0].contains("route_preview_v2"))
        assertTrue(warnings[1].contains("Malformed WebSocket frame") || warnings[1].contains("Invalid WebSocket JSON"))
        assertTrue(transport.roomState.value?.lastError is TransportError.Serialization)

        transport.disconnect()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun goServerFramesUpdateRoomStatePresenceAndSignalsEndToEnd() = runTest {
        val now = 1767052800000L
        val warnings = mutableListOf<String>()
        val transport = OkHttpWebSocketTransport(
            baseUrl = "https://convoy.example.com",
            scope = backgroundScope,
            clock = { now },
            warnLogger = { warnings += it },
        )
        val session = RoomSession(
            roomCode = "K7M2P9",
            riderId = "self-1",
            callsign = "NIHAR",
            isLeader = true,
            wsToken = "tok",
            serverUrl = "https://convoy.example.com",
        )
        assertEquals(
            "wss://convoy.example.com/v1/ws?roomCode=K7M2P9",
            transport.buildWebSocketUrl(session),
        )
        transport.seedRoomStateForTest(session)

        // 1. Go room_snapshot with top-level serverTimeMs, leaderId, nested riders[].telemetry,
        //    plus a newly joined rider without telemetry yet and an extra unknown field.
        val snapshotJson = """
            {
              "type": "room_snapshot",
              "roomCode": "K7M2P9",
              "serverTimeMs": $now,
              "payload": {
                "roomCode": "K7M2P9",
                "leaderId": "self-1",
                "spreadMeters": 1002.4,
                "futureField": true,
                "riders": [
                  {
                    "riderId": "self-1",
                    "callsign": "NIHAR",
                    "isLeader": true,
                    "presence": "LIVE",
                    "joinedAtMs": ${now - 30_000L},
                    "lastSeenMs": $now,
                    "telemetry": {
                      "riderId": "self-1",
                      "callsign": "NIHAR",
                      "lat": 17.4400,
                      "lng": 78.3800,
                      "speedMps": 10.0,
                      "bearingDeg": 90.0,
                      "accuracyMeters": 5.0,
                      "batteryPercent": 90,
                      "isEcoThermal": false,
                      "timestampMs": $now
                    }
                  },
                  {
                    "riderId": "u2",
                    "callsign": "ARJUN",
                    "isLeader": false,
                    "presence": "STALE",
                    "joinedAtMs": ${now - 25_000L},
                    "lastSeenMs": ${now - 20_000L},
                    "telemetry": {
                      "riderId": "u2",
                      "callsign": "ARJUN",
                      "lat": 17.4400,
                      "lng": 78.3894,
                      "speedMps": 11.0,
                      "bearingDeg": 90.0,
                      "accuracyMeters": 6.0,
                      "batteryPercent": 80,
                      "isEcoThermal": false,
                      "timestampMs": ${now - 20_000L}
                    }
                  },
                  {
                    "riderId": "u3",
                    "callsign": "GHOST1",
                    "isLeader": false,
                    "presence": "LIVE",
                    "joinedAtMs": ${now - 1_000L},
                    "lastSeenMs": $now
                  }
                ]
              }
            }
        """.trimIndent()
        transport.handleIncomingFrame(snapshotJson)

        val afterSnap = transport.roomState.value!!
        assertEquals(now, afterSnap.serverTimeMs)
        assertEquals(2, afterSnap.totalRiderCount) // GHOST1 skipped until telemetry arrives
        assertEquals(1, afterSnap.liveRiderCount)
        assertTrue(afterSnap.riders["self-1"]!!.isLeader)
        assertEquals(PresenceStatus.STALE, afterSnap.riders["u2"]!!.presence)
        assertEquals(1002.4, afterSnap.spreadMeters, 0.01)
        assertNull(afterSnap.riders["self-1"]?.distanceFromSelfMeters)
        assertEquals(
            GeoMath.haversineDistanceMeters(17.4400, 78.3800, 17.4400, 78.3894),
            afterSnap.riders["u2"]!!.distanceFromSelfMeters!!,
            0.01,
        )

        // 2. Go rider_joined without telemetry does not insert a (0,0) ghost marker.
        val joinedNoTelJson = """
            {
              "type": "rider_joined",
              "roomCode": "K7M2P9",
              "serverTimeMs": ${now + 500L},
              "payload": {
                "rider": {
                  "riderId": "u4",
                  "callsign": "GHOST2",
                  "isLeader": false,
                  "presence": "LIVE",
                  "joinedAtMs": ${now + 500L},
                  "lastSeenMs": ${now + 500L}
                }
              }
            }
        """.trimIndent()
        transport.handleIncomingFrame(joinedNoTelJson)
        assertEquals(2, transport.roomState.value!!.totalRiderCount)

        // 3. Go rider_joined WITH telemetry inserts the rider immediately.
        val joinedWithTelJson = """
            {
              "type": "rider_joined",
              "roomCode": "K7M2P9",
              "serverTimeMs": ${now + 1_000L},
              "payload": {
                "rider": {
                  "riderId": "u3",
                  "callsign": "GHOST1",
                  "isLeader": false,
                  "presence": "LIVE",
                  "joinedAtMs": ${now - 1_000L},
                  "lastSeenMs": ${now + 1_000L},
                  "telemetry": {
                    "riderId": "u3",
                    "callsign": "GHOST1",
                    "lat": 17.4259,
                    "lng": 78.4738,
                    "speedMps": 13.47,
                    "bearingDeg": 180.0,
                    "accuracyMeters": 5.0,
                    "batteryPercent": 91,
                    "isEcoThermal": false,
                    "timestampMs": ${now + 1_000L}
                  }
                }
              }
            }
        """.trimIndent()
        transport.handleIncomingFrame(joinedWithTelJson)
        assertEquals(3, transport.roomState.value!!.totalRiderCount)
        assertEquals(2, transport.roomState.value!!.liveRiderCount)
        assertEquals("GHOST1", transport.roomState.value!!.riders["u3"]!!.callsign)

        // 4. Go telemetry_update updates position, presence, and spread immediately.
        val telUpdateJson = """
            {
              "type": "telemetry_update",
              "roomCode": "K7M2P9",
              "serverTimeMs": ${now + 2_000L},
              "payload": {
                "telemetry": {
                  "riderId": "u2",
                  "callsign": "ARJUN",
                  "lat": 17.4410,
                  "lng": 78.3900,
                  "speedMps": 15.2,
                  "bearingDeg": 45.0,
                  "accuracyMeters": 4.0,
                  "batteryPercent": 79,
                  "isEcoThermal": false,
                  "timestampMs": ${now + 2_000L}
                },
                "presence": "LIVE",
                "isLeader": false,
                "lastSeenMs": ${now + 2_000L},
                "spreadMeters": 1150.5
              }
            }
        """.trimIndent()
        transport.handleIncomingFrame(telUpdateJson)
        val afterTel = transport.roomState.value!!
        assertEquals(3, afterTel.liveRiderCount)
        assertEquals(1150.5, afterTel.spreadMeters, 0.01)
        assertEquals(17.4410, afterTel.riders["u2"]!!.telemetry.lat, 0.0001)
        assertEquals(PresenceStatus.LIVE, afterTel.riders["u2"]!!.presence)

        // 5. Go presence_update flips status cleanly.
        val presenceJson = """
            {
              "type": "presence_update",
              "roomCode": "K7M2P9",
              "serverTimeMs": ${now + 18_000L},
              "payload": {
                "riderId": "u3",
                "callsign": "GHOST1",
                "status": "STALE",
                "previousStatus": "LIVE",
                "lastSeenMs": ${now + 1_000L}
              }
            }
        """.trimIndent()
        transport.handleIncomingFrame(presenceJson)
        assertEquals(PresenceStatus.STALE, transport.roomState.value!!.riders["u3"]!!.presence)
        assertEquals(2, transport.roomState.value!!.liveRiderCount)

        // 6. Go signal_broadcast updates latestSignal and emits on signals flow.
        var receivedSignal: QuickSignal? = null
        val sigJob = launch { receivedSignal = transport.signals.first() }
        runCurrent()
        val signalJson = """
            {
              "type": "signal_broadcast",
              "roomCode": "K7M2P9",
              "serverTimeMs": ${now + 3_000L},
              "payload": {
                "id": "sig-go-1",
                "riderId": "u3",
                "callsign": "GHOST1",
                "type": "FUEL",
                "lat": 17.4259,
                "lng": 78.4738,
                "timestampMs": ${now + 3_000L},
                "message": "Exit 4 pump"
              }
            }
        """.trimIndent()
        transport.handleIncomingFrame(signalJson)
        sigJob.join()
        val sig = requireNotNull(receivedSignal)
        assertEquals("sig-go-1", sig.id)
        assertEquals(SignalType.FUEL, sig.type)
        assertEquals("GHOST1", sig.callsign)
        assertEquals("sig-go-1", transport.roomState.value!!.latestSignal?.id)

        // 7. Go rider_left removes rider and promotes newLeaderId.
        val leftJson = """
            {
              "type": "rider_left",
              "roomCode": "K7M2P9",
              "serverTimeMs": ${now + 4_000L},
              "payload": {
                "riderId": "self-1",
                "callsign": "NIHAR",
                "reason": "leave",
                "newLeaderId": "u2",
                "spreadMeters": 890.0
              }
            }
        """.trimIndent()
        transport.handleIncomingFrame(leftJson)
        val afterLeft = transport.roomState.value!!
        assertEquals(2, afterLeft.totalRiderCount)
        assertTrue(afterLeft.riders["u2"]!!.isLeader)
        assertEquals(890.0, afterLeft.spreadMeters, 0.01)

        assertTrue("Expected zero warnings for valid Go frames, got $warnings", warnings.isEmpty())
        transport.disconnect()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun fakeConvoyTransportSimulates3MovingHyderabadRiders() = runTest {
        var now = 1767052800000L
        val fake = FakeConvoyTransport(
            scope = backgroundScope,
            autoTick = false,
            emitSimulatedSignals = true,
            signalIntervalTicks = 2,
            clock = { now },
        )

        val session = fake.createRoom("nihar").getOrThrow()
        assertEquals("NIHAR", session.callsign)
        fake.connect(session).getOrThrow()

        val initialRoom = fake.roomState.value!!
        assertEquals(3, initialRoom.totalRiderCount)
        val initialArjun = initialRoom.riders["sim-arjun"]!!.telemetry

        var capturedSignal: QuickSignal? = null
        val job = launch { capturedSignal = fake.signals.first() }
        runCurrent()

        now += 2_000L
        fake.advanceSimulation(2_000L)
        now += 2_000L
        fake.advanceSimulation(2_000L)
        job.join()

        val movedRoom = fake.roomState.value!!
        val movedArjun = movedRoom.riders["sim-arjun"]!!.telemetry
        val displacement = GeoMath.haversineDistanceMeters(initialArjun.position, movedArjun.position)

        assertTrue("Expected ARJUN to move around Hyderabad, moved=${displacement}m", displacement > 40.0)
        assertTrue("Expected Hyderabad latitude range", movedArjun.lat in 17.35..17.50)
        assertTrue("Expected Hyderabad longitude range", movedArjun.lng in 78.30..78.55)
        assertTrue("Expected non-zero convoy spread", movedRoom.spreadMeters > 100.0)
        assertNotNull("Expected simulated signal on tick 2", capturedSignal)

        fake.leaveRoom().getOrThrow()
        assertNull(fake.roomState.value)
    }

    @Test
    fun webSocketUrlConversionAndColdStartTimeouts() {
        val wsClient = OkHttpWebSocketTransport.defaultOkHttpClient()
        assertEquals(0, wsClient.readTimeoutMillis)
        assertEquals(20_000, wsClient.pingIntervalMillis)

        val transport = OkHttpWebSocketTransport(
            baseUrl = "https://YOUR-RENDER-APP.onrender.com/",
            okHttpClient = wsClient,
        )
        assertEquals(65_000, transport.restHttpClient.connectTimeoutMillis)
        assertEquals(65_000, transport.restHttpClient.readTimeoutMillis)
        assertEquals(65_000, transport.restHttpClient.writeTimeoutMillis)

        val renderSession = RoomSession(
            roomCode = "K7M2P9",
            riderId = "self-1",
            callsign = "NIHAR",
            isLeader = true,
            wsToken = "tok",
            serverUrl = "https://YOUR-RENDER-APP.onrender.com/",
        )
        assertEquals(
            "wss://your-render-app.onrender.com/v1/ws?roomCode=K7M2P9",
            transport.buildWebSocketUrl(renderSession),
        )

        val localSession = renderSession.copy(serverUrl = "http://127.0.0.1:8080")
        assertEquals(
            "ws://127.0.0.1:8080/v1/ws?roomCode=K7M2P9",
            transport.buildWebSocketUrl(localSession),
        )

        val invalidSession = renderSession.copy(serverUrl = "ftp://invalid.example.com")
        assertNull(transport.buildWebSocketUrl(invalidSession))
    }
}
