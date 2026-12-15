package com.mickstarify.zooforzotero.readerhost

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingPositionTest {
    private val pdfState = JSONObject("""{"pageIndex":4,"scale":"page-width","top":120,"left":-5,"scrollMode":0}""")
    private val epubState = JSONObject("""{"cfi":"epubcfi(/6/8!/4/2)","cfiElementOffset":12,"scale":1.2,"flowMode":"paginated"}""")
    private val snapshotState = JSONObject("""{"scrollYPercent":42.5,"scale":1}""")

    @Test
    fun `each type's position is the part Zotero syncs`() {
        assertEquals(4, ReadingPosition.of(DocumentType.PDF, pdfState))
        assertEquals("epubcfi(/6/8!/4/2)", ReadingPosition.of(DocumentType.EPUB, epubState))
        assertEquals(42.5, ReadingPosition.of(DocumentType.SNAPSHOT, snapshotState))
        assertNull(ReadingPosition.of(DocumentType.PDF, JSONObject("{}")))
        assertNull(ReadingPosition.of(DocumentType.PDF, null))
    }

    @Test
    fun `a PDF's position is the page shown, when the stats gave it`() {
        // the view's top is the end of page 4 (kept clear for the bars), page 5 is shown
        assertEquals(5, ReadingPosition.of(DocumentType.PDF, pdfState, shownPageIndex = 5))
        assertEquals(4, ReadingPosition.of(DocumentType.PDF, pdfState, shownPageIndex = null))
        // only PDFs: an EPUB's page index is a location, not its position
        assertEquals("epubcfi(/6/8!/4/2)", ReadingPosition.of(DocumentType.EPUB, epubState, shownPageIndex = 5))
    }

    @Test
    fun `a PDF moved to another page loses its scroll in the old one, keeps its zoom`() {
        val moved = ReadingPosition.moved(DocumentType.PDF, pdfState, 20)!!
        assertEquals(20, moved.getInt("pageIndex"))
        assertFalse(moved.has("top"))
        assertFalse(moved.has("left"))
        assertEquals("page-width", moved.getString("scale"))
        // the state given is left as it was
        assertEquals(4, pdfState.getInt("pageIndex"))
    }

    @Test
    fun `an EPUB moved to another CFI loses the offset from the old one`() {
        val moved = ReadingPosition.moved(DocumentType.EPUB, epubState, "epubcfi(/6/14!/4/2)")!!
        assertEquals("epubcfi(/6/14!/4/2)", moved.getString("cfi"))
        assertFalse(moved.has("cfiElementOffset"))
        assertEquals("paginated", moved.getString("flowMode"))
    }

    @Test
    fun `a position for a document never opened here is a state of its own`() {
        assertEquals(7, ReadingPosition.moved(DocumentType.PDF, null, 7)!!.getInt("pageIndex"))
        assertEquals(80.0, ReadingPosition.moved(DocumentType.SNAPSHOT, null, 80)!!.getDouble("scrollYPercent"), 0.0)
    }

    @Test
    fun `a position of the wrong kind changes nothing`() {
        // Zotero discards a PDF page index that isn't a whole number
        assertSame(pdfState, ReadingPosition.moved(DocumentType.PDF, pdfState, 2.5))
        assertSame(pdfState, ReadingPosition.moved(DocumentType.PDF, pdfState, "epubcfi(/6/2)"))
        assertSame(epubState, ReadingPosition.moved(DocumentType.EPUB, epubState, 3))
    }

    @Test
    fun `where navigate goes`() {
        assertEquals(20, ReadingPosition.location(DocumentType.PDF, 20)!!.getInt("pageIndex"))
        assertEquals("epubcfi(/6/2)", ReadingPosition.location(DocumentType.EPUB, "epubcfi(/6/2)")!!.getString("pageNumber"))
        // the reader's own (and Zotero's) shortened form
        assertEquals("epubcfi(/6/8!/4/52/1:0)", ReadingPosition.location(DocumentType.EPUB, "/6/8!/4/52/1:0")!!.getString("pageNumber"))
        // the reader's "_start" isn't a CFI it can go to
        assertNull(ReadingPosition.location(DocumentType.EPUB, "_start"))
        assertNull(ReadingPosition.location(DocumentType.SNAPSHOT, 50.0))
    }

    @Test
    fun `positions as JSON text, and back`() {
        assertEquals("12", ReadingPosition.toJson(12))
        assertEquals("42", ReadingPosition.toJson(42.0))
        assertEquals("42.5", ReadingPosition.toJson(42.5))
        assertEquals("\"epubcfi(/6/2!/4)\"", ReadingPosition.toJson("epubcfi(/6/2!/4)"))
        assertEquals(12, ReadingPosition.fromJson("12"))
        assertEquals(42.5, ReadingPosition.fromJson("42.5"))
        assertEquals("epubcfi(/6/2!/4)", ReadingPosition.fromJson("\"epubcfi(/6/2!/4)\""))
        assertNull(ReadingPosition.fromJson(null))
        assertNull(ReadingPosition.fromJson("{\"a\":1}"))
    }

    @Test
    fun `the same place in either number form`() {
        assertTrue(ReadingPosition.same(3, 3.0))
        assertTrue(ReadingPosition.same("x", "x"))
        assertFalse(ReadingPosition.same(3, 4))
        assertFalse(ReadingPosition.same(null, 3))
        assertTrue(ReadingPosition.same(null, null))
    }
}
