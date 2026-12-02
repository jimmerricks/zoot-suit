package com.mickstarify.zooforzotero.riot

import android.content.Context
import android.content.res.Configuration

/**
 * How documents look: the colour scheme (the device's, light or dark) and, for each
 * scheme, one of the reader's page themes (reader DEFAULT_THEMES; null = plain white).
 */
class Appearance(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    var scheme: String
        get() = prefs.getString("scheme", AUTO) ?: AUTO
        set(value) = prefs.edit().putString("scheme", value).apply()

    var lightTheme: String?
        get() = prefs.getString("lightTheme", null)
        set(value) = prefs.edit().putString("lightTheme", value).apply()

    var darkTheme: String
        get() = prefs.getString("darkTheme", "dark") ?: "dark"
        set(value) = prefs.edit().putString("darkTheme", value).apply()

    /** EPUB layout: pages (PAGES) or one long scroll with sideways swipes (SCROLL) */
    var epubLayout: String
        get() = prefs.getString("epubLayout", PAGES) ?: PAGES
        set(value) = prefs.edit().putString("epubLayout", value).apply()

    fun isNight(config: Configuration) = when (scheme) {
        LIGHT -> false
        DARK -> true
        else -> (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    companion object {
        const val AUTO = "auto"
        const val LIGHT = "light"
        const val DARK = "dark"
        const val PAGES = "paginated"
        const val SCROLL = "scrolled"
        val LAYOUTS = listOf(PAGES to R.string.riot_layout_pages, SCROLL to R.string.riot_layout_scroll)
        val SCHEMES = listOf(AUTO to R.string.riot_scheme_auto, LIGHT to R.string.riot_scheme_light, DARK to R.string.riot_scheme_dark)
        val LIGHT_THEMES = listOf(null to R.string.riot_theme_white, "snow" to R.string.riot_theme_snow, "sepia" to R.string.riot_theme_sepia)
        val DARK_THEMES = listOf("dark" to R.string.riot_theme_dark, "black" to R.string.riot_theme_black)
    }
}
