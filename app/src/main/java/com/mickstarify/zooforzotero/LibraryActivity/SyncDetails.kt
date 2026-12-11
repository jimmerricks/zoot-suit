package com.mickstarify.zooforzotero.LibraryActivity

import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.StageState
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.StageState.Phase
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncStage
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncStatus

/**
 * What the sync dialog says of a sync: a line per stage of the sync, what comes after it
 * and when the library last finished one. Redrawn as the sync goes on. Before a sync, its
 * [plan] has the same lines without their state, so the dialog's text keeps its lines as
 * the sync starts and ends.
 *
 * @param libraryName "My Library" or a group's name, by library id
 * @param lastSynced when the library last finished a sync, in ms; 0 for never
 * @param formatTime a date and time as the device shows them
 */
class SyncDetails(
    private val status: SyncStatus,
    private val libraryName: (Int) -> String,
    private val lastSynced: Long,
    private val formatTime: (Long) -> String,
) {
    val title: String
        get() {
            val name = libraryName(status.groupID)
            return when {
                status.running && status.firstSync -> "Downloading $name"
                status.running -> "Syncing $name"
                status.stages.values.any { it.phase == Phase.FAILED } -> "Sync of $name incomplete"
                else -> "Sync of $name finished"
            }
        }

    /** The title before the sync begins (its [plan]). */
    val planTitle: String get() = "Sync ${libraryName(status.groupID)}"

    val message: String
        get() = (status.ordered().map { (stage, state) -> "${label(stage)}: ${describe(stage, state)}" } +
                "" + after(status.running)).joinToString("\n")

    /** The sync's stages, not yet begun: a line per stage (its label), then the same lines after them as [message]. */
    val plan: String
        get() = (status.ordered().map { (stage, _) -> label(stage) } + "" + after(true)).joinToString("\n")

    // what follows the stages: the library queued next, a first sync's note while it runs
    // ([running]), the last finished sync
    private fun after(running: Boolean): List<String> = listOfNotNull(
        status.queued?.let { "Next: ${libraryName(it)}" },
        if (running && status.firstSync) {
            "You can use the library meanwhile. Filters, attachment icons and note search fill in " +
                    "as attachments and notes arrive."
        } else null,
        lastSyncedLine(lastSynced, formatTime),
    )

    private fun label(stage: SyncStage) = when (stage) {
        SyncStage.EDITS -> "Your edits"
        SyncStage.ITEMS -> if (status.firstSync) "Items" else "Changed items"
        SyncStage.CHILDREN -> "Attachments and notes"
        SyncStage.COLLECTIONS -> "Collections"
        SyncStage.TRASH -> "Trash"
        SyncStage.ANNOTATIONS -> "Annotations"
        SyncStage.DELETIONS -> "Deletions in Zotero"
    }

    private fun describe(stage: SyncStage, state: StageState): String = when (state.phase) {
        Phase.WAITING -> "waiting"
        Phase.RUNNING -> when {
            stage == SyncStage.EDITS -> "sending…"
            state.total > 0 -> "%,d of %,d".format(minOf(state.done, state.total), state.total)
            else -> "in progress…"
        }
        Phase.DONE -> when {
            stage == SyncStage.EDITS -> "sent"
            state.done > 0 -> "done, %,d received".format(state.done)
            else -> "done"
        }
        Phase.UP_TO_DATE -> "up to date"
        Phase.FAILED -> "failed (${state.error ?: "unknown error"})"
    }

    companion object {
        /** When a library last finished a sync ([lastSynced] in ms, 0 for never). */
        fun lastSyncedLine(lastSynced: Long, formatTime: (Long) -> String) =
            if (lastSynced > 0) "Last finished sync: ${formatTime(lastSynced)}" else "Not synced before"
    }
}
