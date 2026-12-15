package com.mickstarify.zooforzotero.ZoteroAPI

import android.net.Uri
import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentStorageManager
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemInfo
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.util.concurrent.TimeUnit

/**
 * The form posted to S3 carries every field Zotero's authorization gave, in its order,
 * the file last: the policy they're signed with requires each one, and Zotero adds fields
 * (x-amz-storage-class, which a fixed list left out: S3 answered 403 to every upload).
 */
class ZoteroUploadFieldsTest {
    private lateinit var server: MockWebServer
    private lateinit var api: ZoteroAPI

    private val attachment = Item().apply {
        itemInfo = ItemInfo("ATTA2345", version = 1, deleted = false)
        itemData = emptyList()
        creators = emptyList()
        tags = emptyList()
        collections = emptyList()
    }

    private val storage = mock<AttachmentStorageManager> {
        on { getAttachmentUri(any()) } doReturn mock<Uri>()
        on { getMtime(any()) } doReturn 1L
        on { getFilenameForItem(any()) } doReturn "a.md"
        on { getFileSize(any<Uri>()) } doReturn 4L
        on { uploadBody(any(), any(), any()) } doReturn "data".toRequestBody("application/octet-stream".toMediaType())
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
    fun `every authorised field goes to S3 in Zotero's order, the file last`() {
        val s3 = server.url("/s3/").toString()
        server.enqueue(MockResponse().setBody("""
            {"url":"$s3","params":{"key":"k","acl":"private","Content-MD5":"m",
            "success_action_status":"201","x-amz-storage-class":"INTELLIGENT_TIERING",
            "policy":"p","x-amz-algorithm":"a","x-amz-credential":"c","x-amz-date":"d",
            "x-amz-signature":"s","x-amz-security-token":"t","x-amz-new-field":"n"},
            "uploadKey":"u"}
        """.trimIndent()))
        server.enqueue(MockResponse().setResponseCode(201)) // S3
        server.enqueue(MockResponse().setResponseCode(204)) // registered

        api.updateAttachment(attachment, "old-md5", "new-md5").test().awaitDone(5, TimeUnit.SECONDS)
            .assertComplete()

        server.takeRequest() // the authorization
        val upload = server.takeRequest()
        assertEquals("/s3/", upload.path)
        val names = Regex("""name="([^"]+)"""").findAll(upload.body.readUtf8()).map { it.groupValues[1] }.toList()
        assertEquals(
            listOf("key", "acl", "Content-MD5", "success_action_status", "x-amz-storage-class", "policy",
                "x-amz-algorithm", "x-amz-credential", "x-amz-date", "x-amz-signature",
                "x-amz-security-token", "x-amz-new-field", "file"),
            names
        )
        assertEquals("/users/1/items/ATTA2345/file", server.takeRequest().path)
    }

    @Test
    fun `a refusal from S3 says S3's reason`() {
        server.enqueue(MockResponse().setBody(
            "{\"url\":\"${server.url("/s3/")}\",\"params\":{\"key\":\"k\"},\"uploadKey\":\"u\"}"
        ))
        server.enqueue(MockResponse().setResponseCode(403).setBody(
            "<?xml version=\"1.0\"?><Error><Code>AccessDenied</Code>" +
                    "<Message>Invalid according to Policy: Policy expired.</Message></Error>"
        ))

        api.updateAttachment(attachment, "old-md5", "new-md5").test().awaitDone(5, TimeUnit.SECONDS)
            .assertError { it.message == "Zotero's file storage refused the upload (403): Invalid according to Policy: Policy expired." }
    }
}
