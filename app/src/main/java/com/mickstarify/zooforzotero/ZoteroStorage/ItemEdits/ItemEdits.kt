package com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * What a metadata edit made on this device does. Stored by name (PendingItemEdit.kind), so
 * kinds can be added but not renamed. A kind this version doesn't know (written by a newer
 * one) is left alone: kept, not applied, not uploaded.
 */
enum class ItemEditKind {
    ADD_TAG,
    REMOVE_TAG,

    /** Sets a field of the item's data ("title", "date", ...); "" clears it. */
    SET_FIELD,

    /**
     * Creates a child note: the edit's item is the note itself, under a key made on this
     * device ([ItemEdits.newItemKey]); name is the parent's key, value the note's HTML.
     */
    CREATE_NOTE,

    /** Puts the item in a collection; name is the collection's key. Top-level items only. */
    ADD_TO_COLLECTION,

    /** Takes the item out of a collection (name: its key); the item itself stays. */
    REMOVE_FROM_COLLECTION,

    /**
     * Moves the item to Zotero's trash ("deleted": 1), as Zotero's own clients delete:
     * it can be restored from there. Name unused. Cancels a pending [RESTORE_FROM_TRASH].
     */
    MOVE_TO_TRASH,

    /** Takes the item out of the trash ("deleted": 0). Cancels a pending [MOVE_TO_TRASH]. */
    RESTORE_FROM_TRASH,
}

/**
 * One metadata edit made on this device that Zotero doesn't have yet. Edits are kept as
 * operations, not as a copy of the item: at upload they are replayed, in order, onto the
 * item as Zotero has it then (see [ItemEdits.buildPatch]), so changes made elsewhere in the
 * meantime survive, and what this device doesn't store (a tag's type, automatic or manual)
 * is kept as Zotero has it.
 *
 * @param name the tag, the field's name, a new note's parent, or a collection's key
 * @param value a field's new value, or a new note's HTML
 * @param oldValue a field's value before this device first changed it; a different value
 *   in Zotero at upload means it was changed elsewhere too (a conflict)
 * @param id the PendingItemEdit row; 0 for an edit not stored yet
 */
data class ItemEdit(
    val kind: ItemEditKind,
    val name: String,
    val value: String? = null,
    val oldValue: String? = null,
    val id: Long = 0,
)

object ItemEdits {
    /** Zotero's limit for a tag. */
    const val MAX_TAG_LENGTH = 255

    /** A tag as entered, trimmed; null if it can't be a tag (blank, too long). */
    fun cleanTag(input: String): String? {
        val tag = input.trim()
        return if (tag.isEmpty() || tag.length > MAX_TAG_LENGTH) null else tag
    }

    /**
     * How storing [edit] changes an item's [pending] edits: rows to delete, an edit to
     * insert, or neither. [tags], [fields] and [collections] are the item as this device
     * shows it (pending edits applied). Opposite edits cancel out (add a tag, then remove
     * it: nothing to upload), and editing a field again replaces the earlier edit but keeps
     * its oldValue. With [fold] false (the item's edits are being uploaded) nothing is
     * deleted: the edit is appended, and replaying in order still gives the right result.
     * [trashed]: the item is in the trash as this device shows it.
     */
    fun record(
        pending: List<ItemEdit>,
        edit: ItemEdit,
        tags: List<String>,
        fields: Map<String, String>,
        fold: Boolean = true,
        collections: List<String> = emptyList(),
        trashed: Boolean = false,
    ): Recording = when (edit.kind) {
        ItemEditKind.MOVE_TO_TRASH ->
            recordMembership(pending, edit, ItemEditKind.RESTORE_FROM_TRASH, trashed, true, fold)
        ItemEditKind.RESTORE_FROM_TRASH ->
            recordMembership(pending, edit, ItemEditKind.MOVE_TO_TRASH, trashed, false, fold)
        ItemEditKind.ADD_TAG -> recordMembership(pending, edit, ItemEditKind.REMOVE_TAG, edit.name in tags, true, fold)
        ItemEditKind.REMOVE_TAG -> recordMembership(pending, edit, ItemEditKind.ADD_TAG, edit.name in tags, false, fold)
        ItemEditKind.ADD_TO_COLLECTION ->
            recordMembership(pending, edit, ItemEditKind.REMOVE_FROM_COLLECTION, edit.name in collections, true, fold)
        ItemEditKind.REMOVE_FROM_COLLECTION ->
            recordMembership(pending, edit, ItemEditKind.ADD_TO_COLLECTION, edit.name in collections, false, fold)
        ItemEditKind.CREATE_NOTE -> Recording(insert = edit)
        ItemEditKind.SET_FIELD -> {
            val current = fields[edit.name] ?: ""
            val value = edit.value ?: ""
            val earlier = pending.filter { it.kind == ItemEditKind.SET_FIELD && it.name == edit.name }
            val base = earlier.firstOrNull()?.oldValue ?: current
            val replaced = if (fold) earlier.map { it.id } else emptyList()
            when {
                value == current -> Recording.NONE
                value == base && fold -> Recording(delete = replaced) // back to Zotero's
                else -> Recording(delete = replaced, insert = edit.copy(value = value, oldValue = base))
            }
        }
    }

