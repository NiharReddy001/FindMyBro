# STATUS.md — FindMyBro2 Execution Ledger

## Baseline
- Branch: `wip/aar-37-2`
- Last known green release build: Hyderabad map tiles verified on device (`com.nihar.convoy`).

## Stage Progress
- [x] **Stage 0 — Contract & Models:** `AGENTS.md`, `docs/*.md`, `core/model/**` committed.
- [x] **Agent 1 — Go + Redis Server (`server/**`):** Complete (`net/http` ServeMux, `coder/websocket`, `go-redis/v9` with `redis.ParseURL`, REST + WS + 15s ping/pong + 5s STALE/LOST sweeper, Dockerfile + `docker-compose.yml`, unit + live WS tests).
- [ ] **Agent 2 — Location, Thermal & Audio (`core/location/**`, `core/audio/**`):** Pending
- [ ] **Agent 3 — WS & Fake Transport (`data/**`):** Pending
- [ ] **Agent 4 — OLED HUD & Lobby UI (`feature/**`, `map_style_dark.json`):** Pending
- [ ] **Stage 2 — Integrator & Release Gate:** Pending

## Integrator Handoff Notes (Workers Append Required Deps / Permissions Here)
- **Gradle dependencies requested:**
  - *(Agent 3 will list OkHttp + kotlinx-serialization versions)*
- **Manifest entries requested:**
  - *(Agent 2 will list `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`, `<service>` declaration)*
- **Agent 1 — Protocol / Server Contract Notes:**
  - `docs/ARCHITECTURE.md` was not present in the repo and `docs/PROTOCOL.md` ended at line 27 inside `POST /v1/rooms`. WS envelope and event payloads were aligned verbatim with `core/model/ConvoyModels.kt` and `ConvoyConstants.kt` and documented in `server/README.md`.
  - WS auth accepts `Authorization: Bearer <wsToken>` or `?token=<wsToken>`. Envelope shape: `{ "type", "roomCode", "serverTimeMs", "payload" }` (`telemetry` / `signal` / `leave` / `ping` inbound; `room_snapshot` / `telemetry_update` / `signal_broadcast` / `rider_joined` / `rider_left` / `presence_update` / `pong` / `error` outbound).
  - Go `1.26` module directive used because `coder/websocket@v1.8.17` and `redis/go-redis/v9@v9.24.1` both require Go `1.26+`.
- **Verification Results:**
  - `cd server; go test -race ./...` — PASS (Go 1.27.5 extracted at `C:\Users\salla\.local\go\bin` with MSYS2 `gcc`; `go vet ./...`, race tests across all 6 tested packages, and static `linux/amd64` build all succeeded)
  - `.\gradlew :app:testDebugUnitTest --no-configuration-cache` — NOT RUN
  - `.\gradlew :app:assembleRelease --no-configuration-cache` — NOT RUN