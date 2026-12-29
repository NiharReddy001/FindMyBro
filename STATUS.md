# STATUS.md — FindMyBro2 Execution Ledger

## Baseline
- Branch: `wip/aar-37-2`
- Last known green release build: Hyderabad map tiles verified on device (`com.nihar.convoy`).

## Stage Progress
- [x] **Stage 0 — Contract & Models:** `AGENTS.md`, `docs/*.md`, `core/model/**` committed.
- [ ] **Agent 1 — Go + Redis Server (`server/**`):** Pending
- [ ] **Agent 2 — Location, Thermal & Audio (`core/location/**`, `core/audio/**`):** Pending
- [ ] **Agent 3 — WS & Fake Transport (`data/**`):** Pending
- [ ] **Agent 4 — OLED HUD & Lobby UI (`feature/**`, `map_style_dark.json`):** Pending
- [ ] **Stage 2 — Integrator & Release Gate:** Pending

## Integrator Handoff Notes (Workers Append Required Deps / Permissions Here)
- **Gradle dependencies requested:**
  - *(Agent 3 will list OkHttp + kotlinx-serialization versions)*
- **Manifest entries requested:**
  - *(Agent 2 will list `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`, `<service>` declaration)*
- **Verification Results:**
  - `cd server; go test -race ./...` — NOT RUN
  - `.\gradlew :app:testDebugUnitTest --no-configuration-cache` — NOT RUN
  - `.\gradlew :app:assembleRelease --no-configuration-cache` — NOT RUN