package com.mickstarify.zooforzotero

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.preference.PreferenceManager

/**
 * The "theme" setting: auto follows the system's dark mode (Android 10 and later; earlier
 * versions have none, so auto is light there), light and dark override it. Applied at
 * process start and again when the setting changes, which recreates the open screens.
 */
object AppTheme {
    const val KEY = "theme"

    private fun value(context: Context) = PreferenceManager.getDefaultSharedPreferences(context).getString(KEY, "auto")

    /**
     * Whether the app is dark, for screens AppCompat doesn't theme (the built-in reader's):
     * as the setting, else as the system's [config].
     */
    fun isNight(context: Context, config: Configuration) = when (value(context)) {
        "light" -> false
        "dark" -> true
        else -> (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    fun apply(context: Context) {
        AppCompatDelegate.setDefaultNightMode(
            when (value(context)) {
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }
}
