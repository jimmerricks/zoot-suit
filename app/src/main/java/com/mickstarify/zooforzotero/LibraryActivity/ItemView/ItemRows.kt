package com.mickstarify.zooforzotero.LibraryActivity.ItemView

import android.text.Html
import com.mickstarify.zooforzotero.LibraryActivity.TagColors
import com.mickstarify.zooforzotero.ZoteroAPI.Model.Note
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item

/**
 * The parts of the item screen below its title, in the order the user chose (Settings →
 * Item screen, ItemSections); each can be left out. The title stays first.
 */
enum class ItemSection(val label: String) {
    /** the creators and the fields not in another section, as Zotero's Info pane */
    INFO("Information"),
    ABSTRACT("Abstract"),
    ATTACHMENTS("Attachments"),
    NOTES("Notes"),
    TAGS("Tags"),

    /** when it was added and last modified, and its key */
    RECORD("Added, modified and key");

    companion object {
        /** Information before attachments: the list's attachment icon is the quick way to a file. */
        val DEFAULT = listOf(INFO, ABSTRACT, ATTACHMENTS, NOTES, TAGS, RECORD)
    }
}

/** One row of the item screen (ItemAdapter draws them). [id] is stable across redraws. */
sealed class ItemRow(val id: String) {
    /** The item's title; [pending]: it has edits on this device waiting to sync. */
    data class Header(val title: String, val pending: Boolean) : ItemRow("header")

    data class Section(val section: ItemSection) : ItemRow("section:${section.name}")

    /** A field or a creator: [label] ("Author", "Publication") and its [value] as shown. */
    data class Field(val key: String, val label: String, val value: String) : ItemRow("field:$key")

    /** The abstract, folded to a few lines until tapped. */
    data class Abstract(val text: String) : ItemRow("abstract")

    /** An attachment: [label] its file name, or what it links to. */
    data class Attachment(val key: String, val label: String, val linkMode: String?) : ItemRow("attachment:$key")

    /** A note: [text] its first line or so, as plain text. */
    data class Note(val key: String, val text: String) : ItemRow("note:$key")

    /** All the item's tags, as chips: coloured and emoji tags first, as in Zotero. */
    data class Tags(val tags: List<TagColors.Swatch>) : ItemRow("tags")
}

object ItemRows {
    private const val TITLE = "title"
    private const val ABSTRACT = "abstractNote"
    private val RECORD_FIELDS = listOf("dateAdded", "dateModified", "key")

    private const val ITEM_TYPE = "itemType"

    /**
     * The rows for [item]: its title, then [sections] in their order, each with a header
     * and only if it has something to show. [notesText] turns a note's HTML into text
     * (Android's Html; a plain stand-in in tests).
     */
    fun of(
        item: Item,
        sections: List<ItemSection>,
        pending: Boolean,
        colors: TagColors,
        notesText: (String) -> String = { Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString() },
    ): List<ItemRow> {
        val rows = mutableListOf<ItemRow>(ItemRow.Header(item.getTitle(), pending))
        for (section in sections) {
            val body = when (section) {
                ItemSection.INFO -> info(item)
                ItemSection.ABSTRACT -> item.data[ABSTRACT]?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { listOf(ItemRow.Abstract(it)) } ?: emptyList()
                ItemSection.ATTACHMENTS -> item.attachments.map { attachment(it) }
                ItemSection.NOTES -> item.notes.map { note(it, notesText) }
                ItemSection.TAGS -> item.tags.map { it.tag }.takeIf { it.isNotEmpty() }
                    ?.let { listOf(ItemRow.Tags(tags(it, colors))) } ?: emptyList()
                ItemSection.RECORD -> RECORD_FIELDS.mapNotNull { key -> field(key, item.data[key]) }
            }
            if (body.isNotEmpty()) {
                rows.add(ItemRow.Section(section))
                rows.addAll(body)
            }
        }
        return rows
    }

    /**
     * The item's type, then its creators (as Zotero lists them: "Author", "Last, First"),
     * then every other field set in its type's order (ZoteroFieldOrder): Zotero's Info
     * pane's order. A field the schema doesn't give for the type (a newer schema's, or
     * one left over from another type) comes after those, by name, so none goes unseen.
     */
    private fun info(item: Item): List<ItemRow> {
        val type = ItemRow.Field(ITEM_TYPE, ItemFieldLabel.of(ITEM_TYPE), ItemFieldLabel.of(item.itemType))
        val creators = item.getSortedCreators().mapIndexedNotNull { i, creator ->
            val name = ItemFieldLabel.creatorName(creator.firstName, creator.lastName)
            if (name.isEmpty()) null
            else ItemRow.Field("creator:$i", ItemFieldLabel.of(creator.creatorType), name)
        }
        val elsewhere = setOf(ITEM_TYPE, TITLE, ABSTRACT) + RECORD_FIELDS
        val fields = fieldOrder(item.itemType, item.data.keys)
            .mapNotNull { key -> if (key in elsewhere) null else field(key, item.data[key]) }
        return listOf(type) + creators + fields
    }

    /** [keys] in [itemType]'s order as Zotero's schema gives it, then the rest by name. */
    internal fun fieldOrder(itemType: String, keys: Collection<String>): List<String> {
        val schema = ZoteroFieldOrder.BY_TYPE[itemType].orEmpty()
        return schema.filter { it in keys } + keys.filter { it !in schema }.sorted()
    }

    private fun field(key: String, value: String?): ItemRow.Field? =
        if (value.isNullOrBlank()) null else ItemRow.Field(key, ItemFieldLabel.of(key), ItemFieldLabel.value(key, value))

    private fun attachment(attachment: Item): ItemRow.Attachment {
        val linkMode = attachment.data["linkMode"]
        val title = attachment.data["title"]
        val label = when (linkMode) {
            // a linked file's title stands for its file name
            "linked_file" -> "Linked file: $title"
            "linked_url" -> "Link: $title"
            else -> attachment.data["filename"] ?: title ?: "Untitled attachment"
        }
        return ItemRow.Attachment(attachment.itemKey, label, linkMode)
    }

    private fun note(note: Note, text: (String) -> String) =
        ItemRow.Note(note.key, text(note.note).trim().lineSequence().firstOrNull { it.isNotBlank() } ?: "")

    /** Coloured and emoji tags in Zotero's order (TagColors.swatches), then the rest alphabetically. */
    fun tags(tags: List<String>, colors: TagColors): List<TagColors.Swatch> {
        val marked = colors.swatches(tags)
        val markedTags = marked.map { it.tag }.toSet()
        return marked + tags.distinct().filter { it !in markedTags }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
            .map { TagColors.Swatch(it, null, null) }
    }
}