    /** An add or remove of a tag or collection, or into or out of the trash: nothing if it is so already, else it cancels its [opposite]. */
    private fun recordMembership(
        pending: List<ItemEdit>, edit: ItemEdit, opposite: ItemEditKind, isMember: Boolean, adding: Boolean, fold: Boolean,
    ): Recording {
        val undone = pending.lastOrNull { it.kind == opposite && it.name == edit.name }
        return when {
            isMember == adding -> Recording.NONE // already so
            undone != null && fold -> Recording(delete = listOf(undone.id))
            else -> Recording(insert = edit)
        }
    }

    data class Recording(val delete: List<Long> = emptyList(), val insert: ItemEdit? = null) {
        companion object {
            val NONE = Recording()
        }
    }

    /** [tags] with [edits] applied in order. Applying them twice changes nothing more. */
    fun applyToTags(tags: List<String>, edits: List<ItemEdit>): List<String> {
        val result = tags.toMutableList()
        for (edit in edits) when (edit.kind) {
            ItemEditKind.ADD_TAG -> if (edit.name !in result) result.add(edit.name)
            ItemEditKind.REMOVE_TAG -> result.removeAll { it == edit.name }
            else -> {}
        }
        return result
    }

    /** [collections] (keys) with [edits] applied in order. Applying them twice changes nothing more. */
    fun applyToCollections(collections: List<String>, edits: List<ItemEdit>): List<String> {
        val result = collections.toMutableList()
        for (edit in edits) when (edit.kind) {
            ItemEditKind.ADD_TO_COLLECTION -> if (edit.name !in result) result.add(edit.name)
            ItemEditKind.REMOVE_FROM_COLLECTION -> result.removeAll { it == edit.name }
            else -> {}
        }
        return result
    }

    /**
     * Whether [edit] is one the app makes only to notes (their text, the trash), so that it
     * shows on the note's parent item.
     */
    fun isNoteEdit(edit: ItemEdit): Boolean = when (edit.kind) {
        ItemEditKind.SET_FIELD -> edit.name == "note"
        ItemEditKind.MOVE_TO_TRASH, ItemEditKind.RESTORE_FROM_TRASH -> true
        else -> false
    }

    /** Whether [edits] leave the item in the trash (true), out of it (false), or say nothing of it (null). */
    fun trashed(edits: List<ItemEdit>): Boolean? =
        edits.lastOrNull { it.kind == ItemEditKind.MOVE_TO_TRASH || it.kind == ItemEditKind.RESTORE_FROM_TRASH }
            ?.let { it.kind == ItemEditKind.MOVE_TO_TRASH }

    /** [fields] with [edits] applied in order; a field set to "" is left out (blank isn't stored). */
    fun applyToFields(fields: Map<String, String>, edits: List<ItemEdit>): Map<String, String> {
        val result = fields.toMutableMap()
        for (edit in edits) if (edit.kind == ItemEditKind.SET_FIELD) {
            val value = edit.value ?: ""
            if (value.isEmpty()) result.remove(edit.name) else result[edit.name] = value
        }
        return result
    }

    /**
     * The PATCH that brings the item as Zotero has it ([serverData], the "data" object of
     * GET /items/{key}) up to date with [edits]: only the changed top-level properties.
     * "tags" and "collections" are sent whole (Zotero replaces the arrays); tags Zotero has
     * keep their type. A field changed in Zotero since this device's edit (neither its oldValue nor
     * its new value) is a conflict and left out of the patch.
     */
    fun buildPatch(serverData: JsonObject, edits: List<ItemEdit>): Patch {
        val body = JsonObject()
        val conflicts = ArrayList<ItemEdit>()

        if (edits.any { it.kind == ItemEditKind.ADD_TAG || it.kind == ItemEditKind.REMOVE_TAG }) {
            val serverTags = serverData.getAsJsonArray("tags")?.mapNotNull { it as? JsonObject } ?: emptyList()
            val tags = serverTags.map { it.deepCopy() }.toMutableList()
            for (edit in edits) when (edit.kind) {
                ItemEditKind.ADD_TAG ->
                    if (tags.none { tagName(it) == edit.name }) tags.add(JsonObject().apply { addProperty("tag", edit.name) })
                ItemEditKind.REMOVE_TAG -> tags.removeAll { tagName(it) == edit.name }
                else -> {}
            }
            if (tags != serverTags) body.add("tags", JsonArray().apply { tags.forEach { add(it) } })
        }

        if (edits.any { it.kind == ItemEditKind.ADD_TO_COLLECTION || it.kind == ItemEditKind.REMOVE_FROM_COLLECTION }) {
            val serverCollections = serverData.getAsJsonArray("collections")
                ?.mapNotNull { it.takeUnless { e -> e.isJsonNull }?.asString } ?: emptyList()
            val collections = applyToCollections(serverCollections, edits)
            if (collections != serverCollections) {
                body.add("collections", JsonArray().apply { collections.forEach { add(it) } })
            }
        }

        // a number, as Zotero gives it ("deleted": 1, or no property when not in the trash)
        trashed(edits)?.let { wanted ->
            val inTrash = serverData.get("deleted")?.takeUnless { it.isJsonNull }?.asString.let { it == "1" || it == "true" }
            if (wanted != inTrash) body.addProperty("deleted", if (wanted) 1 else 0)
        }

        for (edit in edits.filter { it.kind == ItemEditKind.SET_FIELD }.groupBy { it.name }.map { it.value.last() }) {
            val server = serverData.get(edit.name)?.takeUnless { it.isJsonNull }?.asString ?: ""
            val value = edit.value ?: ""
            when (server) {
                value -> {} // Zotero has it already
                edit.oldValue ?: "" -> body.addProperty(edit.name, value)
                else -> conflicts.add(edit)
            }
        }
        return Patch(body, conflicts)
    }

