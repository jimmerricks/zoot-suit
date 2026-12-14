package com.mickstarify.zooforzotero.LibraryActivity

import android.util.Log
import com.mickstarify.zooforzotero.ZoteroAPI.Model.Note
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationStore
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationUploader
import com.mickstarify.zooforzotero.ZoteroStorage.Database.GroupInfo
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ItemTag
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ZoteroDatabase
import com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits.ItemEdit
import com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits.ItemEditKind
import com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits.ItemEditStore
import com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits.ItemEditUploader
import com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits.ItemEdits
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "LibraryItemEdits"

/**
 * The library screen's edits of item metadata: tags, collections and notes (new, edited
 * or moved to the trash), recorded on the device at once and uploaded with the next sync
 * ([sendItemEdits]). My Library only.
 *
 * @param api the API client, built on first use (see LibraryComponents)
 * @param invalidateList the list's database queries must be run again (an edit changed
 *   what they find)
 * @param refreshPendingEdits works out again what waits to sync, then calls its argument
 * @param selectedItem the item open in the item view, if any
 */
class LibraryItemEdits(
    private val ui: LibraryUi,
    private val library: OpenLibrary,
    private val api: () -> ZoteroAPI,
    private val zoteroDatabase: ZoteroDatabase,
    private val itemEdits: ItemEditStore,
    private val annotations: AnnotationStore,
    private val invalidateList: () -> Unit,
    private val refreshPendingEdits: (onDone: () -> Unit) -> Unit,
    private val selectedItem: () -> Item?,
) {
    private val state get() = library.state
    private val zoteroDB get() = library.db

    /**
     * Whether the open library is My Library, where edits are made: those in groups aren't
     * uploaded (upstream behaviour), so they aren't offered there. Says so, as "[what] only
     * in My Library", for a call that got through anyway.
     */
    private fun inMyLibrary(what: String): Boolean {
        if (!state.isUsingGroup()) return true
        ui.notify("$what only in My Library, not in groups.")
        return false
    }

    /**
     * Adds ([add]) or removes [tag] on [item], on this device at once; Zotero gets it with
     * the next sync (refreshLibrary), offline or not. My Library only, like notes.
     */
    fun editTag(item: Item, tag: String, add: Boolean) {
        if (!inMyLibrary("Tags can be edited")) return
        val edit = ItemEdit(if (add) ItemEditKind.ADD_TAG else ItemEditKind.REMOVE_TAG, tag)
        Single.fromCallable { itemEdits.record(GroupInfo.NO_GROUP_ID, item, edit) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ changed ->
                if (!changed) return@subscribe
                invalidateList() // its search holds the item's tags
                // after the count, so the dialog says whether edits are waiting
                refreshPendingEdits { ui.showEditedItem(item) }
                // a removal is one tap on the tag's ✕, easily missed: it can be put back
                if (!add) ui.notify("Removed the tag \u201c$tag\u201d.", NoticeAction("Undo") { editTag(item, tag, add = true) })
            }, { e ->
                Log.e("zotero", "editing a tag of ${item.itemKey} failed: $e")
                ui.createErrorAlert("Couldn't change the tag", "Details: ${e.message ?: e}") {}
            })
    }

    /**
     * Puts the tags [add] on each of the items [keys] (the list's selection) and takes
     * [remove] off them, on this device at once and in one go; Zotero gets it with the next
     * sync, like one item's.
     */
    fun editTags(keys: List<String>, add: List<String>, remove: List<String>) {
        if (!inMyLibrary("Tags can be edited")) return
        val edits = add.map { ItemEdit(ItemEditKind.ADD_TAG, it) } + remove.map { ItemEdit(ItemEditKind.REMOVE_TAG, it) }
        recordInBulk(edits, "Changing the tags of ${items(keys.size)}…", { keys }) { changed ->
            bulkTagMessage(changed, keys.size)
        }
    }

    /**
     * Puts the items [keys] (the list's selection) in each of the collections [add] and
     * takes them out of each of [remove] (collection keys; [names] by key, for the message),
     * on this device at once and in one go, like tags. Only top-level items can be in
     * collections, so attachments and notes among them are left out.
     */
    fun editCollections(keys: List<String>, add: List<String>, remove: List<String>, names: Map<String, String>) {
        if (!inMyLibrary("Collections can be changed")) return
        val edits = add.map { ItemEdit(ItemEditKind.ADD_TO_COLLECTION, it) } +
                remove.map { ItemEdit(ItemEditKind.REMOVE_FROM_COLLECTION, it) }
        var topLevel = keys.size
        val keysToEdit = { topLevelOf(keys).also { topLevel = it.size } }
        recordInBulk(edits, "Changing the collections of ${items(keys.size)}…", keysToEdit) { changed ->
            bulkCollectionsMessage(changed, names, topLevel, keys.size)
        }
    }

    /** Those of [keys] that are top-level items (not attachments or notes), still there. Blocking. */
    private fun topLevelOf(keys: List<String>): List<String> {
        val parents = zoteroDatabase.parentsOf(keys)
        return keys.filter { parents[it] == null && it in parents }
    }

    /**
     * The collections the top-level items among [keys] are in, by key, each with how many
     * of them; and how many top-level items there are. On the main thread.
     */
    fun collectionsOf(keys: List<String>, onResult: (topLevel: Int, counts: Map<String, Int>) -> Unit) {
        Single.fromCallable { topLevelOf(keys).let { it.size to zoteroDatabase.collectionCountsOf(it) } }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ (topLevel, counts) -> onResult(topLevel, counts) }) { e ->
                Log.e("zotero", "reading the collections of ${keys.size} items failed: $e")
                onResult(keys.size, emptyMap())
            }
    }

    /**
     * Records [edits] for the items [keys] reads (off the main thread), with [progress]
     * showing meanwhile; then says [message] of what each edit changed, and redraws: the
     * lists, and the open item if it was among those changed.
     */
    private fun recordInBulk(
        edits: List<ItemEdit>,
        progress: String,
        keys: () -> List<String>,
        message: (Map<ItemEdit, List<String>>) -> String,
    ) {
        ui.showLoadingAlertDialog(progress)
        Single.fromCallable { itemEdits.recordAll(GroupInfo.NO_GROUP_ID, keys(), edits) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ changed ->
                ui.hideLoadingAlertDialog()
                ui.notify(message(changed))
                if (changed.values.all { it.isEmpty() }) return@subscribe
                invalidateList()
                val collections = edits.any {
                    it.kind == ItemEditKind.ADD_TO_COLLECTION || it.kind == ItemEditKind.REMOVE_FROM_COLLECTION
                }
                val open = selectedItem()?.takeIf { item -> changed.values.any { item.itemKey in it } }
                refreshPendingEdits {
                    ui.showEditedItems(collectionsChanged = collections)
                    open?.let { reloadTagsAndCollections(it) }
                }
            }, { e ->
                ui.hideLoadingAlertDialog()
                Log.e("zotero", "recording ${edits.size} edits in bulk failed: $e")
                ui.createErrorAlert("Couldn't make the change", "Nothing was changed.\n\nDetails: ${e.message ?: e}") {}
            })
    }

    /**
     * Reads [item]'s tags and collections again from the database, which a bulk edit
     * changes without touching the item in memory, and redraws the open item with them.
     */
    private fun reloadTagsAndCollections(item: Item) {
        val key = item.itemKey
        Single.fromCallable {
            zoteroDatabase.tagCountsOf(listOf(key)).map { it.first } to
                    zoteroDatabase.collectionCountsOf(listOf(key)).keys.toList()
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ (tags, collections) ->
                item.tags = tags.map { ItemTag(key, it) }
                item.collections = collections
                ui.refreshItemView()
            }, { e -> Log.e("zotero", "reading $key's tags and collections again failed: $e") })
    }

    private fun items(n: Int) = if (n == 1) "1 item" else "%,d items".format(n)

    /**
     * What a collections change did, from the keys each edit [changed] among the [topLevel]
     * items of the [selected]: "Added 3 items to “a”. Removed 2 items from “b”.", or that
     * nothing needed changing; and that attachments and notes were left out, if any were.
     */
    private fun bulkCollectionsMessage(changed: Map<ItemEdit, List<String>>, names: Map<String, String>, topLevel: Int, selected: Int): String {
        val skipped = (selected - topLevel).takeIf { it > 0 }
            ?.let { " ${items(it)} left out: attachments and notes go with their parent." } ?: ""
        val done = changed.filterValues { it.isNotEmpty() }
        if (done.isEmpty()) {
            return (if (topLevel == 1) "The item's collections were as chosen already." else "The items' collections were as chosen already.") + skipped
        }
        val lines = done.map { (edit, keys) ->
            val name = names[edit.name] ?: edit.name
            if (edit.kind == ItemEditKind.ADD_TO_COLLECTION) "Added ${items(keys.size)} to \u201c$name\u201d."
            else "Removed ${items(keys.size)} from \u201c$name\u201d."
        }
        return lines.take(3).joinToString(" ") +
                (if (lines.size > 3) " ${lines.size - 3} more collections changed." else "") + skipped
    }

    /**
     * What a tag change did, from the keys each edit [changed] among [selected] items:
     * "Added “a” to 3 items. Removed “b” from 12 items.", or that nothing needed changing.
     */
    private fun bulkTagMessage(changed: Map<ItemEdit, List<String>>, selected: Int): String {
        val done = changed.filterValues { it.isNotEmpty() }
        if (done.isEmpty()) return if (selected == 1) "The item's tags were as chosen already." else "The items' tags were as chosen already."
        val lines = done.map { (edit, keys) ->
            if (edit.kind == ItemEditKind.ADD_TAG) "Added \u201c${edit.name}\u201d to ${items(keys.size)}."
            else "Removed \u201c${edit.name}\u201d from ${items(keys.size)}."
        }
        return lines.take(3).joinToString(" ") + if (lines.size > 3) " ${lines.size - 3} more tags changed." else ""
    }

    /** The tags on the items [keys], each with how many of them carry it, on the main thread. */
    fun tagsOf(keys: List<String>, onResult: (List<Pair<String, Int>>) -> Unit) {
        Single.fromCallable { zoteroDatabase.tagCountsOf(keys) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(onResult) { e ->
                Log.e("zotero", "reading the tags of ${keys.size} items failed: $e")
                onResult(emptyList())
            }
    }

    /**
     * Adds a note with [text] (plain text, as typed) to [item], on this device at once;
     * Zotero gets it with the next sync, like a tag. My Library only.
     */
    fun addNote(item: Item, text: String) {
        if (!inMyLibrary("Notes can be added")) return
        val html = ItemEdits.noteHtml(text) ?: run {
            ui.notify("The note is empty, so it wasn't added.")
            return
        }
        addNoteHtml(item, html)
    }

    /** Adds a note of [html] to [item] (addNote; a dropped new note's Undo). */
    private fun addNoteHtml(item: Item, html: String) {
        Single.fromCallable { itemEdits.createNote(GroupInfo.NO_GROUP_ID, item, html) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ _ ->
                invalidateList() // "Has notes" and searching notes read the database
                refreshPendingEdits { ui.showEditedItem(item) }
            }, { e ->
                Log.e("zotero", "adding a note to ${item.itemKey} failed: $e")
                ui.createErrorAlert("Couldn't add the note", "Details: ${e.message ?: e}") {}
            })
    }

    /**
     * Sends My Library's metadata edits and the reader's annotation changes, if there are
     * any, and says what went wrong: part of a sync's first stage (LibrarySync's
     * SyncUpload). Returns once they're sent, or failed.
     */
    suspend fun sendItemEdits() {
        val (result, annotationResult) = try {
            withContext(Dispatchers.IO) {
                val items = if (itemEdits.pending(GroupInfo.NO_GROUP_ID).isEmpty()) ItemEditUploader.Result()
                else ItemEditUploader(api(), itemEdits).uploadAll()
                val notes = if (items.offline || annotations.countPending(GroupInfo.NO_GROUP_ID) == 0) AnnotationUploader.Result()
                else AnnotationUploader(api(), annotations).uploadAll()
                items to notes
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("zotero", "uploading item edits failed: $e")
            return
        }
        // offline is said once by the sync that follows
        val problems = listOfNotNull(
            itemEditProblems(result).takeIf { result.hasProblems },
            annotationResult.problems(),
        )
        if (problems.isNotEmpty()) {
            ui.createErrorAlert("Some edits weren't synced", problems.joinToString("\n\n")) {}
        }
        refreshPendingEdits {}
    }

    private fun itemEditProblems(result: ItemEditUploader.Result): String = listOfNotNull(
        result.gone.takeIf { it > 0 }?.let {
            if (it == 1) "1 edited item was deleted in Zotero; its edits were dropped."
            else "$it edited items were deleted in Zotero; their edits were dropped."
        },
        result.orphanedNotes.takeIf { it > 0 }?.let {
            if (it == 1) "The item of 1 new note was deleted in Zotero; the note was dropped."
            else "The items of $it new notes were deleted in Zotero; the notes were dropped."
        },
        result.missingCollections.takeIf { it > 0 }?.let {
            if (it == 1) "1 item was to go in a collection that was deleted in Zotero; that change was dropped."
            else "$it items were to go in collections that were deleted in Zotero; those changes were dropped."
        },
        result.conflicts.takeIf { it > 0 }?.let {
            "$it item${if (it == 1) "" else "s"} had a field changed here and in Zotero; " +
                "that change stays on this device."
        },
        result.failures.takeIf { it.isNotEmpty() }?.let { failures ->
            "${failures.size} item${if (failures.size == 1) "" else "s"} couldn't be updated; " +
                "the edits stay on this device and are tried again at the next sync.\n\n" +
                "Details: ${failures.first().message ?: failures.first()}"
        },
    ).joinToString("\n\n")

    /**
     * Saves [note] (an edited copy) on this device at once; Zotero gets it with the next
     * sync, like a tag. If the note changed in Zotero meanwhile, the sync keeps the edit
     * here and says so (a conflict), rather than overwrite either.
     */
    fun modifyNote(note: Note) {
        if (!inMyLibrary("Notes can be edited")) return
        changeNote(
            newNote = { itemEdits.editNewNote(GroupInfo.NO_GROUP_ID, note.key, note.note) },
            synced = { itemEdits.recordField(GroupInfo.NO_GROUP_ID, note.key, "note", note.note) },
        ) { _ -> showSavedNote(note) }
    }

    /**
     * [note] (an edited copy) is saved: the open item's note gets its text. Only then: a
     * change that failed to save showed as if saved until the item was opened again.
     */
    private fun showSavedNote(note: Note) {
        selectedItem()?.notes?.find { it.key == note.key }?.note = note.note
        ui.refreshItemView()
    }

    /**
     * Moves [note] to the trash, as Zotero's own apps delete: here at once, in Zotero with
     * the next sync; Undo takes it back out. A note made here and not synced yet is
     * dropped instead (Zotero never had it), and Undo adds it again.
     */
    fun trashNote(note: Note) {
        if (!inMyLibrary("Notes can be deleted")) return
        val parent = selectedItem()?.takeIf { item -> item.notes.any { it.key == note.key } }
        changeNote(
            newNote = { itemEdits.deleteNewNote(GroupInfo.NO_GROUP_ID, note.key) },
            synced = { itemEdits.setTrashed(GroupInfo.NO_GROUP_ID, note.key, true) },
        ) { wasNew ->
            parent?.notes?.removeAll { it.key == note.key }
            ui.refreshItemView()
            if (wasNew) {
                ui.notify("Note deleted.", parent?.let { NoticeAction("Undo") { addNoteHtml(it, note.note) } })
            } else {
                ui.notify("Note moved to the trash.", NoticeAction("Undo") { restoreNote(note, parent) })
            }
        }
    }

    /** Takes [note] back out of the trash (trashNote's Undo), into [parent]'s notes if it's open. */
    private fun restoreNote(note: Note, parent: Item?) {
        changeNote(newNote = { ItemEditStore.NewNoteChange.NOT_NEW },
            synced = { itemEdits.setTrashed(GroupInfo.NO_GROUP_ID, note.key, false) }) { _ ->
            if (parent != null && parent.notes.none { it.key == note.key }) parent.notes.add(note)
            ui.refreshItemView()
        }
    }

    /**
     * Changes a note on this device, off the main thread: [newNote] if it was made here and
     * Zotero doesn't have it yet, else [synced], an edit that goes up with the next sync
     * (false: it changed nothing). Then, on the main thread, redraws and calls [onDone] with
     * whether it was a new note; nothing if nothing changed.
     */
    private fun changeNote(
        newNote: () -> ItemEditStore.NewNoteChange,
        synced: () -> Boolean,
        onDone: (wasNew: Boolean) -> Unit,
    ) {
        Single.fromCallable {
            when (newNote()) {
                ItemEditStore.NewNoteChange.DONE -> NoteChange.NEW
                ItemEditStore.NewNoteChange.UPLOADING -> NoteChange.UPLOADING
                ItemEditStore.NewNoteChange.NOT_NEW -> if (synced()) NoteChange.SYNCED else NoteChange.NONE
            }
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ change ->
                when (change) {
                    NoteChange.NONE -> {}
                    NoteChange.UPLOADING -> ui.notify("The note is being synced. Try again in a moment.")
                    else -> {
                        invalidateList() // "Has notes" and searching notes read the database
                        refreshPendingEdits { ui.refreshItemView() }
                        onDone(change == NoteChange.NEW)
                    }
                }
            }, { e ->
                Log.e("zotero", "changing a note failed: $e")
                ui.createErrorAlert("Couldn't change the note", "Details: ${e.message ?: e}") {}
            })
    }

    private enum class NoteChange { NEW, SYNCED, NONE, UPLOADING }
}
