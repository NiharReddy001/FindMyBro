# PROTOCOL.md — Wire Contract & Redis Schema (v1)

All JSON keys use `camelCase`. All timestamps are UTC epoch milliseconds (`Int64` / `Long`).
Go server (`server/internal/protocol/types.go`, `server/internal/server/ws.go`) is the single source of truth.
Go server uses `net/http` (`http.NewServeMux`), `github.com/coder/websocket`, and `github.com/redis/go-redis/v9` (`redis.ParseURL(os.Getenv("REDIS_URL"))` for local Redis & Upstash `rediss://` compatibility).

## 1. Environment Variables (`server/`)
- `PORT` (default `8080`)
- `REDIS_URL` (e.g. `redis://localhost:6379/0` or `rediss://default:<pass>@<host>:6379`)
- `CONVOY_TOKEN_SECRET` (required in prod; dev fallback allowed only if `ENV=dev`)

## 2. REST API
### `GET /healthz`
- Verifies Redis `PING`.
- `200 OK`: `{ "status": "ok", "redis": "ok", "serverTimeMs": 1767052800000 }`
- `503 Service Unavailable`: `{ "status": "degraded", "redis": "error", "serverTimeMs": 1767052800000 }`

### `POST /v1/rooms`
- Request: `{ "callsign": "NIHAR" }` (trimmed, 2–16 chars, uppercase `^[A-Z0-9_-]{2,16}$`)
- Behavior: Generates unique 6-char room code (alphabet `ABCDEFGHJKLMNPQRSTUVWXYZ23456789`, no O/0/I/1), UUIDv4 `riderId`, and HMAC-SHA256 `wsToken` (TTL 12h).
- `201 Created`:
```json
{
  "roomCode": "K7M2P9",
  "riderId": "9f3c2a10-8b2d-4c11-a011-2c91f4d0e112",
  "callsign": "NIHAR",
  "isLeader": true,
  "wsToken": "<base64url(payload).base64url(hmacSha256)>",
  "createdAtMs": 1767052800000,
  "expiresAtMs": 1767096000000
}
```

### `POST /v1/rooms/{code}/join`
- Request: `{ "callsign": "ARJUN" }` (same validation rules; extra fields ignored)
- `200 OK`: Same `RoomSessionResponse` shape with `isLeader: false`.

### Error Responses
- `{ "error": "<code>", "message": "<human-readable message>" }`

## 3. WebSocket Endpoint
- `GET /v1/ws`
- Auth: `Authorization: Bearer <wsToken>` header (preferred; used by Android) or `?token=<wsToken>` query parameter.
- Server subscribes to Redis Pub/Sub channel `convoy:room:{<code>}:events` before reading the initial snapshot, then sends `room_snapshot` as frame #1.
- RFC 6455 Ping/Pong heartbeat every 15s (10s pong timeout).

## 4. Client -> Server WebSocket Envelopes
Envelope:
```json
{ "type": "<msgType>", "timestampMs": 1767052800000, "payload": { ... } }
```
(`timestampMs` is optional on Go input; `payload` is required for `telemetry` and `signal`.)

- **`telemetry`**:
```json
{
  "type": "telemetry",
  "timestampMs": 1767052800000,
  "payload": {
    "riderId": "<ignored; set from wsToken>",
    "callsign": "<ignored; set from wsToken>",
    "lat": 17.4401,
    "lng": 78.3489,
    "speedMps": 14.2,
    "bearingDeg": 142.5,
    "accuracyMeters": 4.5,
    "batteryPercent": 84,
    "isEcoThermal": false,
    "timestampMs": 1767052800000
  }
}
```
- **`signal`**:
```json
{
  "type": "signal",
  "timestampMs": 1767052800000,
  "payload": {
    "type": "FUEL",
    "lat": 17.4401,
    "lng": 78.3489,
    "message": "Optional note (max 120 chars)"
  }
}
```
  (`type` ∈ `FUEL | STOP | HAZARD | WAIT`; `lat`/`lng` optional and must both be provided if set, otherwise server falls back to the rider's latest telemetry.)
- **`leave`**: `{ "type": "leave", "timestampMs": 1767052800000, "payload": { "roomCode": "K7M2P9", "riderId": "..." } }`
- **`ping`**: `{ "type": "ping", "timestampMs": 1767052800000 }`

## 5. Server -> Client WebSocket Envelopes
Envelope:
```json
{ "type": "<msgType>", "roomCode": "K7M2P9", "serverTimeMs": 1767052800000, "payload": { ... } }
```

- **`room_snapshot`** (sent immediately on connect):
  - `payload`: `{ roomCode, leaderId, spreadMeters, riders: [RiderState], latestSignal? }`
  - `RiderState`: `{ riderId, callsign, isLeader, presence: "LIVE"|"STALE"|"LOST", joinedAtMs, lastSeenMs, telemetry?: RiderTelemetry }`
- **`telemetry_update`** (broadcast via Redis Pub/Sub on every valid `telemetry`):
  - `payload`: `{ telemetry: RiderTelemetry, presence, isLeader, lastSeenMs, spreadMeters }`
- **`signal_broadcast`** (broadcast via Redis Pub/Sub on every valid `signal`):
  - `payload`: `{ id, riderId, callsign, type, lat?, lng?, timestampMs, message? }`
- **`rider_joined`**:
  - `payload`: `{ rider: RiderState }`
- **`rider_left`**:
  - `payload`: `{ riderId, callsign, reason, newLeaderId?, spreadMeters }`
- **`presence_update`** (emitted by 5s staleness sweeper and on recovery to `LIVE`):
  - `payload`: `{ riderId, callsign, status, previousStatus, lastSeenMs }`
- **`pong`**: `{ "type": "pong", "roomCode": "K7M2P9", "serverTimeMs": 1767052800000 }`
- **`error`**: `{ "type": "error", "roomCode": "K7M2P9", "serverTimeMs": 1767052800000, "payload": { "code": "...", "message": "..." } }`

Presence thresholds: `LIVE` `< 15s`, `STALE` `15s–60s`, `LOST` `> 60s`.

## 6. Redis Schema (Hash-Tagged Slot `{roomCode}`)
- `convoy:rooms:active` — SET of active room codes
- `convoy:room:{<code>}:meta` — HASH (`roomCode`, `leaderId`, `createdAtMs`, `updatedAtMs`, `latestSignal`)
- `convoy:room:{<code>}:riders` — HASH (`riderId` -> JSON `RiderState`)
- `convoy:room:{<code>}:events` — Pub/Sub channel carrying encoded server `Envelope` JSON
- Room key TTL: `12h` (refreshed on mutations)
