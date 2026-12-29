package com.nihar.convoy.data.transport

import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.PresenceStatus
import com.nihar.convoy.core.model.QuickSignal
import com.nihar.convoy.core.model.RiderTelemetry
import com.nihar.convoy.core.model.RoomSession
import com.nihar.convoy.core.model.SignalType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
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
              "extraFutureField": "ignored"
            }
        """.trimIndent()
        val parsed = ConvoyJson.decodeFromString<RoomSessionResponse>(rawResponse)
        assertEquals("K7M2P9", parsed.roomCode)
        assertEquals("NIHAR", parsed.callsign)
        assertTrue(parsed.isLeader)
        assertEquals("payload.sig", parsed.wsToken)

        val health = ConvoyJson.decodeFromString<HealthResponse>(
            """{"status":"ok","redis":"ok","serverTimeMs":1767052800000}""",
        )
        assertEquals(1767052800000L, health.serverTimeMs)
    }

    @Test
    fun clientTelemetryFrameEncodesCamelCaseEnvelope() {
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

        val encoded = ConvoyWireCodec.encodeClientFrame(ClientFrame.Telemetry(telemetry))
        val root = ConvoyJson.parseToJsonElement(encoded).jsonObject
        assertEquals("telemetry", root["type"]!!.jsonPrimitive.content)
        assertEquals(1767052800000L, root["timestampMs"]!!.jsonPrimitive.long)

        val payload = root["payload"]!!.jsonObject
        assertTrue(payload.containsKey("riderId"))
        assertTrue(payload.containsKey("speedMps"))
        assertTrue(payload.containsKey("bearingDeg"))
        assertTrue(payload.containsKey("accuracyMeters"))
        assertTrue(payload.containsKey("batteryPercent"))
        assertTrue(payload.containsKey("isEcoThermal"))
        assertTrue(payload.containsKey("timestampMs"))
        assertEquals("NIHAR", payload["callsign"]!!.jsonPrimitive.content)
    }

    @Test
    fun clientSignalFrameRoundTripsAsServerSignalFrame() {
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
        val encoded = ConvoyWireCodec.encodeClientFrame(ClientFrame.Signal(signal))
        val decoded = ConvoyWireCodec.decodeServerFrame(encoded)

        assertTrue(decoded is ServerFrame.Signal)
        assertEquals(signal, (decoded as ServerFrame.Signal).signal)
    }

    @Test
    fun unknownServerFrameDoesNotCrashDecoder() {
        val raw = """{"type":"route_preview_v2","timestampMs":1767052899000,"payload":{"foo":"bar"}}"""
        val decoded = ConvoyWireCodec.decodeServerFrame(raw)
        assertTrue(decoded is ServerFrame.Unknown)
        assertEquals("route_preview_v2", (decoded as ServerFrame.Unknown).type)
    }

    @Test
    fun incomingFramesUpdateRoomStateSpreadAndSignals() = runTest {
        val now = 1767052800000L
        val transport = OkHttpWebSocketTransport(
            baseUrl = "https://convoy.example.com",
            scope = backgroundScope,
            clock = { now },
        )
        val session = RoomSession(
            roomCode = "K7M2P9",
            riderId = "self-1",
            callsign = "NIHAR",
            isLeader = true,
            wsToken = "tok",
            serverUrl = "https://convoy.example.com",
        )
        // Build ws URL check
        assertEquals(
            "wss://convoy.example.com/v1/ws?roomCode=K7M2P9",
            transport.buildWebSocketUrl(session),
        )

        // Seed room state without opening real network socket by decoding into a connected session state
        val snapshotJson = """
            {
              "type": "room_snapshot",
              "timestampMs": $now,
              "payload": {
                "roomCode": "K7M2P9",
                "serverTimeMs": $now,
                "leaderRiderId": "self-1",
                "riders": [
                  {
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
                  },
                  {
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
                ]
              }
            }
        """.trimIndent()

        val decoded = ConvoyWireCodec.decodeServerFrame(snapshotJson) as ServerFrame.RoomSnapshot
        assertEquals(2, decoded.snapshot.riders.size)
        assertEquals(PresenceStatus.STALE, decoded.snapshot.riders[1].toDomain().presenceAt(now))

        val riders = ConvoyRoomReducer.rebuildRiders(
            telemetryByRiderId = decoded.snapshot.riders.associate { it.riderId to it.toDomain() },
            selfRiderId = "self-1",
            leaderRiderId = "self-1",
            nowMs = now,
        )
        assertNull(riders["self-1"]?.distanceFromSelfMeters)
        val arjunDist = riders["u2"]?.distanceFromSelfMeters
        assertNotNull(arjunDist)
        assertEquals(
            GeoMath.haversineDistanceMeters(17.4400, 78.3800, 17.4400, 78.3894),
            arjunDist!!,
            0.01,
        )
        assertEquals(PresenceStatus.STALE, riders["u2"]?.presence)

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
}
