package com.nihar.convoy.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Monochrome OLED tactical color tokens strictly defined in `docs/DESIGN.md`.
 * Zero Material 3 pastels, zero neon gradients.
 */
object ConvoyColors {
    val BgPureBlack = Color(0xFF000000)
    val SurfacePill = Color(0xEB111111) // #111111 @ 92% alpha over map
    val SurfaceSolid = Color(0xFF111111)
    val SurfacePressed = Color(0xFF1C1C1E)
    val BorderHairline = Color(0xFF262626)
    val BorderStrong = Color(0xFF444444)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFF8E8E93)
    val TextMuted = Color(0xFF6E6E73)
    val StatusLive = Color(0xFF30D158) // Tiny indicator dot only
    val StatusStale = Color(0xFFFFB020) // Amber warning, stale 15-60s, ECO thermal
    val StatusHazard = Color(0xFFFF3B30) // Hazard banner, lost >60s, destructive leave
}
