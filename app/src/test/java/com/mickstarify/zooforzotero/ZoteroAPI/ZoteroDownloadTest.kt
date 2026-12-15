package com.mickstarify.zooforzotero.ZoteroAPI

import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentStorageManager
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemData
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemInfo
import com.mickstarify.zooforzotero.ZoteroStorage.md5Hex
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import java.io.File
import java.util.concurrent.TimeUnit

/** A Zotero file download reaches the attachment's copy only once it's complete. */
class ZoteroDownloadTest {
    private lateinit var server: MockWebServer
    private val temps = mutableListOf<File>()
    private var written: String? = null
    // whether storage renamed the download into place (App storage) or copied it
    private var renamed = true

    private val storage = mock<AttachmentStorageManager> {
        on { downloadTempFile(any()) } doAnswer { File.createTempFile("test-", ".download").also { temps += it } }
        on { writeAttachmentFromFile(any(), any()) } doAnswer { written = it.getArgument<File>(0).readText(); renamed }
    }
    private lateinit var api: ZoteroAPI

    private val attachment = Item().apply {
        itemInfo = ItemInfo("ATTA2345", version = 1, deleted = false)
        itemData = listOf(
            ItemData("ATTA2345", "itemType", "attachment", "String"),
            ItemData("ATTA2345", "filename", "a.pdf", "String"),
        )
        creators = emptyList()
        tags = emptyList()
        collections = emptyList()
    }

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        api = ZoteroAPI("key", "1", "user", storage, mock<PreferenceManager>(), baseUrl = server.url("/").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `a whole download replaces the copy`() {
        server.enqueue(MockResponse().setBody("%PDF-new"))

        api.downloadItemRx(attachment).test().awaitDone(5, TimeUnit.SECONDS)
            .assertComplete()

        assertEquals("%PDF-new", written)
        assertFalse(temps.single().exists())
    }

    @Test
    fun `a download matching Zotero's md5 replaces the copy`() {
        server.enqueue(MockResponse().setBody("%PDF-new"))

        // case doesn't matter, as in the md5 checks after a download
        api.downloadItemRx(attachment, expectedMd5 = md5Hex("%PDF-new".byteInputStream()).uppercase())
            .test().awaitDone(5, TimeUnit.SECONDS)
            .assertComplete()

        assertEquals("%PDF-new", written)
    }

    @Test
    fun `a download renamed into place reports the md5 it was checked with`() {
        server.enqueue(MockResponse().setBody("%PDF-new"))

        val last = api.downloadItemRx(attachment).test().awaitDone(5, TimeUnit.SECONDS)
            .assertComplete().values().last()

        assertEquals(md5Hex("%PDF-new".byteInputStream()), last.storedMd5)
        assertEquals(8L, last.progress)
    }

    @Test
    fun `a download copied into place leaves its md5 to be read from the copy`() {
        renamed = false
        server.enqueue(MockResponse().setBody("%PDF-new"))

        val last = api.downloadItemRx(attachment).test().awaitDone(5, TimeUnit.SECONDS)
            .assertComplete().values().last()

        assertNull(last.storedMd5)
    }

    @Test
    fun `a damaged download leaves the copy alone`() {
        server.enqueue(MockResponse().setBody("%PDF-damaged"))

        api.downloadItemRx(attachment, expectedMd5 = md5Hex("%PDF-new".byteInputStream()))
            .test().awaitDone(5, TimeUnit.SECONDS)
            .assertError(DamagedDownloadException::class.java)

        verify(storage, never()).writeAttachmentFromFile(any(), any())
        assertFalse(temps.single().exists())
    }

    @Test
    fun `a download cut off midway leaves the copy alone`() {
        server.enqueue(
            MockResponse().setBody("%PDF-" + "x".repeat(200_000))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        )

        api.downloadItemRx(attachment).test().awaitDone(5, TimeUnit.SECONDS)
            .assertError { true }

        verify(storage, never()).writeAttachmentFromFile(any(), any())
        verify(storage, never()).deleteAttachment(any())
        assertFalse(temps.single().exists())
    }
}
