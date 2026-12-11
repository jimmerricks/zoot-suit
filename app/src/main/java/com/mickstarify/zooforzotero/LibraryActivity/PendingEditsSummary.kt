package com.mickstarify.zooforzotero.LibraryActivity

import com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits.ItemEdit
import com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits.ItemEditKind

/** An attachment whose file was edited here: its title, and the key of the item it belongs to. */
data class EditedFile(val title: String, val parentKey: String?)

/**
 * "N edits to sync" spelled out, for the dialog behind that button: a line per item with
 * what changed on this device, a new note under the item it belongs to, an edited file
 * under its parent item.
 */
object PendingEditsSummary {
    /**
     * @param itemEdits pending metadata edits by item key (a new note's key for CREATE_NOTE)
     * @param titleOf an item's title by key; null if it isn't in the library
     * @param annotations annotations made, edited or removed in the reader
     * @param collectionName a collection's name by key; null if it's gone
     * @param shownAs the key an item's edits are listed under (a note's parent, ItemEditStore.shownAs)
     */
    fun lines(
        itemEdits: Map<String, List<ItemEdit>>,
        editedFiles: List<EditedFile>,
        titleOf: (String) -> String?,
        collectionName: (String) -> String?,
        annotations: Int = 0,
        shownAs: (String, List<ItemEdit>) -> String = { key, _ -> key },
    ): List<String> {
        val changes = LinkedHashMap<String, MutableList<String>>()
        fun add(key: String, change: String) = changes.getOrPut(key) { mutableListOf() }.add(change)
        fun collection(key: String) = collectionName(key)?.let { "“$it”" } ?: "a collection"

        for ((item, edits) in itemEdits) {
            // a note's edits are listed under its item, saying they are the note's
            val key = shownAs(item, edits)
            val note = if (key != item) "note " else ""
            for (edit in edits) {
                when (edit.kind) {
                    ItemEditKind.ADD_TAG -> add(key, "tag “${edit.name}” added")
                    ItemEditKind.REMOVE_TAG -> add(key, "tag “${edit.name}” removed")
                    // a note's text is its "note" field
                    ItemEditKind.SET_FIELD -> add(key, if (edit.name == "note") "note edited" else "${edit.name} changed")
                    ItemEditKind.CREATE_NOTE -> add(edit.name, "new note") // under the note's parent
                    ItemEditKind.ADD_TO_COLLECTION -> add(key, "added to ${collection(edit.name)}")
                    ItemEditKind.REMOVE_FROM_COLLECTION -> add(key, "removed from ${collection(edit.name)}")
                    ItemEditKind.MOVE_TO_TRASH -> add(key, "${note}moved to the trash")
                    ItemEditKind.RESTORE_FROM_TRASH -> add(key, "${note}restored from the trash")
                }
            }
        }
        val standalone = mutableListOf<String>()
        for (file in editedFiles) {
            val change = "file “${file.title}” edited"
            if (file.parentKey != null) add(file.parentKey, change) else standalone += "${file.title}: file edited"
        }
        return changes.map { (key, list) ->
            "${titleOf(key)?.ifBlank { null } ?: "Untitled"}: ${list.joinToString(", ")}"
        } + standalone + listOfNotNull(annotations.takeIf { it > 0 }?.let {
            if (it == 1) "1 annotation changed in the reader" else "$it annotations changed in the reader"
        })
    }
}
