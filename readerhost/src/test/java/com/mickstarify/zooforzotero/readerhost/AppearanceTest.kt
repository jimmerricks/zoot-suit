package com.mickstarify.zooforzotero.readerhost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppearanceTest {
    private val map = HashMap<String, String>()
    private val store = object : Appearance.Store {
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private fun look(type: DocumentType, document: String, carryOver: Boolean) = Appearance(store, type, document, carryOver)

    @Test
    fun defaults() {
        val a = look(DocumentType.PDF, "A", carryOver = true)
        assertEquals(Appearance.AUTO, a.scheme)
        assertNull(a.lightTheme)
        assertEquals("dark", a.darkTheme)
        assertEquals(Appearance.PAGES, a.epubLayout)
        assertEquals(1.0, a.epubScale, 0.0)
    }

    @Test
    fun epubZoomCarriesOverOrStaysWithItsDocument() {
        look(DocumentType.EPUB, "A", carryOver = true).epubScale = 1.4
        assertEquals(1.4, look(DocumentType.EPUB, "B", carryOver = true).epubScale, 0.0)
        look(DocumentType.EPUB, "B", carryOver = false).epubScale = 0.8
        assertEquals(0.8, look(DocumentType.EPUB, "B", carryOver = false).epubScale, 0.0)
        assertEquals(1.4, look(DocumentType.EPUB, "C", carryOver = false).epubScale, 0.0)
    }

    @Test
    fun carriedOverToTheSameTypeOnly() {
        look(DocumentType.PDF, "A", carryOver = true).lightTheme = "sepia"
        assertEquals("sepia", look(DocumentType.PDF, "B", carryOver = true).lightTheme)
        assertNull(look(DocumentType.EPUB, "C", carryOver = true).lightTheme)
    }

    @Test
    fun withoutCarryOverAChangeStaysWithItsDocument() {
        look(DocumentType.PDF, "A", carryOver = true).lightTheme = "sepia"
        look(DocumentType.PDF, "B", carryOver = false).lightTheme = "snow"
        assertEquals("snow", look(DocumentType.PDF, "B", carryOver = false).lightTheme)
        // others still look as their type
        assertEquals("sepia", look(DocumentType.PDF, "C", carryOver = false).lightTheme)
        // and so does B once changes carry over again
        assertEquals("sepia", look(DocumentType.PDF, "B", carryOver = true).lightTheme)
    }

    @Test
    fun aDocumentsOwnWhiteHidesItsTypesTheme() {
        look(DocumentType.PDF, "A", carryOver = true).lightTheme = "sepia"
        look(DocumentType.PDF, "B", carryOver = false).lightTheme = null
        assertNull(look(DocumentType.PDF, "B", carryOver = false).lightTheme)
    }

    @Test
    fun onlyTheLastDocumentsKeepTheirOwnLook() {
        for (i in 0..Appearance.KEEP_DOCUMENTS) look(DocumentType.EPUB, "doc$i", carryOver = false).epubLayout = Appearance.SCROLL
        assertEquals(Appearance.PAGES, look(DocumentType.EPUB, "doc0", carryOver = false).epubLayout)
        assertEquals(Appearance.SCROLL, look(DocumentType.EPUB, "doc1", carryOver = false).epubLayout)
        assertEquals(Appearance.KEEP_DOCUMENTS, map.keys.count { it.startsWith("document.") })
    }
}
