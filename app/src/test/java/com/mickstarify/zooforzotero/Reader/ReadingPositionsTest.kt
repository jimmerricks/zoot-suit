package com.mickstarify.zooforzotero.Reader

import com.mickstarify.zooforzotero.ZoteroStorage.Database.ReadingPosition
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ReadingPositionDao
import com.mickstarify.zooforzotero.readerhost.DocumentType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingPositionsTest {
    private fun ReadingPositions.changedAs(type: DocumentType, group: Int, key: String, state: JSONObject) =
        changed(group, key, state, com.mickstarify.zooforzotero.readerhost.ReadingPosition.of(type, state))

    private class FakeDao : ReadingPositionDao {
        val rows = LinkedHashMap<Pair<Int, String>, ReadingPosition>()
        override fun get(group: Int, attachmentKey: String) = rows[group to attachmentKey]
        override fun put(position: ReadingPosition) { rows[position.group to position.attachmentKey] = position }
        override fun movedSinceZotero() = rows.values.filter { it.position != null && it.movedAt > it.zoteroSeenAt }
        override fun deleteForGroup(group: Int) { rows.keys.removeAll { it.first == group } }
        override fun delete(keys: List<String>) { rows.keys.removeAll { it.second in keys } }
    }

    private val dao = FakeDao()
    private var clock = 1000L
    private val positions = ReadingPositions(dao) { clock }
    private val pdf = DocumentType.PDF

    private fun page(i: Int, top: Int = 0) = JSONObject().put("pageIndex", i).put("top", top).put("scale", "page-width")

    @Test
    fun `nothing known opens at the start`() {
        assertNull(positions.opening(-1, "AAAAAAAA", pdf))
    }

    @Test
    fun `reopens where it was read here`() {
        positions.changedAs(pdf, -1, "AAAAAAAA", page(7, top = 300))
        val state = positions.opening(-1, "AAAAAAAA", pdf)!!
        assertEquals(7, state.getInt("pageIndex"))
        assertEquals(300, state.getInt("top"))
    }

    @Test
    fun `zooming isn't moving`() {
        positions.changedAs(pdf, -1, "AAAAAAAA", page(7))
        clock = 2000
        positions.changedAs(pdf, -1, "AAAAAAAA", page(7).put("scale", 1.5))
        assertEquals(1000, dao.get(-1, "AAAAAAAA")!!.movedAt)
        assertEquals(1.5, positions.opening(-1, "AAAAAAAA", pdf)!!.getDouble("scale"), 0.0)
    }

    @Test
    fun `Zotero's position learned after the last move here wins`() {
        positions.changedAs(pdf, -1, "AAAAAAAA", page(7, top = 300))
        clock = 2000
        assertTrue(positions.fromZotero(-1, "AAAAAAAA", "20", version = 50))
        val state = positions.opening(-1, "AAAAAAAA", pdf)!!
        assertEquals(20, state.getInt("pageIndex"))
        // the scroll inside page 7 means nothing on page 20; the zoom still applies
        assertFalse(state.has("top"))
        assertEquals("page-width", state.getString("scale"))
        assertTrue(positions.pending().isEmpty())
    }

    @Test
    fun `a move here after Zotero's was learned wins, and is to send`() {
        positions.fromZotero(-1, "AAAAAAAA", "20", version = 50)
        clock = 2000
        positions.changedAs(pdf, -1, "AAAAAAAA", page(20)) // opened at Zotero's: not a place of this device's own
        clock = 3000
        positions.changedAs(pdf, -1, "AAAAAAAA", page(25))
        assertEquals(25, positions.opening(-1, "AAAAAAAA", pdf)!!.getInt("pageIndex"))
        assertEquals("25", positions.pending().single().position)
    }

    @Test
    fun `opening at Zotero's position leaves nothing to send`() {
        positions.fromZotero(-1, "AAAAAAAA", "20", version = 50)
        clock = 2000
        positions.changedAs(pdf, -1, "AAAAAAAA", page(20, top = 40))
        assertTrue(positions.pending().isEmpty())
        // and from then on this device's state, scroll and all, is the one to open at
        assertEquals(40, positions.opening(-1, "AAAAAAAA", pdf)!!.getInt("top"))
    }

    @Test
    fun `a Zotero version already known changes nothing`() {
        positions.fromZotero(-1, "AAAAAAAA", "20", version = 50)
        assertFalse(positions.fromZotero(-1, "AAAAAAAA", "21", version = 50))
        assertEquals("20", dao.get(-1, "AAAAAAAA")!!.zotero)
    }

    @Test
    fun `a position for an attachment never opened here opens it there`() {
        positions.fromZotero(5, "BBBBBBBB", "\"epubcfi(/6/4!/4)\"", version = 9)
        assertEquals("epubcfi(/6/4!/4)", positions.opening(5, "BBBBBBBB", DocumentType.EPUB)!!.getString("cfi"))
    }

    @Test
    fun `sent is Zotero's, unless it moved again meanwhile`() {
        positions.changedAs(pdf, -1, "AAAAAAAA", page(3))
        val sending = positions.pending().single()
        clock = 2000
        positions.changedAs(pdf, -1, "AAAAAAAA", page(4))
        positions.sent(sending, version = 60)
        val row = dao.get(-1, "AAAAAAAA")!!
        assertEquals("3", row.zotero)
        assertEquals(60, row.zoteroVersion)
        assertEquals("4", positions.pending().single().position)
        positions.sent(positions.pending().single(), version = 61)
        assertTrue(positions.pending().isEmpty())
        assertEquals(4, positions.opening(-1, "AAAAAAAA", pdf)!!.getInt("pageIndex"))
    }

    @Test
    fun `a snapshot's percentage in either number form is the same place`() {
        positions.fromZotero(-1, "CCCCCCCC", "42", version = 3)
        clock = 2000
        positions.changedAs(DocumentType.SNAPSHOT, -1, "CCCCCCCC", JSONObject().put("scrollYPercent", 42.0))
        assertTrue(positions.pending().isEmpty())
    }

    @Test
    fun `none in Zotero any more, so the next write creates it`() {
        positions.fromZotero(-1, "AAAAAAAA", "20", version = 50)
        positions.noneInZotero(-1, "AAAAAAAA")
        val row = dao.get(-1, "AAAAAAAA")!!
        assertNull(row.zotero)
        assertEquals(0, row.zoteroVersion)
    }
}
