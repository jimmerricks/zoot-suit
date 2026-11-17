package com.mickstarify.zooforzotero.ZoteroAPI

import com.google.gson.JsonObject
import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentStorageManager
import com.mickstarify.zooforzotero.ZoteroStorage.Database.GroupInfo
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock

/** The requests of the annotation pass and of annotation uploads. */
class ZoteroAnnotationsTest {
    private lateinit var server: MockWebServer
    private lateinit var api: ZoteroAPI

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        api = ZoteroAPI("key", "1", "user", mock<AttachmentStorageManager>(), mock<PreferenceManager>(),
            baseUrl = server.url("/").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun aPageOfAnnotationsWithItsVersions() {
        server.enqueue(MockResponse()
            .setHeader("Last-Modified-Version", "120")
            .setHeader("Total-Results", "250")
            .setBody("""[{"key":"AAAAAAAA","version":118,"data":{"key":"AAAAAAAA","itemType":"annotation"}}]"""))
        val page = api.getAnnotations(GroupInfo.NO_GROUP_ID, 100, 200)!!
        assertEquals(120, page.libraryVersion)
        assertEquals(250, page.total)
        assertEquals(118, page.items.single().first)
        assertEquals("annotation", page.items.single().second.get("itemType").asString)
        val request = server.takeRequest()
        assertEquals("/users/1/items?since=100&start=200&limit=100&itemType=annotation", request.path)
        assertEquals("100", request.getHeader("If-Modified-Since-Version"))
    }

    @Test
    fun nothingChangedIsNull() {
        server.enqueue(MockResponse().setResponseCode(304))
        assertNull(api.getAnnotations(7, 100, 0))
        assertEquals("/groups/7/items?since=100&start=0&limit=100&itemType=annotation", server.takeRequest().path)
    }

    @Test
    fun aWriteGivesTheNewVersion() {
        server.enqueue(MockResponse()
            .setHeader("Last-Modified-Version", "121")
            .setBody("""{"successful":{"0":{"key":"AAAAAAAA"}},"unchanged":{},"failed":{"1":{"key":"BBBBBBBB","code":412,"message":"x"}}}"""))
        val (outcomes, version) = api.writeItems(listOf(JsonObject(), JsonObject()))
        assertEquals(121, version)
        assertNull(outcomes[0])
        assertEquals(412, outcomes[1]!!.code)
    }

    @Test
    fun aDeleteAnswersWithItsCode() {
        server.enqueue(MockResponse().setResponseCode(412))
        assertEquals(412, api.deleteItemAt("AAAAAAAA", 5))
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/users/1/items/AAAAAAAA", request.path)
        assertEquals("5", request.getHeader("If-Unmodified-Since-Version"))
    }
}
