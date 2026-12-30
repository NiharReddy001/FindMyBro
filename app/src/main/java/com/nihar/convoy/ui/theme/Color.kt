package com.nihar.convoy.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Paired Light (Daylight Maps) and Dark (OLED Night) color tokens strictly defined in `docs/DESIGN.md`.
 * Floating pills stay opaque or 95-96% opaque so road labels never bleed through telemetry numbers.
 */
@Immutable
data class ConvoyColors(
    val canvasBg: Color,
    val surfaceCard: Color,
    val floatingPill: Color,
    val dockBg: Color,
    val borderHairline: Color,
    val pillShadowDp: Dp,
    val textPrimary: Color,
    val textSecondary: Color,
    val accentPrimary: Color,
    val onAccent: Color,
    val statusLive: Color,
    val statusStaleBg: Color,
    val statusStaleFg: Color,
    val statusHazardBg: Color,
    val statusHazardFg: Color,
) {
    /**
     * Legacy dark-only OLED constants preserved temporarily so untouched `feature/hud/`
     * files compile and stay high-contrast until Block 4 migrates the HUD to [ConvoyTheme.colors].
     */
    companion object {
        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.canvasBg in Block 4")
        val BgPureBlack = Color(0xFF000000)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.floatingPill in Block 4")
        val SurfacePill = Color(0xEB111111)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.surfaceCard in Block 4")
        val SurfaceSolid = Color(0xFF111111)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors in Block 4")
        val SurfacePressed = Color(0xFF1C1C1E)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.borderHairline in Block 4")
        val BorderHairline = Color(0xFF262626)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.borderHairline in Block 4")
        val BorderStrong = Color(0xFF444444)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.textPrimary in Block 4")
        val TextPrimary = Color(0xFFFFFFFF)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.textSecondary in Block 4")
        val TextSecondary = Color(0xFF8E8E93)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.textSecondary in Block 4")
        val TextMuted = Color(0xFF6E6E73)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.statusLive in Block 4")
        val StatusLive = Color(0xFF30D158)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.statusStaleFg in Block 4")
        val StatusStale = Color(0xFFFFB020)

        @Deprecated("Legacy dark-only token; migrate to ConvoyTheme.colors.statusHazardFg in Block 4")
        val StatusHazard = Color(0xFFFF3B30)
    }
}

val LightConvoyColors = ConvoyColors(
    canvasBg = Color(0xFFF8F9FA),
    surfaceCard = Color(0xFFFFFFFF),
    floatingPill = Color(0xF5FFFFFF), // #FFFFFF @ 96% alpha
    dockBg = Color(0xFFFFFFFF),
    borderHairline = Color(0xFFDADCE0),
    pillShadowDp = 6.dp,
    textPrimary = Color(0xFF111318),
    textSecondary = Color(0xFF5F6368),
    accentPrimary = Color(0xFF1A73E8),
    onAccent = Color(0xFFFFFFFF),
    statusLive = Color(0xFF188038),
    statusStaleBg = Color(0xFFFEF7E0),
    statusStaleFg = Color(0xFFB06000),
    statusHazardBg = Color(0xFFFCE8E6),
    statusHazardFg = Color(0xFFC5221F),
)

val DarkConvoyColors = ConvoyColors(
    canvasBg = Color(0xFF000000),
    surfaceCard = Color(0xFF111111),
    floatingPill = Color(0xF2121417), // #121417 @ 95% alpha
    dockBg = Color(0xFF000000),
    borderHairline = Color(0xFF2A2D34),
    pillShadowDp = 0.dp,
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF9AA0A6),
    accentPrimary = Color(0xFF4DA3FF),
    onAccent = Color(0xFF000000),
    statusLive = Color(0xFF30D158),
    statusStaleBg = Color(0xFF2B2108),
    statusStaleFg = Color(0xFFFFB020),
    statusHazardBg = Color(0xFF2D0E0D),
    statusHazardFg = Color(0xFFFF3B30),
)
