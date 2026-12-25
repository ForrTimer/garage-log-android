package com.garagelog.app.data.prefs

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val label: String) { System("Match phone"), Light("Light"), Dark("Dark") }

/** Vibration starts on (light, and quiet when the phone's own setting is off); sounds start off. */
data class AppPrefs(
    val theme: ThemeMode = ThemeMode.System,
    val vibration: Boolean = true,
    val sounds: Boolean = false,
)

/** How the app looks and feels on this phone. Not a record, so it neither syncs nor goes in a backup file. */
class AppPrefsStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppPrefs> = _state.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        update { putString(KEY_THEME, mode.name) }
        applyToSystem(mode)
    }

    fun setVibration(on: Boolean) = update { putBoolean(KEY_VIBRATION, on) }
    fun setSounds(on: Boolean) = update { putBoolean(KEY_SOUNDS, on) }

    /** Android 12+ remembers this for the app, so the launch screen matches the chosen theme too. */
    private fun applyToSystem(mode: ThemeMode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        appContext.getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (mode) {
                ThemeMode.System -> UiModeManager.MODE_NIGHT_AUTO // no override: follow the phone
                ThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }

    private fun update(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit(action = block)
        _state.value = read()
    }

    private fun read(): AppPrefs {
        val defaults = AppPrefs()
        val theme = prefs.getString(KEY_THEME, null)
        return AppPrefs(
            theme = ThemeMode.entries.find { it.name == theme } ?: defaults.theme,
            vibration = prefs.getBoolean(KEY_VIBRATION, defaults.vibration),
            sounds = prefs.getBoolean(KEY_SOUNDS, defaults.sounds),
        )
    }

    private companion object {
        const val PREFS_NAME = "garage_log_app_prefs"
        const val KEY_THEME = "theme"
        const val KEY_VIBRATION = "vibration"
        const val KEY_SOUNDS = "sounds"
    }
}
