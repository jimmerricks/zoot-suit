package com.mickstarify.zooforzotero.readerhost

import android.content.Context
import android.content.SharedPreferences

/**
 * How a document looks: the colour scheme (the app's, light or dark), for each scheme
 * one of the reader's page themes (reader DEFAULT_THEMES; null = plain white), and an
 * EPUB's layout and zoom.
 *
 * Kept per document type: PDFs, EPUBs and snapshots each look as last set for their type.
 * With [carryOver] a change made in one document applies to every document of its type;
 * without, it stays with that document ([document], an id that lasts across opens), and a
 * document never changed looks as its type does. The last [KEEP_DOCUMENTS] documents keep
 * their own look; older ones go back to their type's.
 */
class Appearance(
    private val store: Store,
    val type: DocumentType,
    private val document: String,
    val carryOver: Boolean,
) {
    constructor(context: Context, type: DocumentType, document: String, carryOver: Boolean) :
        this(PreferencesStore(context.getSharedPreferences("appearance", Context.MODE_PRIVATE)), type, document, carryOver)

    /** Where the settings live: SharedPreferences, or a map in tests. */
    interface Store {
        fun get(key: String): String?
        fun put(key: String, value: String?)
    }

    private class PreferencesStore(private val prefs: SharedPreferences) : Store {
        override fun get(key: String) = prefs.getString(key, null)
        override fun put(key: String, value: String?) = prefs.edit().putString(key, value).apply()
    }

    var scheme: String
        get() = read(SCHEME) ?: AUTO
        set(value) = write(SCHEME, value)

    var lightTheme: String?
        get() = read(LIGHT_THEME)?.takeUnless { it == WHITE }
        // stored, not removed: a document's own white must hide its type's sepia
        set(value) = write(LIGHT_THEME, value ?: WHITE)

    var darkTheme: String
        get() = read(DARK_THEME) ?: "dark"
        set(value) = write(DARK_THEME, value)

    /** EPUB layout: pages (PAGES) or one long scroll with sideways swipes (SCROLL) */
    var epubLayout: String
        get() = read(EPUB_LAYOUT) ?: PAGES
        set(value) = write(EPUB_LAYOUT, value)

    /** EPUB zoom: the reader's view-state scale, its text size (1 = the book's own) */
    var epubScale: Double
        get() = read(EPUB_SCALE)?.toDoubleOrNull() ?: 1.0
        set(value) = write(EPUB_SCALE, value.toString())

    /** Whether pages are dark; [followed]: whether what AUTO follows is (the app's theme, say). */
    fun isNight(followed: Boolean) = when (scheme) {
        LIGHT -> false
        DARK -> true
        else -> followed
    }

    private fun typeKey(field: String) = "${type.readerType}.$field"
    private fun documentKey(id: String, field: String) = "document.$id.$field"

    private fun read(field: String): String? =
        (if (carryOver) null else store.get(documentKey(document, field))) ?: store.get(typeKey(field))

    private fun write(field: String, value: String) {
        if (carryOver) {
            store.put(typeKey(field), value)
            return
        }
        store.put(documentKey(document, field), value)
        remember()
    }

    /** Puts [document] last among those with a look of their own, forgetting the oldest. */
    private fun remember() {
        val ids = store.get(DOCUMENTS).orEmpty().split('\n').filter { it.isNotEmpty() && it != document } + document
        for (id in ids.dropLast(KEEP_DOCUMENTS)) FIELDS.forEach { store.put(documentKey(id, it), null) }
        store.put(DOCUMENTS, ids.takeLast(KEEP_DOCUMENTS).joinToString("\n"))
    }

    companion object {
        const val AUTO = "auto"
        const val LIGHT = "light"
        const val DARK = "dark"
        const val PAGES = "paginated"
        const val SCROLL = "scrolled"
        val LAYOUTS = listOf(PAGES to R.string.readerhost_layout_pages, SCROLL to R.string.readerhost_layout_scroll)
        val SCHEMES = listOf(AUTO to R.string.readerhost_scheme_auto, LIGHT to R.string.readerhost_scheme_light, DARK to R.string.readerhost_scheme_dark)
        val LIGHT_THEMES = listOf(null to R.string.readerhost_theme_white, "snow" to R.string.readerhost_theme_snow, "sepia" to R.string.readerhost_theme_sepia)
        val DARK_THEMES = listOf("dark" to R.string.readerhost_theme_dark, "black" to R.string.readerhost_theme_black)

        const val KEEP_DOCUMENTS = 300

        private const val SCHEME = "scheme"
        private const val LIGHT_THEME = "lightTheme"
        private const val DARK_THEME = "darkTheme"
        private const val EPUB_LAYOUT = "epubLayout"
        private const val EPUB_SCALE = "epubScale"
        private val FIELDS = listOf(SCHEME, LIGHT_THEME, DARK_THEME, EPUB_LAYOUT, EPUB_SCALE)
        /** The light page theme "none": plain white */
        private const val WHITE = "white"
        /** Ids of the documents with a look of their own, oldest first, one per line */
        private const val DOCUMENTS = "documents"
    }
}
