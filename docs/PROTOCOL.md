# PROTOCOL.md — Wire Contract & Redis Schema (v1)

All JSON keys use `camelCase`. All timestamps are UTC epoch milliseconds (`Int64` / `Long`).
Go server uses `net/http` (`http.NewServeMux`), `github.com/coder/websocket`, and `github.com/redis/go-redis/v9` (`redis.ParseURL(os.Getenv("REDIS_URL"))` for local Redis & Upstash `rediss://` compatibility).

## 1. Environment Variables (`server/`)
- `PORT` (default `8080`)
- `REDIS_URL` (e.g. `redis://localhost:6379/0` or `rediss://default:<pass>@<host>:6379`)
- `CONVOY_TOKEN_SECRET` (required in prod; dev fallback allowed only if `ENV=dev`)

## 2. REST API
### `GET /healthz`
- Verifies Redis `PING`.
- `200 OK`: `{ "status": "ok", "redis": "ok", "serverTimeMs": 1767052800000 }`

### `POST /v1/rooms`
- Request: `{ "callsign": "NIHAR" }` (trimmed, 2–16 chars, uppercase A-Z/0-9/dash/underscore)
- Behavior: Generates unique 6-char room code (alphabet `ABCDEFGHJKLMNPQRSTUVWXYZ23456789`, no O/0/I/1), UUIDv4 `riderId`, and HMAC-SHA256 `wsToken` (TTL 12h).
- `201 Created`:
```json
{
  "roomCode": "K7M2P9",
  "riderId": "9f3c2a10-8b2d-4c11-a011-2c91f4d0e112",
  "callsign": "NIHAR",
  "isLeader": true,
  "wsToken": "<base64url(payload).base64url(hmacSha256)>"
}
