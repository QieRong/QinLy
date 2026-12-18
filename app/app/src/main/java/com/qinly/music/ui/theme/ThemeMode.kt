package com.qinly.music.ui.theme

import android.content.SharedPreferences

internal enum class ThemeMode {
    System, Light, Dark;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        System -> systemDark
        Light -> false
        Dark -> true
    }

    companion object {
        private const val Key = "theme_mode"
        private const val LegacyKey = "theme_dark"

        fun read(prefs: SharedPreferences): ThemeMode =
            entries.firstOrNull { it.name == prefs.getString(Key, null) }
                ?: if (!prefs.contains(LegacyKey)) System
                else if (prefs.getBoolean(LegacyKey, false)) Dark else Light

        fun save(prefs: SharedPreferences, mode: ThemeMode) {
            prefs.edit().putString(Key, mode.name).remove(LegacyKey).apply()
        }
    }
}
