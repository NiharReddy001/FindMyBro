# ROADMAP.md — FindMyBro2 Product Roadmap

Multi-phase product roadmap locking scope across releases so future sessions stay aligned.

---

## v1.0 (Shipped — Gang Field Test)
- Signed native Android APK (`com.nihar.convoy`, `versionName = "1.0.0"`) + Go 1.24 WebSocket server on Render (Singapore) + Upstash Redis (`rediss://`, 12h room TTL).
- Live 5G sync over HTTPS REST (`65s` cold-start timeout) and WSS WebSocket (`1s–15s` exponential backoff, `15s` server ping/pong).
- 3-stage GPS deadband filter (`GpsFilter`) and thermal-aware publish cadence (`ThermalMonitor` / `ThermalPolicy`).
- `LIVE` (`<15s`) / `STALE` (`15s–60s`) / `LOST` (`>60s`) presence failover with 5s staleness sweeper.
- Bluetooth-ducking earcons (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`).
- Light / Dark / Auto `ComposeMapColorScheme` switching with adaptive rider chevrons and edge-clamped off-screen pointers.
- 1-tap share invite, collapsed-by-default Advanced / Dev section, release cleartext disabled, and Hold-1.2s-to-Leave safety control.

---

## v1.1 (Post-Ride Visual Overhaul — Screenshot-Driven)
- Dedicated visual craftsmanship pass driven by real device screenshots from the v1.0 ride.
- Tighten pill proportions, marker visual hierarchy, typography rhythm, sheet spacing, and real-world sunlight/glare tweaks **BEFORE** adding new feature chrome.

---

## v1.5 (Navigation, Route Sync & Convoy Control)
- Leader Destination Picker + 1-call Google Routes API encoded polyline broadcast over `room:{code}:meta` and WebSocket (zero follower API quota).
- On-device `PolyUtil.isLocationOnPath()` off-route alerts + optional ducked chime.
- Pre-ride offline map corridor reminder & improved dead-zone last-known-pin age UI.
- Leader controls: long-press Regroup/Rally pin, Leader handoff, Tail/Sweeper badge, kick/clear stale ghost riders.
- 1-tap WhatsApp deep links (`convoy://join/{CODE}` or redirect URL) pre-filling the room code.

---

## v2.0 (Full Ecosystem, Ride History & India-Grade Hosting)
- PostgreSQL persistence alongside Redis for completed ride summaries (total distance, duration, max spread, top/avg speed, signal timeline) and animated route replay.
- Smart convoy alerts: configurable Convoy Split Warning (spread threshold) and Low-Battery Teammate Alert (`<15%`).
- Zero-cold-start migration of the Go Docker container to Google Cloud Run (`asia-south1` Mumbai) for sub-30ms Hyderabad latency and instant joins.
- Persistent rider preferences & squad history via Jetpack DataStore.
