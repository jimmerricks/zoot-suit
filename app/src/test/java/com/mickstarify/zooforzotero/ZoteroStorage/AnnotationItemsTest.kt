package com.mickstarify.zooforzotero.ZoteroStorage

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationItemsTest {
    private fun json(s: String): JsonObject = Gson().fromJson(s, JsonObject::class.java)

    // as the API returned it on the scratch account
    private val highlight = json("""{"key":"3GCHQZ3V","version":22633,"parentItem":"BZG866IK","itemType":"annotation",
        "annotationType":"highlight","annotationText":"Fixture","annotationComment":"a comment",
        "annotationColor":"#ffd400","annotationPageLabel":"1","annotationSortIndex":"00000|000070|00082",
        "annotationPosition":"{\"pageIndex\": 0, \"rects\": [[20, 96, 80, 114]]}",
        "tags":[{"tag":"fixture-annotation"},{"tag":"auto","type":1}],"relations":{},
        "dateAdded":"2026-11-17T10:45:25Z","dateModified":"2026-11-17T10:45:25Z"}""")

    @Test
    fun `Zotero's annotation in the reader's form`() {
        val a = AnnotationItems.toReader(highlight, readOnly = false)!!
        assertEquals("3GCHQZ3V", a.get("id").asString)
        assertEquals("highlight", a.get("type").asString)
        assertEquals("Fixture", a.get("text").asString)
        assertEquals("00000|000070|00082", a.get("sortIndex").asString)
        assertEquals(0, a.getAsJsonObject("position").get("pageIndex").asInt)
        assertEquals("fixture-annotation", a.getAsJsonArray("tags")[0].asJsonObject.get("name").asString)
        assertEquals("2026-11-17T10:45:25Z", a.get("dateCreated").asString)
        assertFalse(a.has("readOnly"))
    }

    @Test
    fun `read-only for a group, or when imported from the file`() {
        assertTrue(AnnotationItems.toReader(highlight, readOnly = true)!!.get("readOnly").asBoolean)
        val external = highlight.deepCopy().apply { addProperty("annotationIsExternal", true) }
        assertTrue(AnnotationItems.toReader(external, readOnly = false)!!.get("readOnly").asBoolean)
    }

    @Test
    fun `an unreadable position is left out`() {
        val broken = highlight.deepCopy().apply { addProperty("annotationPosition", "{nope") }
        assertNull(AnnotationItems.toReader(broken, readOnly = false))
    }

    @Test
    fun `round trip changes nothing`() {
        val reader = AnnotationItems.toReader(highlight, readOnly = false)!!
        val back = AnnotationItems.fromReader(reader, "BZG866IK", highlight)
        assertEquals(highlight, back)
        assertEquals(0, AnnotationItems.changes(highlight, back).size())
    }

    @Test
    fun `an edit keeps what the reader doesn't know, and changes only what it changed`() {
        val reader = AnnotationItems.toReader(highlight, readOnly = false)!!.apply {
            addProperty("comment", "new comment")
            addProperty("color", "#ff6666")
            addProperty("dateModified", "2026-11-18T08:00:00.123Z")
        }
        val back = AnnotationItems.fromReader(reader, "BZG866IK", highlight)
        assertEquals(1, back.getAsJsonArray("tags")[1].asJsonObject.get("type").asInt) // tag type kept
        assertEquals("2026-11-18T08:00:00Z", back.get("dateModified").asString)
        val changes = AnnotationItems.changes(highlight, back)
        assertEquals(setOf("annotationComment", "annotationColor"), changes.keySet())
    }

    @Test
    fun `a new sticky note as Zotero takes it`() {
        val reader = json("""{"id":"ABCD2345","type":"note","color":"#2ea8e5","sortIndex":"00000|000000|00020",
            "pageLabel":"1","position":{"pageIndex":0,"rects":[[250,160,272,182]]},"text":"","comment":"hello",
            "tags":[],"dateCreated":"2026-11-17T10:00:00.000Z","dateModified":"2026-11-17T10:00:00.000Z","authorName":""}""")
        val data = AnnotationItems.fromReader(reader, "BZG866IK", null)
        assertEquals("annotation", data.get("itemType").asString)
        assertEquals("BZG866IK", data.get("parentItem").asString)
        assertEquals("note", data.get("annotationType").asString)
        assertFalse(data.has("annotationText")) // Zotero refuses text on a note
        assertEquals("""{"pageIndex":0,"rects":[[250,160,272,182]]}""", data.get("annotationPosition").asString)
        assertEquals("2026-11-17T10:00:00Z", data.get("dateAdded").asString)
        val changes = AnnotationItems.changes(null, data)
        assertFalse(changes.has("key"))
        assertTrue(changes.has("parentItem"))
    }

    @Test
    fun `merge keeps changes from both sides`() {
        val local = highlight.deepCopy().apply {
            addProperty("annotationComment", "mine"); addProperty("dateModified", "2026-11-18T00:00:00Z")
        }
        val server = highlight.deepCopy().apply {
            addProperty("annotationColor", "#5fb236"); addProperty("dateModified", "2026-11-19T00:00:00Z")
        }
        val merged = AnnotationItems.merge(highlight, local, server)
        assertEquals("mine", merged.get("annotationComment").asString)
        assertEquals("#5fb236", merged.get("annotationColor").asString)
    }

    @Test
    fun `the same property changed on both sides goes to the later one`() {
        val local = highlight.deepCopy().apply {
            addProperty("annotationComment", "mine"); addProperty("dateModified", "2026-11-18T00:00:00Z")
        }
        val laterServer = highlight.deepCopy().apply {
            addProperty("annotationComment", "theirs"); addProperty("dateModified", "2026-11-19T00:00:00Z")
        }
        assertEquals("theirs", AnnotationItems.merge(highlight, local, laterServer).get("annotationComment").asString)
        val earlierServer = laterServer.deepCopy().apply { addProperty("dateModified", "2026-11-17T12:00:00Z") }
        val merged = AnnotationItems.merge(highlight, local, earlierServer)
        assertEquals("mine", merged.get("annotationComment").asString)
        assertEquals("2026-11-18T00:00:00Z", merged.get("dateModified").asString)
    }

    @Test
    fun `keys as Zotero makes them`() {
        assertTrue(AnnotationItems.isKey("3GCHQZ3V"))
        assertFalse(AnnotationItems.isKey("3gchqz3v"))
        assertFalse(AnnotationItems.isKey("0GCHQZ3V"))
        assertFalse(AnnotationItems.isKey("../x"))
        assertFalse(AnnotationItems.isKey(null))
    }
}
