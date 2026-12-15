package com.mickstarify.zooforzotero.LibraryActivity.ItemView

import com.mickstarify.zooforzotero.LibraryActivity.ItemSubtitle
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Creator
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item

/**
 * The item screen's title: the item as an author-date citation names it, "Chun & Son, 2025",
 * "Velkova et al., 2026". Without creators, its type ("Book"), as the title was before.
 */
object ItemCitation {
    /**
     * Creator types that name an item only when it has no other kind: an edited book
     * is cited by its editors, a book with authors and editors by its authors. Zotero's
     * own rule picks each item type's primary creator type, then editors, then contributors.
     */
    private val SECONDARY = listOf("editor", "contributor", "seriesEditor", "translator", "bookAuthor", "reviewedAuthor")

    fun of(item: Item): String {
        val names = names(item.getSortedCreators())
        if (names.isEmpty()) return ItemFieldLabel.of(item.itemType)
        val who = when (names.size) {
            1 -> names[0]
            2 -> "${names[0]} & ${names[1]}"
            else -> "${names[0]} et al."
        }
        return listOfNotNull(who, ItemSubtitle.year(item.data["date"])).joinToString(", ")
    }

    /** The last names (or one-field names) of the creators the item is cited by, in order. */
    private fun names(creators: List<Creator>): List<String> {
        val named = creators.filter { it.lastName.isNotBlank() }
        val type = named.firstOrNull { it.creatorType !in SECONDARY }?.creatorType
            ?: SECONDARY.firstOrNull { kind -> named.any { it.creatorType == kind } }
            ?: return emptyList()
        return named.filter { it.creatorType == type }.map { it.lastName.trim() }
    }
}
