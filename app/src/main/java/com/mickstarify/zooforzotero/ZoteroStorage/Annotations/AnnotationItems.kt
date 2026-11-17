package com.mickstarify.zooforzotero.ZoteroStorage.Annotations

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Annotations in Zotero's form (an item's "data" object: annotationType,
 * annotationPosition as a JSON string, tags as {tag, type}) and in zotero/reader's (the
 * form Zoot Suit Riot hands over: type, position as an object, tags as {name}). Checked
 * against annotations made through the API on the scratch account (2026-11-17).
 */
object AnnotationItems {
    /** Reader field to Zotero field, for the strings copied as they are. */
    private val STRINGS = listOf(
        "type" to "annotationType",
        "color" to "annotationColor",
        "sortIndex" to "annotationSortIndex",
        "pageLabel" to "annotationPageLabel",
        "text" to "annotationText",
        "comment" to "annotationComment",
    )

    /** The types whose text is the document's (Zotero refuses annotationText on the others). */
    private val WITH_TEXT = setOf("highlight", "underline")

    /** Not compared or sent as changes: the item's identity and Zotero's bookkeeping. */
    private val BOOKKEEPING = setOf("key", "version", "dateModified")

    private val KEY = Regex("^[23456789ABCDEFGHIJKLMNPQRSTUVWXYZ]{8}$")

    /** Whether [id] can be a Zotero item key (the reader makes its ids as Zotero does). */
    fun isKey(id: String?) = id != null && KEY.matches(id)

    /**
     * [data] as the reader takes it; null if its position can't be read. [readOnly] for
     * a library this device can't upload to; one imported from the file is read-only too.
     */
    fun toReader(data: JsonObject, readOnly: Boolean): JsonObject? {
        val position = string(data, "annotationPosition")
            ?.let { runCatching { JsonParser.parseString(it) }.getOrNull() }
            ?.takeIf { it.isJsonObject } ?: return null
        return JsonObject().apply {
            addProperty("id", string(data, "key"))
            for ((reader, zotero) in STRINGS) string(data, zotero)?.let { addProperty(reader, it) }
            add("position", position)
            add("tags", JsonArray().apply {
                tags(data).forEach { add(JsonObject().apply { addProperty("name", it.first) }) }
            })
            addProperty("dateCreated", string(data, "dateAdded") ?: "")
            addProperty("dateModified", string(data, "dateModified") ?: "")
            addProperty("authorName", string(data, "annotationAuthorName") ?: "")
            if (readOnly || data.get("annotationIsExternal")?.takeIf { it.isJsonPrimitive }?.asBoolean == true) {
                addProperty("readOnly", true)
            }
        }
    }

    /**
     * The reader's [annotation] (of the attachment [parentKey]) as Zotero's data object:
     * [previous] (Zotero's form as stored, null for a new one) with the reader's fields
     * put in, so what the reader doesn't know (relations, a tag's type, the author's
     * name in a group) is kept.
     */
    fun fromReader(annotation: JsonObject, parentKey: String, previous: JsonObject?): JsonObject {
        val data = previous?.deepCopy() ?: JsonObject().apply {
            addProperty("itemType", "annotation")
            addProperty("parentItem", parentKey)
            add("tags", JsonArray())
            add("relations", JsonObject())
        }
        data.addProperty("key", string(annotation, "id"))
        val type = string(annotation, "type") ?: string(data, "annotationType")
        for ((reader, zotero) in STRINGS) {
            if (reader == "text" && type !in WITH_TEXT) continue
            val value = annotation.get(reader)
            if (value != null && value.isJsonPrimitive) data.addProperty(zotero, value.asString)
        }
        annotation.get("position")?.takeIf { it.isJsonObject }?.let { position ->
            // Zotero's string may be spaced differently: replaced only if the position moved
            val stored = string(data, "annotationPosition")?.let { runCatching { JsonParser.parseString(it) }.getOrNull() }
            if (stored != position) data.addProperty("annotationPosition", position.toString())
        }
        annotation.getAsJsonArray("tags")?.let { readerTags ->
            val types = tags(data).toMap()
            data.add("tags", JsonArray().apply {
                for (tag in readerTags) {
                    val name = (if (tag.isJsonObject) string(tag.asJsonObject, "name") else tag.asString) ?: continue
                    add(JsonObject().apply {
                        addProperty("tag", name)
                        types[name]?.let { addProperty("type", it) }
                    })
                }
            })
        }
        if (previous == null) zoteroDate(string(annotation, "dateCreated"))?.let { data.addProperty("dateAdded", it) }
        zoteroDate(string(annotation, "dateModified"))?.let { data.addProperty("dateModified", it) }
        return data
    }

    /**
     * What an upload sends: [data]'s properties that differ from [base] (all of them for
     * a new annotation, [base] null), bookkeeping left out; a property gone from [data]
     * is sent as "". Empty if nothing changed.
     */
    fun changes(base: JsonObject?, data: JsonObject): JsonObject {
        val body = JsonObject()
        for ((name, value) in data.entrySet()) {
            if (name in BOOKKEEPING) continue
            if (base == null || base.get(name) != value) body.add(name, value)
        }
        if (base != null) for (name in base.keySet()) {
            if (name !in BOOKKEEPING && !data.has(name)) body.addProperty(name, "")
        }
        return body
    }

    /**
     * [server], Zotero's new copy, with this device's changes ([local] against [base], the
     * copy they were made on) put in. A property changed on both sides goes to the side
     * whose dateModified is later, as Zotero's own clients settle it.
     */
    fun merge(base: JsonObject, local: JsonObject, server: JsonObject): JsonObject {
        val result = server.deepCopy()
        val localNewer = (string(local, "dateModified") ?: "") > (string(server, "dateModified") ?: "")
        var kept = false
        for (name in local.keySet() + base.keySet()) {
            if (name in BOOKKEEPING) continue
            val mine = local.get(name)
            if (mine == base.get(name)) continue // not changed here
            if (server.get(name) != base.get(name) && !localNewer) continue // Zotero's change wins
            if (mine == null) result.remove(name) else result.add(name, mine.deepCopy())
            kept = true
        }
        if (kept) local.get("dateModified")?.let { result.add("dateModified", it) }
        return result
    }

    /** A reader date ("2026-11-16T23:13:49.035Z") as Zotero writes them, without milliseconds. */
    fun zoteroDate(date: String?): String? =
        date?.takeIf { it.isNotBlank() }?.replace(Regex("\\.\\d+Z$"), "Z")

    /** [data]'s tags: name and type (null: manual, as Zotero leaves it out). */
    private fun tags(data: JsonObject): List<Pair<String, Int?>> =
        data.getAsJsonArray("tags")?.mapNotNull { it as? JsonObject }?.mapNotNull { tag ->
            string(tag, "tag")?.let { it to tag.get("type")?.takeIf { t -> t.isJsonPrimitive }?.asInt }
        } ?: emptyList()

    private fun string(o: JsonObject, name: String): String? =
        o.get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asString
}
