# STATUS.md — FindMyBro2 Execution Ledger

## Baseline
- Branch: `monochrome_oled_convoy_hud` (branched from `wip/aar-37-2`)
- Last known green release build: `.\gradlew :app:assembleRelease --no-configuration-cache` PASS (R8 minified + lintVitalRelease + signed `app-release.apk`).

## Stage Progress
- [x] **Stage 0 — Contract & Models:** `AGENTS.md`, `docs/*.md`, `core/model/**` committed.
- [x] **Agent 1 — Go + Redis Server (`server/**`):** Complete (`net/http` ServeMux, `coder/websocket`, `go-redis/v9` with `redis.ParseURL`, REST + WS + 15s ping/pong + 5s STALE/LOST sweeper, Dockerfile + `docker-compose.yml`, unit + live WS tests).
- [x] **Agent 2 — Location, Thermal & Audio (`core/location/**`, `core/audio/**`):** Complete (`GpsFilter`, `ThermalMonitor`/`ThermalPolicy`, `FusedLocationTracker`, `LocationForegroundService`, `ConvoyAudioCueManager`).
- [x] **Agent 3 — WS & Fake Transport (`data/**`):** Complete (`ConvoyWireProtocol`, `ReconnectBackoff`, `ConvoyRoomReducer`, `OkHttpWebSocketTransport`, `FakeConvoyTransport`).
- [x] **Agent 4 — OLED HUD & Lobby UI (`feature/**`, `map_style_dark.json`):** Complete (dark no-POI map style, pure `#000000` OLED theme tokens, monochrome 2dp vector icons, `feature/lobby/` with progressive permissions + Dev Demo Mode + non-blocking OEM battery card, `feature/hud/` with 1000ms interpolated directional chevrons + upright callsign pills + edge-clamped off-screen pointers + 6s transient signal banner + tabular 44sp speed/heading pill + right thumb-rail camera mode / RECENTER pill + 4-button bottom quick-signal dock + pure black Rider List sheet with Hold-1.2s-to-Leave bar).
- [x] **Stage 2 — Integrator & Release Gate:** Complete (`MainActivity.kt` wired Lobby -> HUD with `ConvoyAppViewModel`, `LocationForegroundService` start/bind/stop lifecycle, `ConvoyAudioCueManager` cues & mute, `FLAG_KEEP_SCREEN_ON`, and dark edge-to-edge bars; `res/values/themes.xml` switched to black no-flash Material theme; unit tests + signed release build green).
- [x] **Block 2 — Friend-Proofing & Hardening (`feat/v1-polish`):** Complete (`DEFAULT_SERVER_URL` set to `https://YOUR-RENDER-APP.onrender.com` with live mode default; `OkHttpWebSocketTransport` uses a derived 65s/65s/65s `restHttpClient` for room REST calls while keeping WS `readTimeout = 0` and `pingInterval = 20s` untouched; Lobby shows `"Waking convoy server... (up to 60s on first ride)"` after 3s and moves Server URL + Demo Mode into a collapsed-by-default `"Advanced / Dev"` section; release cleartext disabled via `network_security_config.xml` and `usesCleartextTraffic="false"` with `127.0.0.1`/`localhost`/`10.0.2.2` scoped to `app/src/debug/`; edge-to-edge dark bars, `adjustResize`, and HUD-scoped `FLAG_KEEP_SCREEN_ON` verified; 1-tap share invite text updated; monochrome adaptive chevron launcher icon and `Convoy` / `Convoy Dev` labels applied).
- [x] **Block 3 — Lobby UI Overhaul & Paired Theme System (`feat/v1-polish`):** Complete (`MapThemeMode` enum + SharedPreferences-backed `ThemePreferenceStore` exposing `StateFlow<MapThemeMode>` added in `ui/theme/MapThemeMode.kt`; `ConvoyColors` converted to an immutable data class with paired `LightConvoyColors` / `DarkConvoyColors` tokens from `docs/DESIGN.md`, `LocalConvoyColors`, `LocalIsDarkTheme`, and `ConvoyTheme` composable with legacy dark-only `@Deprecated` companion constants preserved so untouched `feature/hud/**` stays high-contrast until Block 4; `MainActivity.kt` hoists `ThemePreferenceStore`, updates transparent edge-to-edge system bar icon contrast reactively via `WindowInsetsControllerCompat` (with `isNavigationBarContrastEnforced = false` on API 29+), and passes theme state/callbacks to Lobby and `HudScreen` entrypoint; `LobbyScreen.kt` rebuilt with Google Maps-style daylight/night card layout, monochrome chevron brand mark, `48dp` 3-segment `AUTO | LIGHT | DARK` pill, `56dp` uppercase Callsign / Create Convoy / Room Code / Join Convoy controls, preserved `>3s` cold-start spinner and inline `statusHazard` error banner, amber `statusStale` OEM battery check card, and collapsed-by-default `"Advanced / Dev"` footer).

## Integrator Notes & Known Follow-Ups
- **Gradle dependencies added (unchanged from `dc923d4`):**
  - Plugin: `id("org.jetbrains.kotlin.plugin.serialization") version "2.4.0"`
  - `com.google.android.gms:play-services-location:21.4.0`
  - `com.squareup.okhttp3:okhttp:5.5.1`
  - `org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0`
  - `testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")`
  - Baseline untouched: AGP `9.5.3`, `compileSdk 37.2` (`minorApiLevel = 2`), `targetSdk 36`, `maps-compose:10.1.0`, `signingConfigs` / release keystore config. Zero new deps added for UI/Lobby/HUD.
- **Manifest entries (unchanged from `dc923d4`):**
  - Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`
  - Service: `.core.location.LocationForegroundService` (`android:exported="false"`, `android:foregroundServiceType="location"`)
- **Contract / Wire Alignment (Go server is single source of truth):**
  - `docs/PROTOCOL.md` completed with the full REST, WebSocket, and Redis schema matching `server/internal/protocol/types.go` and `server/internal/server/ws.go`.
  - Android `ConvoyWireProtocol.kt`, `ConvoyRoomReducer.kt`, and `OkHttpWebSocketTransport.kt` aligned to decode Go's `room_snapshot` (top-level `serverTimeMs`, `leaderId`, nested `riders[].telemetry`), `telemetry_update`, `signal_broadcast`, `rider_joined`, `rider_left`, `presence_update`, `pong`, and `error`, and to log unknown/malformed frames via `android.util.Log.w("ConvoyWS", ...)`.
  - `server/cmd/sim-rider/main.go` updated to send nested `payload` envelopes (`speedMps`, `batteryPercent`, `isEcoThermal`, `timestampMs`, signal `type`) and log server `error` frames.
- **Audio / Foreground Service Notes:**
  - `LocationForegroundService` calls `Service.startForeground` / `stopForeground` directly to stay compatible with locked `androidx.core:core-ktx:1.10.1`.
  - `ConvoyAudioCueManager` uses `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, `CONTENT_TYPE_SONIFICATION`, and a `2000ms` watchdog release. No HFP/SCO APIs are used.
- **Verification Results:**
  - `cd server; go test -race ./...` — PASS (prior Agent 1 verification; `server/**` untouched in this change)
  - `.\gradlew :app:testDebugUnitTest --no-configuration-cache` — PASS (`36` tests, `0` failures, `0` errors)
  - `.\gradlew :app:assembleRelease --no-configuration-cache` — PASS (`BUILD SUCCESSFUL in 5m 8s`, including `lintVitalRelease`, `minifyReleaseWithR8`, `packageRelease`, `uploadCrashlyticsMappingFileRelease`).
