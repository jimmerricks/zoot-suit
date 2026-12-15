package com.mickstarify.zooforzotero.LibraryActivity

import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemSection
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemSection.*
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemSections
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemSectionsTest {
    @Test
    fun `nothing set is every section in the default order`() {
        assertEquals(ItemSection.DEFAULT, ItemSections.shown(null))
        assertEquals(ItemSection.DEFAULT, ItemSections.shown(""))
    }

    @Test
    fun `order kept, hidden ones left out`() {
        assertEquals(listOf(TAGS, INFO, NOTES, KEYS), ItemSections.shown("TAGS,INFO,-ABSTRACT,-ATTACHMENTS,NOTES,KEYS"))
    }

    @Test
    fun `format reads back the same`() {
        val value = "TAGS,-INFO,ABSTRACT,ATTACHMENTS,-NOTES,KEYS"
        assertEquals(value, ItemSections.format(ItemSections.parse(value)))
    }

    @Test
    fun `a section the setting omits is shown after the others, unknown names and repeats dropped`() {
        assertEquals(
            listOf(KEYS, INFO, ABSTRACT, ATTACHMENTS, NOTES, TAGS),
            ItemSections.shown("KEYS,GONE,KEYS,INFO"),
        )
        assertEquals(listOf(INFO, ABSTRACT, ATTACHMENTS, NOTES, TAGS), ItemSections.shown("-KEYS"))
    }

    @Test
    fun `a setting saved before the keys section reads RECORD as it`() {
        assertEquals(listOf(TAGS, KEYS, INFO), ItemSections.shown("TAGS,RECORD,INFO,-ABSTRACT,-ATTACHMENTS,-NOTES"))
        assertEquals(listOf(INFO, ABSTRACT, ATTACHMENTS, NOTES, TAGS), ItemSections.shown("-RECORD"))
    }

    @Test
    fun `summary names the sections shown`() {
        assertEquals("Tags, Information", ItemSections.summary("TAGS,INFO,-ABSTRACT,-ATTACHMENTS,-NOTES,-KEYS"))
        assertEquals("Only the title", ItemSections.summary("-TAGS,-INFO,-ABSTRACT,-ATTACHMENTS,-NOTES,-KEYS"))
    }
}
