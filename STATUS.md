# STATUS.md — FindMyBro2 Execution Ledger

## Baseline
- Branch: `wip/aar-37-2`
- Last known green release build: Hyderabad map tiles verified on device (`com.nihar.convoy`).

## Stage Progress
- [x] **Stage 0 — Contract & Models:** `AGENTS.md`, `docs/*.md`, `core/model/**` committed.
- [x] **Agent 1 — Go + Redis Server (`server/**`):** Complete (`net/http` ServeMux, `coder/websocket`, `go-redis/v9` with `redis.ParseURL`, REST + WS + 15s ping/pong + 5s STALE/LOST sweeper, Dockerfile + `docker-compose.yml`, unit + live WS tests).
- [ ] **Agent 2 — Location, Thermal & Audio (`core/location/**`, `core/audio/**`):** Pending
- [ ] **Agent 3 — WS & Fake Transport (`data/**`):** Pending
- [ ] **Agent 1 — Go + Redis Server (`server/**`):** Pending
- [x] **Agent 2 — Location, Thermal & Audio (`core/location/**`, `core/audio/**`):** Complete (`GpsFilter`, `ThermalMonitor`/`ThermalPolicy`, `FusedLocationTracker`, `LocationForegroundService`, `ConvoyAudioCueManager`).
- [x] **Agent 3 — WS & Fake Transport (`data/**`):** Complete (`ConvoyWireProtocol`, `ReconnectBackoff`, `ConvoyRoomReducer`, `OkHttpWebSocketTransport`, `FakeConvoyTransport`).
- [ ] **Agent 4 — OLED HUD & Lobby UI (`feature/**`, `map_style_dark.json`):** Pending
- [ ] **Stage 2 — Integrator & Release Gate:** Pending

## Integrator Handoff Notes (Workers Append Required Deps / Permissions Here)
<<<<<<< HEAD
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
=======
- **Gradle dependencies added (`app/build.gradle.kts`):**
  - Plugin: `id("org.jetbrains.kotlin.plugin.serialization") version "2.4.0"`
  - `com.google.android.gms:play-services-location:21.4.0`
  - `com.squareup.okhttp3:okhttp:5.5.1`
  - `org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0`
  - `testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")`
  - Baseline untouched: AGP `9.5.3`, `compileSdk 37.2` (`minorApiLevel = 2`), `targetSdk 36`, `maps-compose:10.1.0`, `signingConfigs` / release keystore config.
- **Manifest entries added (`app/src/main/AndroidManifest.xml`):**
  - Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`
  - Service: `.core.location.LocationForegroundService` (`android:exported="false"`, `android:foregroundServiceType="location"`)
- **Contract / Doc Notes for Agent 1 & Integrator:**
  - `docs/ARCHITECTURE.md` was absent on both `b0e336b` and `wip/aar-37-2` (`d25ea5d`), and `docs/PROTOCOL.md` in `d25ea5d` was truncated at line 27 after `POST /v1/rooms`.
  - Branch `android_runtime_engine` was fast-forwarded from `b0e336b` to `wip/aar-37-2` (`d25ea5d`) to pick up Stage 0 models and SDK 37.2 config.
  - Wire DTOs in `data/transport/ConvoyWireProtocol.kt` strictly use `camelCase` + UTC epoch ms matching `docs/PROTOCOL.md` and `core/model/ConvoyModels.kt`:
    - REST: `GET /healthz`, `POST /v1/rooms`, `POST /v1/rooms/{roomCode}/join`
    - WS: `GET /v1/ws?roomCode=<code>` with `Authorization: Bearer <wsToken>` header
    - Envelope: `{ "type": "...", "timestampMs": <Long>, "payload": { ... } }` (`telemetry`, `signal`, `ping`, `leave` outbound; `room_snapshot`, `telemetry`, `signal`, `rider_left`, `pong`, `error` inbound; unknown types ignored).
- **Audio / Foreground Service Notes:**
  - `LocationForegroundService` calls `Service.startForeground` / `stopForeground` directly to stay compatible with locked `androidx.core:core-ktx:1.10.1` (`ServiceCompat.startForeground` requires `1.12.0+`).
  - `ConvoyAudioCueManager` uses `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, `CONTENT_TYPE_SONIFICATION`, and a `2000ms` watchdog release. No HFP/SCO APIs are used.
- **Verification Results:**
  - `cd server; go test -race ./...` — NOT RUN
  - `.\gradlew :app:testDebugUnitTest --no-configuration-cache` — PASS (`26` tests, `0` failures, `0` errors; verified with temporary gitignored `secrets.properties` placeholder removed after run, and local gitignored `app/google-services.json` restored from `b0e336b`)
>>>>>>> android_runtime_engine
  - `.\gradlew :app:assembleRelease --no-configuration-cache` — NOT RUN