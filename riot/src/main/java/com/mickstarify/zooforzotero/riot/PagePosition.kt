package com.mickstarify.zooforzotero.riot

import org.json.JSONObject

/**
 * Where the reader is, from its view stats, in the terms the document really has.
 *
 * A PDF has pages. An EPUB has no pages of its own: the reader numbers it by the print
 * edition's page markers when the book carries them (`usePhysicalPageNumbers`), else by
 * "locations", one every 1,800 characters, which are neither print pages nor screens (a
 * phone screen holds less than half of one). Screens change with the layout (pages or
 * scroll), the font and the window, so an EPUB says how far into the book it is, as a
 * percentage, plus the print page when there is one. (Riot's docs/plan.md → "EPUB page count")
 */
data class PagePosition(
    val kind: Kind,
    /** The page label or location number, as the reader gives it */
    val label: String?,
    /** Pages or locations in the document; for print pages, the markers found */
    val count: Int,
    /** EPUB: how far into the book, 0-100, from the page or location's index among all */
    val percent: Int? = null,
) {
    enum class Kind { PAGE, PRINT_PAGE, LOCATION }

    companion object {
        fun from(stats: JSONObject, type: DocumentType): PagePosition {
            val label = stats.optString("pageLabel").ifEmpty { null }
                ?: stats.optInt("pageIndex", -1).takeIf { it >= 0 }?.let { (it + 1).toString() }
            val kind = when {
                type != DocumentType.EPUB -> Kind.PAGE
                stats.optBoolean("usePhysicalPageNumbers") -> Kind.PRINT_PAGE
                else -> Kind.LOCATION
            }
            val count = stats.optInt("pagesCount", 0)
            val index = stats.optInt("pageIndex", -1)
            val percent = if (kind != Kind.PAGE && count > 0 && index in 0 until count) index * 100 / count else null
            return PagePosition(kind, label, count, percent)
        }
    }
}
