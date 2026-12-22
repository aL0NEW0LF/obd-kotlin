package io.github.al0new0lf.carscanner.ui

import android.content.Context
import androidx.core.content.edit

enum class ThemeMode { System, Light, Dark }

/**
 * The choices on the Settings screen. The app's language isn't here: Android keeps it (per-app
 * language), so it is the same in the app and in the system settings.
 */
data class AppSettings(
    val theme: ThemeMode = ThemeMode.System,
    /** Colours from the wallpaper (Material You) rather than the app's own. */
    val dynamicColor: Boolean = true,
    val units: Units = Units(),
    /** Keep the display on while the Live tab is open or a trip is recording (phone in a car mount). */
    val keepScreenOn: Boolean = true,
)

/** [AppSettings], kept across launches. A value an older or newer version wrote that isn't known falls back to the default. */
class SettingsPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var settings: AppSettings
        get() {
            val default = AppSettings()
            return AppSettings(
                theme = enumOrDefault(KEY_THEME, default.theme),
                dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, default.dynamicColor),
                units = Units(
                    distance = enumOrDefault(KEY_DISTANCE, default.units.distance),
                    temperature = enumOrDefault(KEY_TEMPERATURE, default.units.temperature),
                    pressure = enumOrDefault(KEY_PRESSURE, default.units.pressure),
                ),
                keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, default.keepScreenOn),
            )
        }
        set(value) = prefs.edit {
            putString(KEY_THEME, value.theme.name)
            putBoolean(KEY_DYNAMIC_COLOR, value.dynamicColor)
            putString(KEY_DISTANCE, value.units.distance.name)
            putString(KEY_TEMPERATURE, value.units.temperature.name)
            putString(KEY_PRESSURE, value.units.pressure.name)
            putBoolean(KEY_KEEP_SCREEN_ON, value.keepScreenOn)
        }

    private inline fun <reified E : Enum<E>> enumOrDefault(key: String, default: E): E {
        val name = prefs.getString(key, null) ?: return default
        return enumValues<E>().firstOrNull { it.name == name } ?: default
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_DISTANCE = "distance_unit"
        const val KEY_TEMPERATURE = "temperature_unit"
        const val KEY_PRESSURE = "pressure_unit"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
    }
}
