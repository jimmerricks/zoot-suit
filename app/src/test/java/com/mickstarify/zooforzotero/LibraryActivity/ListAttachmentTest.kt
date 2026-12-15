package com.mickstarify.zooforzotero.LibraryActivity

import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemData
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListAttachmentTest {

    private fun item(key: String, data: Map<String, String>) = Item().apply {
        itemInfo = ItemInfo(key, version = 1, deleted = false)
        itemData = data.map { (name, value) -> ItemData(key, name, value, "String") }
        creators = emptyList()
        tags = emptyList()
        collections = emptyList()
    }

    private fun attachment(key: String, contentType: String, filename: String, linkMode: String = "imported_file") =
        item(key, mapOf("itemType" to "attachment", "contentType" to contentType, "filename" to filename, "linkMode" to linkMode))

    private val pdf = attachment("P", "application/pdf", "a.pdf")
    private val html = attachment("H", "text/html", "a.html", linkMode = "imported_url")
    private val epub = attachment("E", "application/epub+zip", "a.epub")

    private fun parent(vararg children: Item) = item("B", mapOf("itemType" to "book")).apply {
        children.forEach { attachments.add(it) }
    }

    @Test
    fun `the first kind in the order that the item has wins`() {
        val all = parent(epub, html, pdf)
        assertEquals("P", ListAttachment.pick(all, ListAttachment.DEFAULT_ORDER)?.second?.itemKey)
        assertEquals("H", ListAttachment.pick(parent(epub, html), ListAttachment.DEFAULT_ORDER)?.second?.itemKey)
        assertEquals("E", ListAttachment.pick(all, ListAttachment.orderFrom("epub,pdf,html"))?.second?.itemKey)
        assertEquals(ListAttachment.HTML, ListAttachment.pick(all, ListAttachment.orderFrom("html,epub,pdf"))?.first)
    }

    @Test
    fun `the preferred kind goes first, the others in the default order`() {
        assertEquals(listOf(ListAttachment.HTML, ListAttachment.PDF, ListAttachment.EPUB), ListAttachment.orderFrom("html"))
        assertEquals("H", ListAttachment.pick(parent(epub, html, pdf), ListAttachment.orderFrom("html"))?.second?.itemKey)
        assertEquals("P", ListAttachment.pick(parent(epub, pdf), ListAttachment.orderFrom("html"))?.second?.itemKey)
    }

    @Test
    fun `a web link is no HTML snapshot`() {
        val link = attachment("L", "text/html", "page.html", linkMode = "linked_url")
        assertNull(ListAttachment.pick(parent(link), ListAttachment.DEFAULT_ORDER))
    }

    @Test
    fun `an unreadable stored order falls back to the default, missing kinds last`() {
        assertEquals(ListAttachment.DEFAULT_ORDER, ListAttachment.orderFrom(null))
        assertEquals(ListAttachment.DEFAULT_ORDER, ListAttachment.orderFrom("nonsense"))
        assertEquals(listOf(ListAttachment.EPUB, ListAttachment.PDF, ListAttachment.HTML), ListAttachment.orderFrom("epub"))
    }
}
