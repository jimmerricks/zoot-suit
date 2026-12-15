package com.mickstarify.zooforzotero.LibraryActivity.ItemView

/**
 * The item screen's sections as the user arranged them (Settings → Appearance → Item
 * screen): the order, and which are shown. Stored as one string, the sections' names in
 * order, a hidden one with "-" before it: "INFO,ABSTRACT,-ATTACHMENTS,…". A section the
 * string doesn't name (one added in a later version) is shown, after the others.
 */
object ItemSections {
    const val KEY = "item_sections"

    data class Choice(val section: ItemSection, val shown: Boolean)

    // sections renamed since: RECORD (added, modified and key) became KEYS
    private val OLD_NAMES = mapOf("RECORD" to ItemSection.KEYS.name)

    fun parse(value: String?): List<Choice> {
        val named = value.orEmpty().split(",").mapNotNull { token ->
            val name = token.trim().removePrefix("-").let { OLD_NAMES[it] ?: it }
            ItemSection.values().firstOrNull { it.name == name }?.let { Choice(it, !token.trim().startsWith("-")) }
        }.distinctBy { it.section }
        val rest = ItemSection.DEFAULT.filter { s -> named.none { it.section == s } }.map { Choice(it, true) }
        return named + rest
    }

    fun format(choices: List<Choice>): String =
        choices.joinToString(",") { (if (it.shown) "" else "-") + it.section.name }

    /** The sections to show, in order. */
    fun shown(value: String?): List<ItemSection> = parse(value).filter { it.shown }.map { it.section }

    /** Settings' summary: the sections shown, in order. */
    fun summary(value: String?): String =
        shown(value).joinToString(", ") { it.label }.ifEmpty { "Only the title" }
}
