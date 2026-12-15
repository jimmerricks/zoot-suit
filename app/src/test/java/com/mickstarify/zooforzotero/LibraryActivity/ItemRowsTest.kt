package com.mickstarify.zooforzotero.LibraryActivity

import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemRow
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemRows
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemSection
import com.mickstarify.zooforzotero.ZoteroAPI.Model.Note
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Creator
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemData
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemInfo
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemTag
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.LinkedList

class ItemRowsTest {
    private fun item(key: String, vararg fields: Pair<String, String>, tags: List<String> = emptyList()) = Item().apply {
        itemInfo = ItemInfo(key, version = 1, deleted = false)
        itemData = fields.map { (name, value) -> ItemData(key, name, value, "String") }
        creators = listOf(Creator(key, "Donna", "Haraway", "author", 0))
        this.tags = tags.map { ItemTag(key, it) }
        collections = emptyList()
    }

    private val book = item(
        "BOOK0001",
        "itemType" to "book", "title" to "Staying with the Trouble", "date" to "2016",
        "abstractNote" to "  Chthulucene.  ", "dateAdded" to "x", "key" to "BOOK0001",
    ).apply {
        attachments = LinkedList(listOf(item("PDF00001", "itemType" to "attachment", "filename" to "trouble.pdf", "linkMode" to "imported_file")))
        notes = LinkedList(listOf(Note().apply { key = "NOTE0001"; note = "<p>First</p>"; parent = "BOOK0001"; tags = emptyList() }))
        tags = listOf(ItemTag("BOOK0001", "theory"), ItemTag("BOOK0001", "⭐ key"), ItemTag("BOOK0001", "to read"))
    }

    private val colors = TagColors.parse("""[{"name":"to read","color":"#FF6666"}]""")

    // a stand-in for Android's Html, which unit tests don't have
    private fun rows(item: Item, sections: List<ItemSection> = ItemSection.DEFAULT, pending: Boolean = false) =
        ItemRows.of(item, sections, pending, colors) { it.replace(Regex("<[^>]+>"), "") }

    @Test
    fun `title first, then each section with something to show, in order`() {
        assertEquals(
            listOf(
                "header", "section:INFO", "field:itemType", "field:creator:0", "field:date", "field:dateAdded",
                "section:ABSTRACT", "abstract",
                "section:ATTACHMENTS", "attachment:PDF00001",
                "section:KEYS", "field:key",
                "section:NOTES", "note:NOTE0001",
                "section:TAGS", "tags",
            ),
            rows(book).map { it.id },
        )
    }

    @Test
    fun `sections follow the order given, and those left out are not shown`() {
        val ids = rows(book, listOf(ItemSection.TAGS, ItemSection.INFO)).map { it.id }
        assertEquals(
            listOf("header", "section:TAGS", "tags", "section:INFO", "field:itemType", "field:creator:0", "field:date", "field:dateAdded"),
            ids,
        )
    }

    @Test
    fun `empty sections have no header`() {
        val bare = item("BARE0001", "itemType" to "document", "title" to "Bare")
        assertEquals(listOf("header", "section:INFO", "field:itemType", "field:creator:0"), rows(bare).map { it.id })
    }

    @Test
    fun `Information starts with the type and ends with the dates, without the title, abstract and keys`() {
        val info = rows(book, listOf(ItemSection.INFO)).filterIsInstance<ItemRow.Field>()
        assertEquals(
            listOf("Item Type" to "Book", "Author" to "Haraway, Donna", "Date" to "2016", "Date Added" to "x"),
            info.map { it.label to it.value },
        )
    }

    @Test
    fun `Information follows Zotero's field order for the type, unknown fields last by name`() {
        val scrambled = item(
            "BOOK0002",
            "zNewField" to "z", "ISBN" to "978", "itemType" to "book", "publisher" to "Duke",
            "aNewField" to "a", "title" to "T", "place" to "Durham", "edition" to "2",
        )
        val keys = rows(scrambled, listOf(ItemSection.INFO)).filterIsInstance<ItemRow.Field>().map { it.key }
        assertEquals(
            listOf("itemType", "creator:0", "edition", "publisher", "place", "ISBN", "aNewField", "zNewField"),
            keys,
        )
    }

    @Test
    fun `an item type the schema doesn't know lists its fields by name`() {
        assertEquals(listOf("a", "b", "c"), ItemRows.fieldOrder("noSuchType", listOf("c", "a", "b")))
    }

    @Test
    fun `the keys section holds the citation key and the Zotero key, not Information`() {
        val cited = item("CITE0001", "itemType" to "book", "citationKey" to "haraway2016", "key" to "CITE0001")
        assertEquals(
            listOf("Citation Key" to "haraway2016", "Zotero Key" to "CITE0001"),
            rows(cited, listOf(ItemSection.KEYS)).filterIsInstance<ItemRow.Field>().map { it.label to it.value },
        )
        assertEquals(
            listOf("itemType", "creator:0"),
            rows(cited, listOf(ItemSection.INFO)).filterIsInstance<ItemRow.Field>().map { it.key },
        )
    }

    @Test
    fun `citation key from Better BibTeX's line in Extra when the field is empty`() {
        assertEquals("haraway2016", ItemRows.citationKey(mapOf("extra" to "Original date: 2015\nCitation Key: haraway2016\n")))
        assertEquals("field2016", ItemRows.citationKey(mapOf("citationKey" to "field2016", "extra" to "Citation Key: extra2016")))
        assertEquals(null, ItemRows.citationKey(mapOf("extra" to "tex.citation key is elsewhere")))
    }

    @Test
    fun `header holds the title and whether edits wait`() {
        assertEquals(ItemRow.Header("Staying with the Trouble", true), rows(book, pending = true).first())
    }

    @Test
    fun `abstract trimmed, note as its first line of text`() {
        val all = rows(book)
        assertEquals(ItemRow.Abstract("Chthulucene."), all.first { it is ItemRow.Abstract })
        assertEquals(ItemRow.Note("NOTE0001", "First"), all.first { it is ItemRow.Note })
    }

    @Test
    fun `coloured and emoji tags first, then the rest alphabetically`() {
        val tags = rows(book).filterIsInstance<ItemRow.Tags>().single().tags
        assertEquals(listOf("to read", "⭐ key", "theory"), tags.map { it.tag })
        assertEquals("#FF6666", tags[0].color)
        assertEquals(null, tags[2].color)
    }

    @Test
    fun `links and linked files are named as such`() {
        val withLinks = item("LINKS001", "itemType" to "book", "title" to "T").apply {
            attachments = LinkedList(listOf(
                item("URL00001", "itemType" to "attachment", "linkMode" to "linked_url", "title" to "Publisher"),
                item("FILE0001", "itemType" to "attachment", "linkMode" to "linked_file", "title" to "a.pdf"),
            ))
        }
        val labels = rows(withLinks).filterIsInstance<ItemRow.Attachment>().map { it.label }
        assertEquals(listOf("Link: Publisher", "Linked file: a.pdf"), labels)
    }
}
