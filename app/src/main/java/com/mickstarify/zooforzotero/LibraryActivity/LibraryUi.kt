package com.mickstarify.zooforzotero.LibraryActivity

import android.content.Intent
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncStatus
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Collection
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item

/**
 * What the library screen's logic (sync, attachments, edits, lists) asks of the screen:
 * messages, progress and redraws. Kept to these calls so that the parts behind the screen
 * don't depend on the activity or on each other. Call on the main thread.
 */
interface LibraryUi {
    // messages
    /**
     * A short message (a snackbar) answering what the user just did, with [action] as its
     * button if given (Undo, Download again): shown at once where they are, over the item
     * dialog if it's open. For what the user should know but needn't answer: questions and
     * failures that need reading are dialogs (confirm, createErrorAlert).
     */
    fun notify(message: String, action: NoticeAction? = null)

    /**
     * A short message from work in the background (a sync's result, downloads done): shown
     * only over the library itself, never over a dialog; it waits for one to close, and
     * goes if it's no longer news by then.
     */
    fun report(message: String)
    fun createErrorAlert(title: String, message: String, onClick: () -> Unit)
    /** Asks [title]: [action] does [onConfirm]; Cancel does nothing (ConfirmDialog). */
    fun confirm(title: String, message: String, action: String, onConfirm: () -> Unit)
    fun showLoadingAlertDialog(message: String)
    fun hideLoadingAlertDialog()
    /**
     * Starts [intent] from the screen; [onNoApp] if no app takes it. The screen may start
     * it later (queued while the app is in the background), so a caller's own try/catch
     * wouldn't see that.
     */
    fun startActivity(intent: Intent, onNoApp: () -> Unit = {})

    // attachment progress
    fun updateAttachmentDownloadProgress(progress: Long, total: Long)
    fun finishDownloadingAttachment()
    fun attachmentDownloadError(message: String = "")
    fun startUploadingAttachmentProgress(attachment: Item, position: Int, total: Int)
    fun stopUploadingAttachmentProgress()

    // syncing
    /** The library is open: the list in place of the loading screen. */
    fun showLibraryList()
    /** What a sync does now (SyncStatus); also its last state, once it ended. */
    fun showSyncStatus(status: SyncStatus)

    // what the screen shows
    fun receiveCollections(collections: List<Collection>)
    fun setCollection(collectionName: String)
    fun redisplayItems()
    /** The open item's dialog draws its item again, in place (a note added or deleted). */
    fun refreshItemView()
    /** [item] changed on this device (a tag edit): redraws its dialog and lists that depend on it. */
    fun showEditedItem(item: Item)
    /**
     * Items changed on this device in bulk (a tag on the selection): redraws lists that
     * depend on them; any list if [collectionsChanged] (it may be the collection, or Unfiled).
     */
    fun showEditedItems(collectionsChanged: Boolean = false)
    fun showGroups()
    fun showPendingEdits(count: Int)
    fun showAttachmentStates(onDevice: Set<String>, edited: Set<String>)
    fun finishLibrary()
}
