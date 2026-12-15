package com.mickstarify.zooforzotero.readerhost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentTypeTest {
    private val none = ByteArray(0)

    @Test
    fun mimeTypeWins() {
        assertEquals(DocumentType.EPUB, DocumentType.detect("application/epub+zip", "x.pdf", "%PDF-1.7".toByteArray()))
        assertEquals(DocumentType.SNAPSHOT, DocumentType.detect("text/html; charset=utf-8", null, none))
    }

    @Test
    fun nameWhenTheTypeIsVague() {
        assertEquals(DocumentType.PDF, DocumentType.detect("application/octet-stream", "Paper.PDF", none))
        assertEquals(DocumentType.EPUB, DocumentType.detect(null, "book.epub", none))
        assertEquals(DocumentType.SNAPSHOT, DocumentType.detect(null, "page.htm", none))
    }

    @Test
    fun bytesLast() {
        assertEquals(DocumentType.PDF, DocumentType.detect(null, "download", "%PDF-1.4\n".toByteArray()))
        val epub = "PK\u0003\u0004" + "x".repeat(26) + "mimetypeapplication/epub+zip"
        assertEquals(DocumentType.EPUB, DocumentType.detect(null, null, epub.toByteArray(Charsets.ISO_8859_1)))
        assertEquals(DocumentType.SNAPSHOT, DocumentType.detect(null, null, "﻿\n<!DOCTYPE html>".toByteArray()))
    }

    @Test
    fun otherZipsAndFilesAreNotShown() {
        assertNull(DocumentType.detect(null, "a.docx", "PK\u0003\u0004word/".toByteArray()))
        assertNull(DocumentType.detect("image/png", "a.png", byteArrayOf(0x89.toByte(), 'P'.code.toByte())))
    }
}
