package com.mickstarify.zooforzotero.ZoteroStorage

import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationPages
import org.junit.Assert.assertEquals
import org.junit.Test

class AnnotationPagesTest {
    private val all = listOf("""{"id":"A"}""", """{"id":"B"}""", """{"id":"C"}""")

    @Test
    fun `everything fits in one page`() {
        assertEquals("""[{"id":"A"},{"id":"B"},{"id":"C"}]""" to -1, AnnotationPages.page(all, 0, 1000))
    }

    @Test
    fun `pages stop at the size and go on from the next offset`() {
        // "[" + 10 + "," + 10 + "]" = 23
        assertEquals("""[{"id":"A"},{"id":"B"}]""" to 2, AnnotationPages.page(all, 0, 23))
        assertEquals("""[{"id":"C"}]""" to -1, AnnotationPages.page(all, 2, 23))
    }

    @Test
    fun `an annotation longer than a page gets one of its own`() {
        assertEquals("""[{"id":"A"}]""" to 1, AnnotationPages.page(all, 0, 5))
    }

    @Test
    fun `none, or an offset past the end, is an empty last page`() {
        assertEquals("[]" to -1, AnnotationPages.page(emptyList(), 0, 100))
        assertEquals("[]" to -1, AnnotationPages.page(all, 7, 100))
    }
}
