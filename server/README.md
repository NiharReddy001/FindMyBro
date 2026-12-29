# FindMyBro2 Convoy Server

Go WebSocket + Redis backend for FindMyBro2 real-time convoy tracking.

## Stack
- Go 1.26+ (`net/http` `http.NewServeMux`)
- `github.com/coder/websocket` (RFC 6455 WebSocket + 15s Ping/Pong)
- `github.com/redis/go-redis/v9` (`redis.ParseURL(REDIS_URL)` — supports local `redis://` and Upstash `rediss://`)

## Environment Variables
- `PORT` (default `8080`)
- `ENV` (default `prod`; set `dev` for local defaults)
- `REDIS_URL` (required outside `ENV=dev`; e.g. `redis://localhost:6379/0` or `rediss://default:<pass>@<host>:6379`)
- `CONVOY_TOKEN_SECRET` (required outside `ENV=dev`, minimum 16 bytes)
- `ALLOWED_ORIGINS` (optional comma-separated Origin patterns for browser WS clients)

## REST API
- `GET /healthz` → `200 OK` `{ "status": "ok", "redis": "ok", "serverTimeMs": ... }` (`503` when Redis is unreachable)
- `POST /v1/rooms` `{ "callsign": "NIHAR" }` → `201 Created` `{ "roomCode", "riderId", "callsign", "isLeader": true, "wsToken", "createdAtMs", "expiresAtMs" }`
- `POST /v1/rooms/{code}/join` `{ "callsign": "ARJUN" }` → `200 OK` `{ "roomCode", "riderId", "callsign", "isLeader": false, "wsToken", "createdAtMs", "expiresAtMs" }` (`404` missing room, `409` full at 25 riders)

## WebSocket API (`GET /v1/ws`)
Authenticate via `Authorization: Bearer <wsToken>` header or `?token=<wsToken>` query parameter.

All frames are JSON envelopes: `{ "type": "...", "roomCode": "...", "serverTimeMs": 0, "payload": { ... } }`.

> Note: `docs/PROTOCOL.md` in this repository ended at line 27 and `docs/ARCHITECTURE.md` was absent; the WS envelope and payloads below are aligned verbatim with `core/model/ConvoyModels.kt` and `ConvoyConstants.kt`.

### Client → Server
- `telemetry`: `{ "type": "telemetry", "payload": { "lat", "lng", "speedMps", "bearingDeg", "accuracyMeters", "batteryPercent?", "isEcoThermal", "timestampMs" } }` (`riderId` and `callsign` are always overwritten server-side from `wsToken`)
- `signal`: `{ "type": "signal", "payload": { "type": "FUEL" | "STOP" | "HAZARD" | "WAIT", "lat?", "lng?", "message?" } }`
- `leave`: `{ "type": "leave" }` (removes rider immediately, promotes next earliest rider if leader left, deletes room keys if empty)
- `ping`: `{ "type": "ping" }` (responds `pong`; server also sends native RFC 6455 Ping every 15s)

### Server → Client
- `room_snapshot` (always frame #1 on connect): `{ "roomCode", "leaderId", "spreadMeters", "riders": [...], "latestSignal?" }`
- `telemetry_update`: `{ "telemetry": RiderTelemetry, "presence": "LIVE", "isLeader", "lastSeenMs", "spreadMeters" }`
- `signal_broadcast`: `QuickSignal` (`id`, `riderId`, `callsign`, `type`, `lat?`, `lng?`, `timestampMs`, `message?`)
- `rider_joined`: `{ "rider": RiderState }`
- `rider_left`: `{ "riderId", "callsign", "reason", "newLeaderId?", "spreadMeters" }`
- `presence_update`: `{ "riderId", "callsign", "status": "LIVE" | "STALE" | "LOST", "previousStatus", "lastSeenMs" }`
- `pong`: `{ "type": "pong", "roomCode", "serverTimeMs" }`
- `error`: `{ "code", "message" }`

## Redis Keys
- `convoy:rooms:active` (`SET` of active room codes)
- `convoy:room:{CODE}:meta` (`HASH`: `roomCode`, `leaderId`, `createdAtMs`, `updatedAtMs`, `latestSignal`)
- `convoy:room:{CODE}:riders` (`HASH`: `riderId` → JSON `RiderState`)
- `convoy:room:{CODE}:events` (`PUB/SUB` channel)

## Local Run & Test
```powershell
cd server
go test -race ./...
docker compose up --build
```
