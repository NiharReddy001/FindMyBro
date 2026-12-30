package com.nihar.convoy.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * User-selected appearance mode persisted locally across app restarts.
 * Matches Section 2 of `docs/DESIGN.md`.
 */
enum class MapThemeMode {
    AUTO,
    LIGHT,
    DARK,
    ;

    companion object {
        fun fromStorageValue(raw: String?): MapThemeMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

/**
 * Resolves the effective dark-theme flag from [mode] and the OS dark-mode setting.
 */
fun resolveIsDarkTheme(mode: MapThemeMode, isSystemInDarkTheme: Boolean): Boolean = when (mode) {
    MapThemeMode.LIGHT -> false
    MapThemeMode.DARK -> true
    MapThemeMode.AUTO -> isSystemInDarkTheme
}

/**
 * Lightweight SharedPreferences-backed store for [MapThemeMode].
 * Zero extra Gradle dependencies; updates [themeMode] instantaneously on write.
 */
class ThemePreferenceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(
        MapThemeMode.fromStorageValue(prefs.getString(KEY_MAP_THEME_MODE, MapThemeMode.AUTO.name)),
    )
    val themeMode: StateFlow<MapThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: MapThemeMode) {
        if (_themeMode.value != mode) {
            _themeMode.value = mode
        }
        prefs.edit().putString(KEY_MAP_THEME_MODE, mode.name).apply()
    }

    companion object {
        private const val PREFS_NAME = "convoy_prefs"
        private const val KEY_MAP_THEME_MODE = "map_theme_mode"
    }
}
