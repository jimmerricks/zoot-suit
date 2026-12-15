package com.mickstarify.zooforzotero.readerhost

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationsTest {
    // As the reader saved it on the API 34 emulator (2026-11-16), plus its working flag
    private val saved = JSONObject(
        """{"type":"highlight","sortIndex":"00000|001781|00624","pageLabel":"1",
        "position":{"pageIndex":0,"rects":[[141.638,159.386,172.016,167.16]]},"text":"standard",
        "color":"#5fb236","comment":"","tags":[],"id":"NH5ZXRTC",
        "dateCreated":"2026-11-16T23:13:49.035Z","dateModified":"2026-11-16T23:13:49.035Z",
        "authorName":"","onlyTextOrComment":true}"""
    )

    @Test
    fun cleanKeepsZoteroFieldsOnly() {
        val clean = Annotations.clean(saved)
        assertFalse(clean.has("onlyTextOrComment"))
        assertEquals("NH5ZXRTC", clean.getString("id"))
        assertEquals(0, clean.getJSONObject("position").getInt("pageIndex"))
        assertTrue(clean.has("tags"))
    }

    @Test
    fun headingNamesPageTypeAndColour() {
        assertEquals("p. 1 · Highlight · Green", Annotations.heading(saved))
        val epub = JSONObject().put("type", "underline").put("pageLabel", "").put("color", "#123456")
        assertEquals("Underline · #123456", Annotations.heading(epub))
    }

    @Test
    fun sortedInDocumentOrder() {
        val a = JSONObject().put("id", "A").put("sortIndex", "00001|000010|00100")
        val b = JSONObject().put("id", "B").put("sortIndex", "00000|000500|00050")
        val c = JSONObject().put("id", "C").put("sortIndex", "00000|000020|00700")
        assertEquals(listOf("C", "B", "A"), Annotations.sorted(listOf(a, b, c)).map { it.getString("id") })
    }

    @Test
    fun memoryStoreReplacesAndDeletes() {
        val store = MemoryAnnotationStore()
        store.save(listOf(saved))
        store.save(listOf(JSONObject(saved.toString()).put("color", "#2ea8e5")))
        assertEquals(1, store.all().size)
        assertEquals("#2ea8e5", store.get("NH5ZXRTC")!!.getString("color"))
        store.delete(listOf("NH5ZXRTC"))
        assertTrue(store.all().isEmpty())
    }

    // As the reader saved a note placed with the Note tool on API 34 (2026-11-18)
    @Test
    fun newNoteIsAnEmptyNoteNeverEdited() {
        val placed = JSONObject(
            """{"id":"H88EPJXM","type":"note","color":"#ffd400","comment":"",
            "dateCreated":"2026-11-18T22:02:24.498Z","dateModified":"2026-11-18T22:02:24.498Z"}"""
        )
        assertTrue(Annotations.isNewNote(placed))
        assertFalse(Annotations.isNewNote(JSONObject(placed.toString()).put("comment", "text")))
        assertFalse(Annotations.isNewNote(JSONObject(placed.toString()).put("dateModified", "2026-11-18T22:03:00.000Z")))
        assertFalse(Annotations.isNewNote(saved))
    }

    @Test
    fun jsonChunksStayUnderTheLimitAndKeepOrder() {
        val annotations = (1..10).map { JSONObject().put("id", "A$it").put("text", "x".repeat(40)) }
        val one = annotations[0].toString().length
        val chunks = Annotations.jsonChunks(annotations, maxChars = 3 * one + 4)
        assertEquals(listOf(3, 3, 3, 1), chunks.map { org.json.JSONArray(it).length() })
        assertTrue(chunks.all { it.length <= 3 * one + 4 })
        assertEquals(annotations.map { it.getString("id") },
            chunks.flatMap { c -> Annotations.list(org.json.JSONArray(c)).map { it.getString("id") } })
    }

    @Test
    fun jsonChunksGiveAnOversizedAnnotationItsOwnArray() {
        val big = JSONObject().put("id", "BIG").put("text", "x".repeat(500))
        val small = JSONObject().put("id", "S")
        val chunks = Annotations.jsonChunks(listOf(small, big, small), maxChars = 100)
        assertEquals(3, chunks.size)
        assertEquals("BIG", org.json.JSONArray(chunks[1]).getJSONObject(0).getString("id"))
        assertEquals(emptyList<String>(), Annotations.jsonChunks(emptyList(), 100))
    }
}
