package com.mickstarify.zooforzotero.Reader

import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentStorageManager
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ReadingPosition
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ReadingPositionDao
import com.mickstarify.zooforzotero.readerhost.DocumentType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

/** Reading positions against Zotero's settings API (the requests as checked on the scratch account, 2026-12-11). */
class ReadingPositionSyncTest {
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

    private lateinit var server: MockWebServer
    private lateinit var api: ZoteroAPI
    private val dao = FakeDao()
    private var clock = 1000L
    private val positions = ReadingPositions(dao) { clock }
    private val preferences = mock<PreferenceManager> {
        on { usesReader() } doReturn true
        on { sharesReadingPositions() } doReturn true
        on { getReadingPositionsVersion() } doReturn 100
    }
    private lateinit var sync: ReadingPositionSync

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        api = ZoteroAPI("key", "1", "user", mock<AttachmentStorageManager>(), mock<PreferenceManager>(),
            baseUrl = server.url("/").toString())
        sync = ReadingPositionSync({ api }, positions, preferences)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun readTo(group: Int, key: String, page: Int) =
        positions.changedAs(DocumentType.PDF, group, key, JSONObject().put("pageIndex", page))

    @Test
    fun `setting names`() {
        assertEquals("lastPageIndex_u_AAAAAAAA", ReadingPositionSync.settingOf(-1, "AAAAAAAA"))
        assertEquals("lastPageIndex_g123_AAAAAAAA", ReadingPositionSync.settingOf(123, "AAAAAAAA"))
        assertEquals(-1 to "AAAAAAAA", ReadingPositionSync.attachmentOf("lastPageIndex_u_AAAAAAAA"))
        assertEquals(123 to "AAAAAAAA", ReadingPositionSync.attachmentOf("lastPageIndex_g123_AAAAAAAA"))
        assertNull(ReadingPositionSync.attachmentOf("lastReadAloudPosition_u_AAAAAAAA"))
        assertNull(ReadingPositionSync.attachmentOf("lastPageIndex_u_short"))
    }

    @Test
    fun `a sync sends what moved here, then fetches what changed in Zotero`() {
        readTo(-1, "AAAAAAAA", 12)
        server.enqueue(MockResponse().setResponseCode(204).setHeader("Last-Modified-Version", "120"))
        server.enqueue(MockResponse().setHeader("Last-Modified-Version", "125").setBody("""{
            "lastPageIndex_u_AAAAAAAA": {"value": 12, "version": 120},
            "lastPageIndex_g7_BBBBBBBB": {"value": "epubcfi(/6/4!/2)", "version": 124},
            "tagColors": {"value": [], "version": 90}
        }"""))
        sync.sync()

        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/users/1/settings/lastPageIndex_u_AAAAAAAA", put.path)
        // created: no version known
        assertEquals("0", put.getHeader("If-Unmodified-Since-Version"))
        assertEquals("""{"value":12}""", put.body.readUtf8())
        assertEquals("/users/1/settings?since=100", server.takeRequest().path)

        assertEquals("12", dao.get(-1, "AAAAAAAA")!!.zotero)
        assertEquals(120, dao.get(-1, "AAAAAAAA")!!.zoteroVersion)
        assertTrue(positions.pending().isEmpty())
        val epub = dao.get(7, "BBBBBBBB")!!
        assertEquals("\"epubcfi(/6/4!/2)\"", epub.zotero)
        assertEquals(124, epub.zoteroVersion)
        verify(preferences).setReadingPositionsVersion(125)
    }

    @Test
    fun `a write names the version it replaces`() {
        positions.fromZotero(-1, "AAAAAAAA", "3", version = 80)
        clock = 2000
        readTo(-1, "AAAAAAAA", 9)
        server.enqueue(MockResponse().setResponseCode(204).setHeader("Last-Modified-Version", "130"))
        sync.send(-1, "AAAAAAAA")
        assertEquals("80", server.takeRequest().getHeader("If-Unmodified-Since-Version"))
        assertEquals(130, dao.get(-1, "AAAAAAAA")!!.zoteroVersion)
    }

    @Test
    fun `changed in Zotero since, Zotero's is taken`() {
        positions.fromZotero(-1, "AAAAAAAA", "3", version = 80)
        clock = 2000
        readTo(-1, "AAAAAAAA", 9)
        clock = 3000
        server.enqueue(MockResponse().setResponseCode(412))
        server.enqueue(MockResponse().setBody("""{"value": 30, "version": 140}"""))
        sync.send(-1, "AAAAAAAA")
        server.takeRequest()
        assertEquals("/users/1/settings/lastPageIndex_u_AAAAAAAA", server.takeRequest().path)
        assertEquals(30, positions.opening(-1, "AAAAAAAA", DocumentType.PDF)!!.getInt("pageIndex"))
        assertTrue(positions.pending().isEmpty())
    }

    @Test
    fun `gone from Zotero, it is written anew`() {
        positions.fromZotero(-1, "AAAAAAAA", "3", version = 80)
        clock = 2000
        readTo(-1, "AAAAAAAA", 9)
        server.enqueue(MockResponse().setResponseCode(412))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(204).setHeader("Last-Modified-Version", "150"))
        sync.send(-1, "AAAAAAAA")
        server.takeRequest()
        server.takeRequest()
        assertEquals("0", server.takeRequest().getHeader("If-Unmodified-Since-Version"))
        assertEquals("9", dao.get(-1, "AAAAAAAA")!!.zotero)
        assertEquals(150, dao.get(-1, "AAAAAAAA")!!.zoteroVersion)
    }

    @Test
    fun `refresh gives Zotero's position only when newer`() {
        positions.fromZotero(-1, "AAAAAAAA", "3", version = 80)
        server.enqueue(MockResponse().setBody("""{"value": 3, "version": 80}"""))
        assertNull(sync.refresh(-1, "AAAAAAAA", seenAt = 5000, timeoutMs = 1000))
        server.enqueue(MockResponse().setBody("""{"value": 17, "version": 90}"""))
        assertEquals("17", sync.refresh(-1, "AAAAAAAA", seenAt = 5000, timeoutMs = 1000))
        assertEquals(5000, dao.get(-1, "AAAAAAAA")!!.zoteroSeenAt)
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(sync.refresh(-1, "BBBBBBBB", seenAt = 5000, timeoutMs = 1000))
    }

    @Test
    fun `nothing goes to Zotero when sharing is off`() {
        val off = mock<PreferenceManager> {
            on { usesReader() } doReturn true
            on { sharesReadingPositions() } doReturn false
        }
        readTo(-1, "AAAAAAAA", 12)
        val quiet = ReadingPositionSync({ api }, positions, off)
        quiet.sync()
        quiet.send(-1, "AAAAAAAA")
        assertNull(quiet.refresh(-1, "AAAAAAAA", 0, 1000))
        assertEquals(0, server.requestCount)
        verify(off, never()).setReadingPositionsVersion(org.mockito.kotlin.any())
    }
}
