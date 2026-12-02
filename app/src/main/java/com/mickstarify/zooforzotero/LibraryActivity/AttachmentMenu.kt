package com.mickstarify.zooforzotero.LibraryActivity

import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentLocalState

/**
 * The actions a long press on an attachment offers: only those that do something for the
 * file as it stands, rather than all of them always ("Download" for a file already here,
 * "Upload changes" with nothing changed). Sync is always there in My Library: it also
 * covers the attachment's annotations.
 */
object AttachmentMenu {
    enum class Action(val label: String) {
        OPEN("Open"),
        /** This attachment alone: its annotations both ways, then its file (LibraryAttachments.syncAttachment). */
        SYNC("Sync"),
        DOWNLOAD("Download"),
        /** Fetches Zotero's version if it moved on since the copy here; else says it hasn't. */
        CHECK_NEWER("Check for a newer version"),
        DOWNLOAD_NEWER("Download the newer version"),
        /** In a conflict: replaces the edits here, after asking (downloadAttachmentOnly). */
        DOWNLOAD_ZOTEROS("Download Zotero's version"),
        UPLOAD("Upload changes"),
        DELETE("Remove from this device"),
        /** Copies of this device's edits that a newer version replaced (KeptCopies). */
        KEPT("Your kept copies"),
    }

    /**
     * The actions for an attachment in [state]. [linkMode] "linked_file" / "linked_url":
     * a file elsewhere or a web page, which can only be opened. [canUpload]: My Library
     * with uploading on; [canCheck]: the server can be asked for Zotero's version (My
     * Library). [hasKept]: copies of edits made here were kept when a newer version
     * replaced them, whatever the file's state now.
     */
    fun actions(
        state: AttachmentLocalState, linkMode: String?, canUpload: Boolean, canCheck: Boolean,
        hasKept: Boolean = false,
    ): List<Action> {
        if (linkMode == "linked_file" || linkMode == "linked_url") return listOf(Action.OPEN)
        val actions = forFile(state, canUpload, canCheck)
        // after Open; a group's can't be synced alone (its edits aren't uploaded)
        return actions.take(1) + listOfNotNull(Action.SYNC.takeIf { canCheck }) + actions.drop(1) +
            listOfNotNull(Action.KEPT.takeIf { hasKept })
    }

    private fun forFile(state: AttachmentLocalState, canUpload: Boolean, canCheck: Boolean): List<Action> =
        when (state) {
            AttachmentLocalState.NOT_DOWNLOADED -> listOf(Action.OPEN, Action.DOWNLOAD)
            AttachmentLocalState.ON_DEVICE ->
                listOfNotNull(Action.OPEN, Action.CHECK_NEWER.takeIf { canCheck }, Action.DELETE)
            AttachmentLocalState.OUTDATED -> listOf(Action.OPEN, Action.DOWNLOAD_NEWER, Action.DELETE)
            AttachmentLocalState.EDITED ->
                listOfNotNull(Action.OPEN, Action.UPLOAD.takeIf { canUpload }, Action.DELETE)
            // the upload would be refused: the file changed in Zotero too
            AttachmentLocalState.CONFLICT -> listOf(Action.OPEN, Action.DOWNLOAD_ZOTEROS, Action.DELETE)
        }
}
