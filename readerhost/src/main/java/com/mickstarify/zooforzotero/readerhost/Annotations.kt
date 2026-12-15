package com.mickstarify.zooforzotero.readerhost

import org.json.JSONArray
import org.json.JSONObject

/**
 * Annotations as the reader hands them over (`onSaveAnnotations`) and takes them back
 * (`createView({ annotations })`): JSON objects with id, type, color, sortIndex,
 * pageLabel, position (an object), text, comment, tags, dateCreated, dateModified,
 * authorName. Zotero's item form (annotationType, annotationPosition as a string, …) is
 * a translation done where they are stored, not here.
 */
interface AnnotationStore {
    fun all(): List<JSONObject>
    fun get(id: String): JSONObject?
    fun save(annotations: List<JSONObject>)
    fun delete(ids: List<String>)
}

/**
 * Annotations kept beyond the screen (the app's database), written through as they are
 * made. [readOnly]: shown, not changeable (the screen hides the tools). A write that
 * fails keeps the change in the store and calls [onWriteFailed] on the main thread.
 */
interface KeptAnnotationStore : AnnotationStore {
    val readOnly: Boolean
    var onWriteFailed: () -> Unit
}

/** For documents whose annotations aren't kept: they live as long as the screen. */
class MemoryAnnotationStore : AnnotationStore {
    private val byId = LinkedHashMap<String, JSONObject>()

    override fun all() = byId.values.toList()
    override fun get(id: String) = byId[id]
    override fun save(annotations: List<JSONObject>) {
        for (a in annotations) byId[a.getString("id")] = a
    }
    override fun delete(ids: List<String>) {
        for (id in ids) byId.remove(id)
    }
}

object Annotations {
    /** Zotero's annotation colours (reader `ANNOTATION_COLORS`), in its order. */
    val COLORS = listOf(
        "Yellow" to "#ffd400",
        "Red" to "#ff6666",
        "Green" to "#5fb236",
        "Blue" to "#2ea8e5",
        "Purple" to "#a28ae5",
        "Magenta" to "#e56eee",
        "Orange" to "#f19837",
        "Gray" to "#aaaaaa",
    )

    fun colorName(hex: String?): String =
        COLORS.firstOrNull { it.second.equals(hex, ignoreCase = true) }?.first ?: (hex ?: "")

    /** In document order, as Zotero sorts them: sortIndex is a zero-padded string. */
    fun sorted(annotations: List<JSONObject>) = annotations.sortedBy { it.optString("sortIndex") }

    fun typeLabel(type: String) = when (type) {
        "highlight" -> "Highlight"
        "underline" -> "Underline"
        "note" -> "Note"
        "text" -> "Text"
        "image" -> "Image"
        "ink" -> "Ink"
        else -> type
    }

    /** "p. 12 · Highlight · Yellow" (no page part for EPUB and snapshots). */
    fun heading(a: JSONObject): String = listOfNotNull(
        a.optString("pageLabel").takeIf { it.isNotEmpty() }?.let { "p. $it" },
        typeLabel(a.optString("type")),
        colorName(a.optString("color").takeIf { it.isNotEmpty() }).takeIf { it.isNotEmpty() },
    ).joinToString(" · ")

    /**
     * The reader's annotation fields (reader/src/common/types.ts, Annotation); the reader
     * also sends working flags of its own (e.g. onlyTextOrComment), which aren't kept.
     */
    val FIELDS = listOf(
        "id", "type", "color", "sortIndex", "pageLabel", "position", "text", "comment", "tags",
        "dateCreated", "dateModified", "authorName", "isAuthorNameAuthoritative", "readOnly",
    )

    /** A note never edited since it was made (the Note tool just placed it), still empty */
    fun isNewNote(a: JSONObject) = a.optString("type") == "note"
        && a.optString("comment").isEmpty()
        && a.optString("dateCreated").let { it.isNotEmpty() && it == a.optString("dateModified") }

    fun clean(a: JSONObject) = JSONObject().apply {
        for (key in FIELDS) if (a.has(key)) put(key, a.get(key))
    }

    fun array(annotations: List<JSONObject>) = JSONArray().apply { annotations.forEach { put(it) } }

    /**
     * [annotations] as JSON arrays, in order, each at most [maxChars] characters long
     * unless a single annotation is longer (it gets an array of its own).
     */
    fun jsonChunks(annotations: List<JSONObject>, maxChars: Int): List<String> {
        val chunks = ArrayList<String>()
        val chunk = StringBuilder()
        for (a in annotations) {
            val json = a.toString()
            // +2: the comma before it and the closing bracket
            if (chunk.isNotEmpty() && chunk.length + json.length + 2 > maxChars) {
                chunks += chunk.append(']').toString()
                chunk.setLength(0)
            }
            chunk.append(if (chunk.isEmpty()) '[' else ',').append(json)
        }
        if (chunk.isNotEmpty()) chunks += chunk.append(']').toString()
        return chunks
    }

    fun list(array: JSONArray?): List<JSONObject> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}
