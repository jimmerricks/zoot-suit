package com.mickstarify.zooforzotero.ZoteroStorage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Date
import java.util.TimeZone

class KeptCopiesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    // 2026-12-01 noon UTC
    private val day = Date(1796126400000L)

    private fun md5(s: String) = md5Hex(s.byteInputStream())

    @Test
    fun `the kept name says whose edits and when`() {
        val local = java.text.SimpleDateFormat("yyyy-MM-dd").apply { timeZone = TimeZone.getDefault() }.format(day)
        assertEquals("paper (my edits, $local).pdf", KeptCopies.keptName("paper.pdf", day))
        assertEquals("notes (my edits, $local)", KeptCopies.keptName("notes", day))
        assertEquals("a.b (my edits, $local).md", KeptCopies.keptName("dir/a.b.md", day))
    }

    @Test
    fun `keeps the content under the attachment's key`() {
        val kept = KeptCopies(tmp.root)
        val file = kept.keep("ABCD1234", "paper.pdf", md5("edited"), { "edited".byteInputStream() }, day)
        assertEquals("edited", file.readText())
        assertEquals(File(tmp.root, "ABCD1234"), file.parentFile)
        assertEquals(listOf(file), kept.of("ABCD1234"))
        assertTrue(kept.of("OTHER123").isEmpty())
    }

    @Test
    fun `the same content is kept once, other content beside it`() {
        val kept = KeptCopies(tmp.root)
        val first = kept.keep("ABCD1234", "paper.pdf", md5("one"), { "one".byteInputStream() }, day)
        val again = kept.keep("ABCD1234", "paper.pdf", md5("one"), { error("not read again") }, day)
        assertEquals(first, again)
        val second = kept.keep("ABCD1234", "paper.pdf", md5("two"), { "two".byteInputStream() }, day)
        assertTrue(second.name.endsWith(" 2.pdf"))
        assertEquals(2, kept.of("ABCD1234").size)
        kept.keep("EFGH5678", "b.pdf", md5("three"), { "three".byteInputStream() }, day)
        assertEquals(3, kept.count())
    }

    @Test
    fun `a failed copy leaves nothing behind`() {
        val kept = KeptCopies(tmp.root)
        val broken = object : java.io.InputStream() {
            override fun read(): Int = throw java.io.IOException("gone")
        }
        runCatching { kept.keep("ABCD1234", "paper.pdf", "x", { broken }, day) }
        assertTrue(kept.of("ABCD1234").isEmpty())
        assertTrue(File(tmp.root, "ABCD1234").listFiles()!!.isEmpty())
    }

    @Test
    fun `deletes its own files only, and the empty folder`() {
        val kept = KeptCopies(tmp.root)
        val file = kept.keep("ABCD1234", "paper.pdf", md5("e"), { "e".byteInputStream() }, day)
        val outside = tmp.newFile("other.pdf")
        assertFalse(kept.delete(outside))
        assertTrue(outside.exists())
        assertTrue(kept.delete(file))
        assertFalse(File(tmp.root, "ABCD1234").exists())
    }
}
