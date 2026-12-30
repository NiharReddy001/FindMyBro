# DESIGN.md — FindMyBro2 Convoy HUD & Lobby Design System

## 1. Visual Philosophy & Ergonomics
Google Maps–grade daytime clarity paired with true-black OLED night comfort.
- **Primary Goal:** Pass the **2-second handlebar glance test** both in harsh midday Hyderabad sunlight and on unlit night highways.
- **Core Layout Geometry:** Identical across Light and Dark modes—full-bleed interactive map canvas framed by high-contrast floating pills, oversized circular map controls, and a glove-friendly bottom quick-signal dock.
- **Strictly Forbidden:** Neon/cyberpunk gradients, translucent low-contrast glassmorphism (unreadable in direct sun), cluttered floating sub-menus, or touch targets smaller than `48dp` (`56dp+` required for every in-ride control).

---

## 2. Theme System (`AUTO` / `LIGHT` / `DARK`)

### `MapThemeMode` Contract
- Persist `enum class MapThemeMode { AUTO, LIGHT, DARK }` locally via `SharedPreferences` (zero extra Gradle dependencies). Default: `AUTO`.
- Resolve `isDarkTheme: Boolean` once at the root composable:
  - `LIGHT` -> `false`
  - `DARK` -> `true`
  - `AUTO` -> `isSystemInDarkTheme()`
- **1-Tap Ride Switch:** Expose a segmented `AUTO | LIGHT | DARK` picker in the Lobby, plus a compact 1-tap Light/Dark override icon in the HUD top bar so riders can instantly escape afternoon screen glare without leaving the map.

### Native Google Maps Styling (`maps-compose 10.1.0`)
- Pass `mapColorScheme` directly to `GoogleMap(...)`:
  - `MapThemeMode.LIGHT` -> `ComposeMapColorScheme.LIGHT`
  - `MapThemeMode.DARK` -> `ComposeMapColorScheme.DARK`
  - `MapThemeMode.AUTO` -> `ComposeMapColorScheme.FOLLOW_SYSTEM`
- **CRITICAL GUARDRAIL:** Keep `MapProperties.mapStyleOptions = null`. Do **NOT** load `R.raw.map_style_dark` alongside `ComposeMapColorScheme`—custom JSON styles override the native scheme and trap Light mode in dark tiles.
- Disable built-in Google Maps zoom controls (`zoomControlsEnabled = false`) and default My-Location button (`myLocationButtonEnabled = false`); use our oversized right-rail camera control instead.

### Android 16 (`targetSdk 36`) Edge-to-Edge System Bars
System bar icon contrast MUST react dynamically to `isDarkTheme`:
- **Light Mode (`isDarkTheme = false`):** Transparent status/navigation bars with **dark icons** (`isAppearanceLightStatusBars = true`, `isAppearanceLightNavigationBars = true`).
- **Dark Mode (`isDarkTheme = true`):** Transparent status/navigation bars with **white icons** (`isAppearanceLightStatusBars = false`, `isAppearanceLightNavigationBars = false`).

---

## 3. Paired Color Tokens (`ConvoyColors`)

Provide a single `LocalConvoyColors` `CompositionLocal` holding paired Light and Dark tokens. Floating pills stay **opaque or 96% opaque** (never washed-out translucent) so road labels never bleed through telemetry numbers.

| Token | Light Mode (Daylight Maps) | Dark Mode (OLED Night) | Usage |
|---|---|---|---|
| `CanvasBg` | `#F8F9FA` | `#000000` | Lobby background, bottom sheets |
| `SurfaceCard` | `#FFFFFF` | `#111111` | Lobby cards, input fields, sheet rows |
| `FloatingPill` | `#FFFFFF` (96% alpha) | `#121417` (95% alpha) | HUD top telemetry bar, speed pill, camera button |
| `DockBg` | `#FFFFFF` | `#000000` | Bottom quick-signal dock |
| `BorderHairline` | `#DADCE0` | `#2A2D34` | `1dp` crisp outlines on pills, inputs, and dividers |
| `PillShadow` | `6dp` ambient shadow | `0dp` (rely on `1dp` border) | Separates white pills from bright daylight map tiles |
| `TextPrimary` | `#111318` | `#FFFFFF` | Speed readout, callsigns, primary labels |
| `TextSecondary` | `#5F6368` | `#9AA0A6` | Units (`km/h`), timestamps, helper labels |
| `AccentPrimary` | `#1A73E8` | `#4DA3FF` | Self puck, active mode ring, primary CTA |
| `OnAccent` | `#FFFFFF` | `#000000` | Text/icons on primary accent fills |
| `StatusLive` | `#188038` | `#30D158` | Live indicator dot (8dp max—never flood pills) |
| `StatusStaleBg` | `#FEF7E0` | `#2B2108` | Amber banner/chip background (15–60s stale, `ECO`) |
| `StatusStaleFg` | `#B06000` | `#FFB020` | Amber icon/text/chevron tint |
| `StatusHazardBg` | `#FCE8E6` | `#2D0E0D` | Red hazard banner & destructive leave fill |
| `StatusHazardFg` | `#C5221F` | `#FF3B30` | Red icon/text/lost chevron tint |