    /** The characters of a Zotero object key: digits and capitals without 0, 1 and O. */
    private const val KEY_CHARS = "23456789ABCDEFGHIJKLMNPQRSTUVWXYZ"

    /**
     * A key for an item made on this device, as Zotero's own clients make them: eight
     * random [KEY_CHARS]. Zotero takes it as the item's key, so an upload that is retried
     * can't create the item twice.
     */
    fun newItemKey(random: kotlin.random.Random = kotlin.random.Random.Default): String =
        String(CharArray(8) { KEY_CHARS[random.nextInt(KEY_CHARS.length)] })

    /**
     * A note typed as plain text, as the HTML Zotero stores notes in: a paragraph for each
     * run of lines between blank lines, its lines kept apart by line breaks. Null if blank.
     */
    fun noteHtml(text: String): String? {
        val paragraphs = text.trim().split(Regex("\\n\\s*\\n"))
            .map { it.trim() }.filter { it.isNotEmpty() }
        if (paragraphs.isEmpty()) return null
        return paragraphs.joinToString("") { p ->
            "<p>" + p.lines().joinToString("<br>") { escapeHtml(it.trim()) } + "</p>"
        }
    }

    private fun escapeHtml(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Zotero 6+ wraps a note in this; kept when the note is edited here. */
    private val NOTE_WRAPPER = Regex("^<div data-schema-version=\"\\d+\">(.*)</div>$", RegexOption.DOT_MATCHES_ALL)

    /** Any tag but <p>, </p> and <br>. */
    private val OTHER_TAG = Regex("<(?!/?p>|br\\s*/?>)")

    private val ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")

    /**
     * [html], a note as Zotero stores it, as the plain text [noteHtml] makes it from, if
     * it is only paragraphs and line breaks: what the app can edit without losing anything.
     * Null if it holds more (headings, bold, lists, links, images, citations), which an
     * edit as plain text would throw away.
     */
    fun noteText(html: String): String? {
        val body = html.trim().let { NOTE_WRAPPER.find(it)?.groupValues?.get(1) ?: it }
        if (OTHER_TAG.containsMatchIn(body)) return null
        var unknownEntity = false
        val text = body
            .replace(Regex("\\s+"), " ") // as HTML shows it: a line break in the source is a space
            .replace(Regex("<br\\s*/?>"), "\n")
            .replace(Regex("</?p>"), "\n\n")
            .replace(Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")) { m ->
                val name = m.groupValues[1]
                when {
                    name.startsWith("#x") -> codePoint(name.drop(2).toIntOrNull(16))
                    name.startsWith("#") -> codePoint(name.drop(1).toIntOrNull())
                    else -> ENTITIES[name]
                } ?: run { unknownEntity = true; m.value }
            }
        if (unknownEntity) return null
        return text.lines().joinToString("\n") { it.trim() }
            .replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun codePoint(n: Int?): String? =
        n?.let { runCatching { String(Character.toChars(it)) }.getOrNull() }

    /**
     * The note [html] with its text replaced by [text] (typed as plain text, see [noteText]),
     * in the same wrapper; null if [text] is blank.
     */
    fun editedNoteHtml(html: String, text: String): String? {
        val body = noteHtml(text) ?: return null
        val original = html.trim()
        if (!NOTE_WRAPPER.matches(original)) return body
        return original.substringBefore('>') + ">" + body + "</div>"
    }

    /** What creates a [ItemEditKind.CREATE_NOTE] edit's note in Zotero (POST <prefix>/items). */
    fun newNoteJson(noteKey: String, edit: ItemEdit): JsonObject = JsonObject().apply {
        addProperty("key", noteKey)
        addProperty("version", 0) // create, never overwrite
        addProperty("itemType", "note")
        addProperty("parentItem", edit.name)
        addProperty("note", edit.value ?: "")
        add("tags", JsonArray())
        add("collections", JsonArray())
        add("relations", JsonObject())
    }

    private fun tagName(tag: JsonObject): String? = tag.get("tag")?.takeUnless { it.isJsonNull }?.asString

    /** [body] empty: nothing to send. [conflicts] stay pending. */
    data class Patch(val body: JsonObject, val conflicts: List<ItemEdit>)
}
