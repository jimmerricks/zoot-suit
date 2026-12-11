package com.mickstarify.zooforzotero.LibraryActivity

import com.mickstarify.zooforzotero.R
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemIconsTest {
    @Test
    fun `item types by Zotero's name, a document for any other`() {
        assertEquals(R.drawable.journal_article_24dp, ItemIcons.forType("journalArticle"))
        assertEquals(R.drawable.web_page_24dp, ItemIcons.forType("webpage"))
        assertEquals(R.drawable.document_24dp, ItemIcons.forType("somethingNew"))
        assertEquals(R.drawable.document_24dp, ItemIcons.forType(null))
    }

    @Test
    fun `attachments by link mode, then type`() {
        assertEquals(R.drawable.attachment_web_link_24dp, ItemIcons.forAttachment("linked_url", "text/html", ""))
        assertEquals(R.drawable.attachment_pdf_link_24dp, ItemIcons.forAttachment("linked_file", "application/pdf", "pdf"))
        assertEquals(R.drawable.attachment_epub_24dp, ItemIcons.forAttachment("imported_file", "", "EPUB"))
        assertEquals(R.drawable.attachment_snapshot_24dp, ItemIcons.forAttachment("imported_url", "text/html", "html"))
    }
}