---

## 4. Adaptive Rider Chevrons & Map Overlays

`ComposeMapColorScheme` only styles Google's base map—every custom marker and overlay MUST adapt to `isDarkTheme` so icons never blend into white highways or black night tiles.

### Self Marker (Navigation Puck)
- Google Maps–style directional puck: `AccentPrimary` fill (`#1A73E8` Light / `#4DA3FF` Dark) with a crisp `3dp` solid white outer ring (`#FFFFFF`) and directional heading cone.

### Teammate Directional Chevrons
Render crisp vector bitmaps rotated to interpolated `bearingDeg` (`1000ms` shortest-arc interpolation) with a mandatory **high-contrast outer halo stroke (`2.5dp`)** so chevrons cut cleanly through highway lines:
- **`LIVE` (0–15s):**
  - Light mode: `#111318` dark charcoal chevron + `#FFFFFF` outer halo.
  - Dark mode: `#FFFFFF` crisp white chevron + `#000000` outer halo.
  - Leader badge: subtle crown/star accent or `AccentPrimary` tip.
- **`STALE` (15–60s):**
  - Fill: `#F29900` (Light) / `#FFB020` (Dark) with contrasting `#FFFFFF` / `#000000` halo.
- **`LOST` (> 60s):**
  - Fill: `#C5221F` (Light) / `#FF3B30` (Dark) at `65%` alpha, holding last-known coordinates.

### Callsign Badges (Attached to Marker)
- Compact rounded pill (`RoundedCornerShape(6.dp)`) directly above/below chevron:
  - Light mode: `#FFFFFF` background, `1dp` `#111318` (20% alpha) border, `#111318` bold uppercase text (`11sp`).
  - Dark mode: `#111111` background, `1dp` `#2A2D34` border, `#FFFFFF` bold uppercase text (`11sp`).
  - Include a tiny `6dp` status dot (`StatusLive` / `StatusStaleFg` / `StatusHazardFg`).

### Off-Screen Edge Pointers
- Any non-self rider outside `projection.visibleRegion` clamps to a `16dp` inner safe margin (respecting top bar, speed pill, and bottom dock bounds).
- Pill layout: `[Directional Arrow] [CALLSIGN] [1.4km]` using `FloatingPill` + `BorderHairline` + `PillShadow` (or `StatusStaleBg`/`StatusHazardBg` border tint if stale/lost).
- Minimum `48dp` tap target; tapping immediately pans/animates the camera to that rider.

---

## 5. Typography Rules
- **Numeric Telemetry (Speed, Convoy Spread, Rider Distances):** Bold sans-serif (`FontWeight.Bold`) with `fontFeatureSettings = "tnum"` (tabular numerals) so digits never jitter horizontally during acceleration.
- **Speed Readout:** `44sp` bold tabular numeral paired with `12sp` uppercase `km/h` and compact cardinal heading (`N`, `NE`, `E`, `SE`, `S`, `SW`, `W`, `NW`).
- **Callsigns, Room Codes & Action Labels:** Uppercase, `FontWeight.SemiBold` / `Bold`, `+0.06em` letter spacing for instant legibility through visor/glare.

---

## 6. Screen Layouts & `WindowInsets` Discipline

### A. Lobby Screen (`feature/lobby/`)
Clean, focused utility layout built for 5-second squad setup before pulling out:
- Wrap root in `CanvasBg` with `safeDrawingPadding()` + `imePadding()` inside a scrollable column so keyboards never obscure action buttons.
- **Header:** Compact `Convoy` wordmark + monochrome mark on the left; compact 3-segment theme pill (`AUTO | LIGHT | DARK`) on the right.
- **Primary Card (`SurfaceCard`, `16dp` corners, `1dp` `BorderHairline`):**
  - Uppercase **Callsign** input (`56dp` height).
  - Full-width primary **Create Convoy** button (`56dp` height, `AccentPrimary` fill).
  - Clean `OR` hairline divider + 6-character **Room Code** input (`56dp` height, monospace/tabular uppercase) paired with **Join Convoy** button (`56dp` height).
  - Cold-start indicator: when Create/Join exceeds `3s`, show inline spinner + `"Waking convoy server... (up to 60s on first ride)"` and lock duplicate taps.
