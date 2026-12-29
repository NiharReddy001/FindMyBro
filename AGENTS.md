# AGENTS.md — FindMyBro2 Execution Rules

## Working Baseline (DO NOT BREAK)
- Repo root: `C:\Users\salla\AndroidStudioProjects\FindMyBro2`
- Branch: `wip/aar-37-2`
- Android SDK & Gradle: `D:\AndroidDev\Sdk` and `D:\AndroidDev\.gradle`
- Packages: `com.nihar.convoy` (release), `com.nihar.convoy.dev` (debug)
- Build toolchain: AGP `9.5.3`, `compileSdk 37.2` (`minorApiLevel = 2`), `targetSdk 36`, `minSdk 26`
- Locked deps: `maps-compose 10.1.0`, Compose `1.13.1`, Firebase BOM `35.3.0`
- Release keystore: `C:\Users\salla\Keys\convoy-release.jks` (NEVER commit `.jks`, API keys, or `local.properties`)

## Hard Prohibitions for Parallel Workers (Agents 1–4)
1. NEVER downgrade or alter AGP, Gradle wrapper, `compileSdk`, `minorApiLevel`, or `maps-compose`.
2. NEVER edit shared glue files during parallel execution:
   - `settings.gradle.kts`, `build.gradle.kts`, `app/build.gradle.kts`, `gradle/libs.versions.toml`
   - `app/src/main/AndroidManifest.xml`, `app/src/main/java/com/nihar/convoy/MainActivity.kt`
   - `app/google-services.json`
   *(If your code needs a new dependency or manifest permission, list it under "Integrator Handoff" in `STATUS.md`.)*
3. NEVER run `./gradlew` concurrently across parallel agents. Only Agent 1 runs `go test -race ./...`; full Android builds run in Stage 2 (Integrator).
4. NEVER invent JSON fields or enum names outside `docs/PROTOCOL.md`.
5. ALWAYS update your section in `STATUS.md` before finishing.

## Strict File Ownership Map
- **Stage 0 (Shared Contract — Read-Only for Agents 1–4):**
  - `AGENTS.md`, `STATUS.md`, `docs/*.md`
  - `app/src/main/java/com/nihar/convoy/core/model/**`
- **Agent 1 (Go + Redis Server):** `server/**`
- **Agent 2 (Android Location, Thermal & Audio):**
  - `app/src/main/java/com/nihar/convoy/core/location/**`
  - `app/src/main/java/com/nihar/convoy/core/audio/**`
  - `app/src/test/java/com/nihar/convoy/core/**`
- **Agent 3 (Android WebSocket & Fake Transport):**
  - `app/src/main/java/com/nihar/convoy/data/**`
  - `app/src/test/java/com/nihar/convoy/data/**`
- **Agent 4 (OLED HUD & Lobby UI):**
  - `app/src/main/java/com/nihar/convoy/feature/**`
  - `app/src/main/res/raw/map_style_dark.json`
- **Stage 2 (Integrator):** Glue files (`build.gradle.kts`, `AndroidManifest.xml`, `MainActivity.kt`, DI wiring) + final release verification.

## Verification Commands (PowerShell)
- Go Server: `cd server; go test -race ./...`
- Android Unit Tests (Integrator / sequential only): `.\gradlew :app:testDebugUnitTest --no-configuration-cache`
- Android Release Gate (Integrator only): `.\gradlew :app:assembleRelease --no-configuration-cache`