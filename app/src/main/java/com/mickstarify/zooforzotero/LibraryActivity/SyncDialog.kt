package com.mickstarify.zooforzotero.LibraryActivity

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.common.DialogActions
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.StageState.Phase
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncStage
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncStatus

/**
 * The sync dialog, behind the toolbar's sync button in every state: the edits waiting to go
 * up, the sync stage by stage (SyncDetails), the bulk downloads of attachments while they
 * work (with Stop downloads), and Sync now. Laid out like Manage attachments: a header over
 * each part, Sync now and Close under them (DialogActions).
 *
 * One layout from opening to closing, so a sync started from it plays out in place rather
 * than reshaping the dialog at each step:
 * - it opens once the edits are read, not before they pop in;
 * - the edits stay listed through the sync, their header saying where they are (Waiting to
 *   sync, Sending, Sent); once it ends, those left (if any) replace them;
 * - the sync's lines are there before it begins: before any sync this session, the stages a
 *   sync would have (Next sync), which then fill in (This sync) and stay (Last sync);
 * - Sync now stays, reading "Syncing…" and disabled while a sync runs.
 *
 * @param details what to say of a sync's status
 * @param planned the stages a sync of the open library would have, before any sync
 * @param editCount the number of edits waiting, for the title
 * @param describeEdits the edits waiting, a line per item, given to its argument on the main thread
 * @param syncNow starts a sync of the open library
 * @param stopDownloads stops the bulk downloads
 */
class SyncDialog(
    private val context: Context,
    private val details: (SyncStatus) -> SyncDetails,
    private val planned: () -> SyncStatus,
    private val editCount: () -> Int,
    private val describeEdits: ((List<String>) -> Unit) -> Unit,
    private val syncNow: () -> Unit,
    private val stopDownloads: () -> Unit,
) {
    private var dialog: AlertDialog? = null
    // dismissed before it opened (waiting for the edits)
    private var closed = false
    private lateinit var view: View
    private lateinit var editsHeader: TextView
    private lateinit var editsText: TextView
    private lateinit var syncHeader: TextView
    private lateinit var syncText: TextView
    private lateinit var syncNowButton: Button
    private lateinit var downloadsHeader: View
    private lateinit var downloadsRow: View
    private lateinit var downloadsText: TextView
    private var status: SyncStatus? = null
    // the sync shown before any sync this session
    private var plan: SyncStatus? = null
    // the edits listed: waiting, or being sent and then sent by a sync seen here
    private var edits: List<String> = emptyList()
    // a sync ran while open: the edits listed are its own (their header follows its edits stage)
    private var editsInSync = false

    /**
     * Opens with the sync's [status] and the bulk downloads' progress [downloads] (see
     * showDownloads), once the edits waiting are read.
     */
    fun show(status: SyncStatus?, downloads: String?) {
        this.status = status
        editsInSync = status?.running == true
        if (status == null) plan = planned()
        val builder = AlertDialog.Builder(context)
        view = LayoutInflater.from(builder.context).inflate(R.layout.dialog_sync, null)
        editsHeader = view.findViewById(R.id.textView_sync_edits_header)
        editsText = view.findViewById(R.id.textView_sync_edits)
        syncHeader = view.findViewById(R.id.textView_sync_header)
        syncText = view.findViewById(R.id.textView_sync_stages)
        syncNowButton = view.findViewById(R.id.button_sync_now)
        downloadsHeader = view.findViewById(R.id.textView_downloads_header)
        downloadsRow = view.findViewById(R.id.layout_downloads)
        downloadsText = view.findViewById(R.id.textView_downloads)
        view.findViewById<Button>(R.id.button_stop_downloads).setOnClickListener { stopDownloads() }
        syncNowButton.setOnClickListener {
            syncNow() // its status comes back at once (LibrarySync), drawn by update
            render()
        }
        showDownloads(downloads)
        if (editCount() == 0) open(builder) else describeEdits { lines ->
            edits = lines
            if (!closed) open(builder)
        }
    }

    private fun open(builder: AlertDialog.Builder) {
        val d = builder
            .setTitle(" ")
            .setView(view)
            .setOnDismissListener { dialog = null }
            .create()
        DialogActions.keepButtonsInPlace(d)
        dialog = d
        DialogActions.leave(view, d, "Close")
        render()
        d.show()
    }

    /** A sync's status changed: redrawn; once it ends, the edits are read again. */
    fun update(status: SyncStatus) {
        val ended = this.status?.running == true && !status.running
        if (status.running) editsInSync = true
        this.status = status
        if (dialog == null) return
        render()
        if (ended) describeEdits { left ->
            // those left wait for the next sync; none: the ones sent stay, as sent
            if (left.isNotEmpty()) {
                edits = left
                editsInSync = false
            }
            render()
        }
    }

    /** The bulk downloads' progress ("Downloading 3 of 12"), or null when none are at work. */
    fun showDownloads(status: String?) {
        if (!this::downloadsText.isInitialized) return // not shown yet
        val visibility = if (status == null) View.GONE else View.VISIBLE
        downloadsHeader.visibility = visibility
        downloadsRow.visibility = visibility
        downloadsText.text = status
    }

    fun dismiss() {
        closed = true
        dialog?.dismiss()
    }

    private fun render() {
        val d = dialog ?: return
        val status = status
        val running = status?.running == true
        val shown = details(status ?: plan ?: planned().also { plan = it })
        val count = editCount()
        d.setTitle(
            when {
                running -> shown.title
                count > 0 -> context.resources.getQuantityString(R.plurals.pending_edits, count, count)
                status != null -> shown.title
                else -> shown.planTitle
            }
        )
        val editsVisibility = if (edits.isEmpty()) View.GONE else View.VISIBLE
        editsHeader.visibility = editsVisibility
        editsText.visibility = editsVisibility
        editsHeader.text = editsHeader(status?.stages?.get(SyncStage.EDITS)?.phase?.takeIf { editsInSync })
        editsText.text = editLines(edits)
        syncHeader.text = when {
            running -> THIS_SYNC
            status != null -> LAST_SYNC
            else -> NEXT_SYNC
        }
        syncText.text = if (status != null) shown.message else shown.plan
        syncNowButton.isEnabled = !running
        syncNowButton.text = if (running) context.getString(R.string.syncing) else SYNC_NOW
    }

    companion object {
        // lines of edits shown; a bulk edit can make thousands
        const val MAX_EDIT_LINES = 100

        private const val SYNC_NOW = "Sync now"
        private const val NEXT_SYNC = "Next sync"
        private const val THIS_SYNC = "This sync"
        private const val LAST_SYNC = "Last sync"

        /** The [edits] waiting, a line per item, at most MAX_EDIT_LINES. */
        fun editLines(edits: List<String>): String {
            val shown = edits.take(MAX_EDIT_LINES).joinToString("\n") { "• $it" }
            val more = edits.size - MAX_EDIT_LINES
            return if (more > 0) "$shown\n…and %,d more items.".format(more) else shown
        }

        /** The edits' header, by the edits stage of the sync sending them ([phase]; null: none yet). */
        fun editsHeader(phase: Phase?): String = when (phase) {
            Phase.RUNNING -> "Sending"
            Phase.DONE -> "Sent"
            Phase.FAILED -> "Not sent"
            else -> "Waiting to sync"
        }
    }
}
