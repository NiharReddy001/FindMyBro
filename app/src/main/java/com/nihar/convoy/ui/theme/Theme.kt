package com.nihar.convoy.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val ConvoyOledColorScheme = darkColorScheme(
    primary = ConvoyColors.TextPrimary,
    onPrimary = ConvoyColors.BgPureBlack,
    primaryContainer = ConvoyColors.SurfaceSolid,
    onPrimaryContainer = ConvoyColors.TextPrimary,
    secondary = ConvoyColors.TextSecondary,
    onSecondary = ConvoyColors.BgPureBlack,
    secondaryContainer = ConvoyColors.SurfaceSolid,
    onSecondaryContainer = ConvoyColors.TextPrimary,
    tertiary = ConvoyColors.StatusStale,
    onTertiary = ConvoyColors.BgPureBlack,
    background = ConvoyColors.BgPureBlack,
    onBackground = ConvoyColors.TextPrimary,
    surface = ConvoyColors.BgPureBlack,
    onSurface = ConvoyColors.TextPrimary,
    surfaceVariant = ConvoyColors.SurfaceSolid,
    onSurfaceVariant = ConvoyColors.TextSecondary,
    outline = ConvoyColors.BorderHairline,
    outlineVariant = ConvoyColors.BorderHairline,
    error = ConvoyColors.StatusHazard,
    onError = ConvoyColors.TextPrimary,
    surfaceTint = ConvoyColors.BgPureBlack,
)

/**
 * Pure #000000 OLED theme. Dynamic color is intentionally disabled so Android wallpaper
 * palettes can never inject pastel Material 3 surfaces into the HUD.
 */
@Composable
fun FindMyBroTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = ConvoyOledColorScheme,
        typography = Typography,
        content = content,
    )
}
