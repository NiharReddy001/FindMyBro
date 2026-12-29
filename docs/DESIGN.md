### 4. `docs/DESIGN.md` (Monochrome OLED HUD & Glove Ergonomics)

```markdown
# DESIGN.md — FindMyBro2 OLED Convoy HUD

## Aesthetic Direction
Monochrome OLED tactical instrument cluster (Nothing OS-inspired stark geometry).
- **Goal:** Pass the 2-second handlebar glance test in harsh Hyderabad midday sun and night traffic.
- **Strictly Forbidden:** Pastel Material 3 tonal cards, neon cyan/purple gradients, drop-shadow soup, cluttered floating action menus, or default Google Maps POI icons.

## Color Tokens
- `BgPureBlack`: `#000000` (top bar, bottom dock, sheets, OLED power saver)
- `SurfacePill`: `#111111` (floating telemetry pills, 92% alpha over map)
- `BorderHairline`: `#262626` (`1dp` crisp outlines on all pills and buttons)
- `TextPrimary`: `#FFFFFF` (speed, callsigns, active labels)
- `TextSecondary`: `#8E8E93` (units, secondary labels, timestamps)
- `StatusLive`: `#30D158` (tiny 8dp indicator dot only—never flood surfaces with green)
- `StatusStale`: `#FFB020` (amber warning, stale riders 15–60s, `ECO THERMAL` pill)
- `StatusHazard`: `#FF3B30` (hazard banner, lost riders > 60s, destructive leave action)

## Typography
- Primary numeric telemetry (speed, convoy spread, distances): Bold sans/mono with `fontFeatureSettings = "tnum"` (tabular numerals) so digits never jitter horizontally while accelerating.
- Callsigns & status tags: Uppercase, tight letter-spacing (`+0.08em`), high contrast.

## Dark Map Style (`app/src/main/res/raw/map_style_dark.json`)
- Land `#0A0A0A`, Water `#05090E`, Local roads `#1B1B1B`, Arterial/Highways `#2E2E2E` with subtle `#444444` casing.
- `poi`, `poi.business`, `transit` -> `visibility: off`. Keep major neighborhood/highway labels muted (`#6E6E73`).

## HUD Screen Layout Zones
1. **Top Telemetry Strip (`56dp` height, safe-area padded):**
   - Left pill: `[● 4/4 LIVE  •  320m SPREAD]` (tap opens Rider List bottom sheet).
   - Right controls: Room code badge (tap copies/shares), optional `ECO` amber chip when thermally throttled, and 1-tap Audio Mute toggle (`48dp` target).
2. **Center Map Canvas (Full Bleed):**
   - Self puck + rotated high-contrast directional chevrons for teammates (white = `LIVE`, amber = `STALE`, dimmed red = `LOST`), labeled with uppercase callsign pill.
   - **Off-Screen Edge Pointers:** Any teammate outside `projection.visibleRegion` clamps to a `24dp` inner frame edge showing directional arrow + callsign + distance (e.g., `◀ ARJUN 1.4km`). Tapping a pointer focuses the camera on that rider.
   - **Transient Signal Banner:** Top-center below top bar, auto-dismisses after `6s` (`NIHAR • FUEL • 400m`), high-contrast border matching severity.
3. **Bottom-Left Speed Pill (Floating above dock):**
   - `44sp` bold tabular speed numeral + `km/h` sub-label + compact cardinal heading (`N`, `NE`, `SW`).
4. **Right Thumb Rail:**
   - `56dp` circular Camera Mode button cycling `FOLLOW` (heading-up) -> `ALL` (fit convoy bounds). Manual map pan automatically enters `FREE_PAN` and turns this button into an oversized high-contrast `RECENTER` pill.
5. **Bottom Quick-Signal Dock (`68dp` height, `56dp` min touch height):**
   - Four equal-width tactile buttons separated by `1dp` `#262626` dividers: **FUEL**, **STOP**, **HAZARD**, **WAIT**.
   - **Leave Ride** is intentionally NOT in the bottom dock—place a **Hold 1.2s to Leave Ride** bar inside the Top Rider Sheet so riding gloves never trigger accidental exits.