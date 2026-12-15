package com.mickstarify.zooforzotero.LibraryActivity

import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemCitation
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Creator
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemData
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemCitationTest {
    private fun item(date: String?, vararg creators: Pair<String, String>, type: String = "journalArticle") = Item().apply {
        itemInfo = ItemInfo("ITEM0001", version = 1, deleted = false)
        itemData = listOfNotNull("itemType" to type, date?.let { "date" to it })
            .map { (name, value) -> ItemData("ITEM0001", name, value, "String") }
        // listed out of order: the citation follows Zotero's order
        this.creators = creators.mapIndexed { i, (last, kind) -> Creator("ITEM0001", "First", last, kind, i) }.reversed()
        tags = emptyList()
        collections = emptyList()
    }

    @Test
    fun `one, two, then et al, with the year`() {
        assertEquals("Chun, 2025", ItemCitation.of(item("2025-03-01", "Chun" to "author")))
        assertEquals("Chun & Son, 2025", ItemCitation.of(item("March 2025", "Chun" to "author", "Son" to "author")))
        assertEquals(
            "Velkova et al., 2026",
            ItemCitation.of(item("2026", "Velkova" to "author", "Jansen" to "author", "Lund" to "author")),
        )
    }

    @Test
    fun `no year, no year part`() {
        assertEquals("Chun & Son", ItemCitation.of(item(null, "Chun" to "author", "Son" to "author")))
    }

    @Test
    fun `cited by its authors, not its editors or translators`() {
        assertEquals(
            "Chun, 2025",
            ItemCitation.of(item("2025", "Lee" to "editor", "Chun" to "author", "Park" to "translator")),
        )
    }

    @Test
    fun `an edited book by its editors, and any primary type counts`() {
        assertEquals("Lee & Kim, 2020", ItemCitation.of(item("2020", "Lee" to "editor", "Kim" to "editor", type = "book")))
        assertEquals("Varda, 1962", ItemCitation.of(item("1962", "Varda" to "director", "Rabier" to "contributor", type = "film")))
    }

    @Test
    fun `no creators, the item type`() {
        assertEquals("Book", ItemCitation.of(item("2016", type = "book")))
    }
}
