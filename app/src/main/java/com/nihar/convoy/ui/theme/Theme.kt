package com.nihar.convoy.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

val LocalConvoyColors = staticCompositionLocalOf { DarkConvoyColors }
val LocalIsDarkTheme = staticCompositionLocalOf { true }

private val ConvoyLightColorScheme = lightColorScheme(
    primary = LightConvoyColors.accentPrimary,
    onPrimary = LightConvoyColors.onAccent,
    primaryContainer = LightConvoyColors.surfaceCard,
    onPrimaryContainer = LightConvoyColors.textPrimary,
    secondary = LightConvoyColors.textSecondary,
    onSecondary = LightConvoyColors.onAccent,
    secondaryContainer = LightConvoyColors.surfaceCard,
    onSecondaryContainer = LightConvoyColors.textPrimary,
    tertiary = LightConvoyColors.statusStaleFg,
    onTertiary = LightConvoyColors.onAccent,
    background = LightConvoyColors.canvasBg,
    onBackground = LightConvoyColors.textPrimary,
    surface = LightConvoyColors.surfaceCard,
    onSurface = LightConvoyColors.textPrimary,
    surfaceVariant = LightConvoyColors.canvasBg,
    onSurfaceVariant = LightConvoyColors.textSecondary,
    outline = LightConvoyColors.borderHairline,
    outlineVariant = LightConvoyColors.borderHairline,
    error = LightConvoyColors.statusHazardFg,
    onError = LightConvoyColors.onAccent,
    errorContainer = LightConvoyColors.statusHazardBg,
    onErrorContainer = LightConvoyColors.statusHazardFg,
    surfaceTint = LightConvoyColors.surfaceCard,
)

private val ConvoyDarkColorScheme = darkColorScheme(
    primary = DarkConvoyColors.accentPrimary,
    onPrimary = DarkConvoyColors.onAccent,
    primaryContainer = DarkConvoyColors.surfaceCard,
    onPrimaryContainer = DarkConvoyColors.textPrimary,
    secondary = DarkConvoyColors.textSecondary,
    onSecondary = DarkConvoyColors.onAccent,
    secondaryContainer = DarkConvoyColors.surfaceCard,
    onSecondaryContainer = DarkConvoyColors.textPrimary,
    tertiary = DarkConvoyColors.statusStaleFg,
    onTertiary = DarkConvoyColors.onAccent,
    background = DarkConvoyColors.canvasBg,
    onBackground = DarkConvoyColors.textPrimary,
    surface = DarkConvoyColors.surfaceCard,
    onSurface = DarkConvoyColors.textPrimary,
    surfaceVariant = DarkConvoyColors.surfaceCard,
    onSurfaceVariant = DarkConvoyColors.textSecondary,
    outline = DarkConvoyColors.borderHairline,
    outlineVariant = DarkConvoyColors.borderHairline,
    error = DarkConvoyColors.statusHazardFg,
    onError = DarkConvoyColors.onAccent,
    errorContainer = DarkConvoyColors.statusHazardBg,
    onErrorContainer = DarkConvoyColors.statusHazardFg,
    surfaceTint = DarkConvoyColors.canvasBg,
)

/**
 * Convenience accessors for the active paired [ConvoyColors] palette and resolved theme mode.
 */
object ConvoyTheme {
    val colors: ConvoyColors
        @Composable
        @ReadOnlyComposable
        get() = LocalConvoyColors.current

    val isDark: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalIsDarkTheme.current
}

/**
 * Paired Light (Daylight Maps) / Dark (OLED Night) theme.
 * Dynamic wallpaper color is intentionally disabled so Android Material You palettes
 * never wash out daylight or night contrast.
 */
@Composable
fun ConvoyTheme(
    themeMode: MapThemeMode = MapThemeMode.AUTO,
    content: @Composable () -> Unit,
) {
    val isDarkTheme = resolveIsDarkTheme(
        mode = themeMode,
        isSystemInDarkTheme = isSystemInDarkTheme(),
    )
    val convoyColors = if (isDarkTheme) DarkConvoyColors else LightConvoyColors
    val colorScheme = if (isDarkTheme) ConvoyDarkColorScheme else ConvoyLightColorScheme

    CompositionLocalProvider(
        LocalConvoyColors provides convoyColors,
        LocalIsDarkTheme provides isDarkTheme,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = convoyMaterialTypography(convoyColors),
            content = content,
        )
    }
}
