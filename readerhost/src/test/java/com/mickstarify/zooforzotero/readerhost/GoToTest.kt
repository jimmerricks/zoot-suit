package com.mickstarify.zooforzotero.readerhost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoToTest {
    private val labels = listOf("i", "ii", "1", "2", "3")

    @Test
    fun `a PDF page label wins over the page number`() {
        // "2" is the page labelled 2 (index 3), not the second page
        assertEquals(3, GoTo.pdf("2", labels, 5)!!.getInt("pageIndex"))
        assertEquals(1, GoTo.pdf(" ii ", labels, 5)!!.getInt("pageIndex"))
    }

    @Test
    fun `a PDF page number counts from 1 when no label matches`() {
        assertEquals(4, GoTo.pdf("5", labels, 5)!!.getInt("pageIndex"))
        assertEquals(0, GoTo.pdf("1", emptyList(), 5)!!.getInt("pageIndex"))
    }

    @Test
    fun `no such PDF page`() {
        assertNull(GoTo.pdf("6", emptyList(), 5))
        assertNull(GoTo.pdf("0", emptyList(), 5))
        assertNull(GoTo.pdf("xiv", labels, 5))
        assertNull(GoTo.pdf("  ", labels, 5))
    }

    @Test
    fun `an EPUB percentage picks the location at that share`() {
        assertEquals(0, GoTo.percent("0", 200)!!.getInt("pageIndex"))
        assertEquals(90, GoTo.percent("45%", 200)!!.getInt("pageIndex"))
        // 100% is the last location, not one past it
        assertEquals(199, GoTo.percent("100", 200)!!.getInt("pageIndex"))
        assertEquals(1, GoTo.percent("0.5", 200)!!.getInt("pageIndex"))
    }

    @Test
    fun `no such percentage`() {
        assertNull(GoTo.percent("101", 200))
        assertNull(GoTo.percent("-1", 200))
        assertNull(GoTo.percent("half", 200))
        assertNull(GoTo.percent("50", 0))
    }

    @Test
    fun `an EPUB print page goes as its label`() {
        assertEquals("xii", GoTo.printPage(" xii ")!!.getString("pageNumber"))
        assertNull(GoTo.printPage(""))
    }
}