- **OEM Battery Check Card:** Non-blocking status card shown only when `!isIgnoringBatteryOptimizations`; crisp warning copy + 1-tap button to open OEM battery/autostart settings.
- **Advanced / Dev (Collapsed by Default):** Single subtle footer toggle revealing Server URL and Dev Demo Mode (never expanded by default for friends).

### B. Active HUD Screen (`feature/hud/`)
Full-bleed Google Maps–style riding cockpit.

#### Mandatory `GoogleMap` Padding Rule
Pass `contentPadding = PaddingValues(top = topBarTotalHeight, bottom = bottomDockTotalHeight)` into `GoogleMap(...)` so map centering, camera `FIT_CONVOY` bounds, the compass, and the Google logo always sit cleanly **between** the top strip and bottom dock—never hidden underneath UI chrome.

#### Screen Zones
1. **Top Telemetry Strip (`statusBarsPadding()` + `12dp` top/horizontal margin):**
   - **Left Pill (tappable -> opens Rider List sheet, `48dp+` height):** `[● 3/3 LIVE  •  420m]` with tabular spread distance.
   - **Right Cluster (`8dp` spacing):**
     - **Room Code Share Pill (`48dp` height):** Displays `K7M2P9` + share icon; 1-tap opens Android Share Sheet.
     - **Optional `ECO` Chip:** Appears only when `thermalThrottled = true` (`StatusStaleBg` / `StatusStaleFg`).
     - **Theme Quick-Toggle (`48dp` circular pill):** Sun/Moon icon switching Light <-> Dark immediately.
     - **Audio Mute Toggle (`48dp` circular pill):** Speaker On/Off icon (shows clear muted state when visual-only).
2. **Transient Signal Banner (Top-center directly below Top Strip):**
   - Auto-dismisses after `6s`. High-contrast pill (`StatusHazardBg`/`StatusHazardFg` for `HAZARD`; `StatusStaleBg`/`StatusStaleFg` for `FUEL`/`STOP`/`WAIT`) showing `[ICON] NIHAR • FUEL • 400m`.
3. **Bottom-Left Speed Pill (Floating `12dp` above Bottom Dock):**
   - `FloatingPill` container (`16dp` radius, `BorderHairline`, `PillShadow`): `44sp` tabular speed + `km/h` + cardinal heading badge (`NE`).
4. **Right Thumb Rail (Floating `12dp` above Bottom Dock):**
   - **Camera Mode Button (`56dp` circular pill in `FOLLOW` / `FIT_CONVOY`):** Clean Maps-style compass/group icon.
   - **Auto-Expanded `RECENTER` Pill (in `FREE_PAN`):** Manual map drag flips this control into a prominent `56dp`-tall pill (`[⌖ RECENTER]`) in `AccentPrimary` or high-contrast `FloatingPill` so gloved thumbs snap back to tracking in one tap.
5. **Bottom Quick-Signal Dock (`navigationBarsPadding()`, `64dp` minimum button height):**
   - Full-width `DockBg` bar with `1dp` top `BorderHairline`.
   - Four equal-width glove-friendly buttons (`minHeight = 64.dp`, separated by `1dp` `BorderHairline` dividers): **FUEL**, **STOP**, **HAZARD** (subtle red icon/accent), **WAIT**.
   - Pressing a signal provides immediate haptic feedback (`HapticFeedbackType.LongPress` or `TextHandleMove`) and brief visual press confirmation.
   - **Safety Rule:** NEVER put a Leave Ride button in the bottom dock.
6. **Rider List & Controls Modal Sheet (Opened from Top Left Pill):**
   - Pure `CanvasBg` / `SurfaceCard` list showing each rider's callsign, leader tag, live status badge (`LIVE` / `STALE` / `LOST`), distance from self, speed, battery %, and last-seen age; tapping any rider focuses the map on them.
   - Quick **Share Room Invite** button at top of sheet.
   - Bottom pinned **Hold 1.2s to Leave Ride** progress button (`56dp` height, `StatusHazardBg` fill with sweeping `StatusHazardFg` progress bar) so accidental glove taps never terminate tracking.