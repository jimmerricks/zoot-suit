package com.mickstarify.zooforzotero.readerhost

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PagePositionTest {
    @Test
    fun pdfPagesStayPages() {
        val p = PagePosition.from(JSONObject("""{"pageIndex":3,"pageLabel":"4","pagesCount":14}"""), DocumentType.PDF)
        assertEquals(PagePosition.Kind.PAGE, p.kind)
        assertEquals("4", p.label)
        assertEquals(14, p.count)
        assertNull(p.percent)
    }

    @Test
    fun pdfWithoutLabelCountsFromOne() {
        val p = PagePosition.from(JSONObject("""{"pageIndex":0,"pageLabel":"","pagesCount":2}"""), DocumentType.PDF)
        assertEquals("1", p.label)
    }

    // As the API 34 emulator gave it for demo.epub (2026-11-18): location 20 of 195
    @Test
    fun epubWithoutPrintPagesIsAPercentage() {
        val p = PagePosition.from(
            JSONObject("""{"pageIndex":19,"pageLabel":"20","pagesCount":195,"usePhysicalPageNumbers":false}"""),
            DocumentType.EPUB,
        )
        assertEquals(PagePosition.Kind.LOCATION, p.kind)
        assertEquals(9, p.percent)
    }

    @Test
    fun epubWithPrintPagesHasPageAndPercentage() {
        val p = PagePosition.from(
            JSONObject("""{"pageIndex":11,"pageLabel":"xii","pagesCount":312,"usePhysicalPageNumbers":true}"""),
            DocumentType.EPUB,
        )
        assertEquals(PagePosition.Kind.PRINT_PAGE, p.kind)
        assertEquals("xii", p.label)
        assertEquals(3, p.percent)
    }

    @Test
    fun epubBeforeTheFirstMarkerHasNoPercentage() {
        val p = PagePosition.from(JSONObject("""{"pageLabel":"","pagesCount":5}"""), DocumentType.EPUB)
        assertNull(p.percent)
        assertNull(p.label)
    }
}
