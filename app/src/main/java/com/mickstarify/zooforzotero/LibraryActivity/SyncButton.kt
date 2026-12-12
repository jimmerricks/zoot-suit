package com.mickstarify.zooforzotero.LibraryActivity

import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.view.animation.Animation
import android.view.animation.LinearInterpolator
import android.view.animation.RotateAnimation
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncStatus

/**
 * The library screen's sync button, always first in the toolbar so it never moves, and the
 * sync dialog behind it. One icon shows the whole round: still (with a dot while edits
 * wait), following the list while it's pulled down to sync, turning while a sync or bulk
 * downloads run. A tap opens the sync dialog (SyncDialog) in every state.
 *
 * Fed by the screen's observers (showPendingEdits, showSyncStatus, showDownloads) and the
 * list's pull (showPull, endPull); the activity hands it the menu item as the menu is
 * prepared ([prepare]) and closes its dialog with it ([dismissDialog]). It also keeps the
 * display on while a sync runs.
 */
class SyncButton(
    private val activity: AppCompatActivity,
    private val viewModel: LibraryViewModel,
) {
    private var pendingEdits = 0

    // "Syncing n%" while a sync runs (the turning icon's tooltip), else null; in place of the edit count
    private var syncLabel: String? = null
    // "Downloading 3 of 12" while bulk downloads work, else null: the icon turns for them too
    private var downloadLabel: String? = null
    private val busyLabel get() = syncLabel ?: downloadLabel

    private var icon: View? = null

    // How far the list is pulled down to sync (1 = far enough), null when it isn't: the
    // sync icon shows the pull, so one icon shows it from the pull to the sync's end. A
    // pull far enough asks for the sync before it ends (LibraryListFragment), and the sync's
    // status comes back at once, so the icon goes from the pull straight to turning.
    private var pull: Float? = null

    // open while the user reads it; redrawn as the sync goes on
    private var dialog: SyncDialog? = null

    /** Edits waiting to go up: the icon has a dot; the dialog lists them. */
    fun showPendingEdits(count: Int) {
        if (count == pendingEdits) return
        pendingEdits = count
        redraw()
    }

    fun showSyncStatus(status: SyncStatus?) {
        val label = status?.takeIf { it.running }?.let { running ->
            running.percent()?.let { activity.getString(R.string.syncing_progress, it) }
                ?: activity.getString(R.string.syncing)
        }
        if ((label == null) != (syncLabel == null)) {
            // The display stays on while a sync runs: once it sleeps, Doze cuts the
            // network off within minutes and a first sync of a large library stops.
            if (label != null) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            val wasTurning = busyLabel != null
            syncLabel = label
            if (wasTurning != (busyLabel != null)) redraw() else relabel()
        } else if (label != syncLabel) {
            // only the count: rebuilding the menu for each page would close it while open
            syncLabel = label
            relabel()
        }
        if (status != null) dialog?.update(status)
    }

    /**
     * The bulk downloads' progress, or null when none are at work: the icon turns while
     * they work, their progress its tooltip unless a sync runs; the dialog shows it with
     * Stop downloads.
     */
    fun showDownloads(status: String?) {
        dialog?.showDownloads(status)
        if (status == downloadLabel) return
        val wasTurning = busyLabel != null
        downloadLabel = status
        if (wasTurning != (busyLabel != null)) redraw() else relabel()
    }

    /** The list is pulled [fraction] of the way to a sync (PullToSyncLayout). */
    fun showPull(fraction: Float) {
        if (busyLabel != null || fraction <= 0f) return // already turning
        val starting = pull == null
        pull = fraction
        if (starting) redraw() else icon?.let { turnWithPull(it, fraction) }
    }

    /** The pull ended (after the sync it asked for, if any, has started). */
    fun endPull() {
        if (pull == null) return
        pull = null
        redraw()
    }

    // the menu item the icon is in, from the last prepare; null while the menu shown has
    // no sync button (selection mode: detach)
    private var item: MenuItem? = null
    // whether a menu has been prepared since the button was let go of: a state change
    // then waits for the next prepare instead of rebuilding a menu that has no button
    private var detached = false

    /**
     * Puts the icon for the present state in place. In the menu item it is in, not by
     * rebuilding the menu: a rebuild at each sync's start and end also closed the toolbar's
     * search field while it was being typed in, and other menus open meanwhile.
     */
    private fun redraw() {
        if (detached) return
        item?.let { prepare(it) } ?: activity.invalidateOptionsMenu()
    }

    /**
     * The menu shown has no sync button (selection mode). Its icon goes with the old menu,
     * but a turning icon (a sync, bulk downloads) would still be drawn where it was: a view
     * removed mid-animation is drawn by its parent until the animation ends, and this one
     * never ends. So it is stopped here, and the button keeps its state for the next
     * [prepare] without touching the menu meanwhile.
     */
    fun detach() {
        icon?.clearAnimation()
        icon = null
        item = null
        detached = true
    }

    /** Puts the icon for the present state into the menu's [item] (onPrepareOptionsMenu). */
    fun prepare(item: MenuItem) {
        this.item = item
        detached = false
        val turning = busyLabel != null
        val pulled = pull?.takeIf { !turning }
        item.title = busyLabel ?: activity.getString(R.string.sync)
        // A view removed mid-animation is drawn by its parent until the animation ends,
        // which this one never does: stop the old icon before the menu drops it.
        icon?.clearAnimation()
        icon = when {
            turning -> turningIcon()
            pulled != null -> pullIcon(pulled)
            else -> stillIcon()
        }
        item.actionView = icon
    }

    /** Closes the dialog: its window would leak with the activity (rotation). */
    fun dismissDialog() {
        dialog?.dismiss()
    }

    // the turning icon's words changed, not whether it turns
    private fun relabel() {
        val label = busyLabel ?: return
        icon?.let { label(it, label) }
    }

    private fun inflate(): View = activity.layoutInflater.inflate(R.layout.sync_status_action, null)

    /** The still icon, turned and faded in as far as the list is pulled. */
    private fun pullIcon(fraction: Float): View = inflate().apply {
        label(this, activity.getString(R.string.pull_to_sync))
        turnWithPull(this, fraction)
    }

    /** The button while nothing runs: the icon, still, with a dot while edits wait. */
    private fun stillIcon(): View = inflate().apply {
        this as ImageView
        if (pendingEdits > 0) setImageResource(R.drawable.sync_with_edits_24)
        label(this, if (pendingEdits > 0)
            activity.resources.getQuantityString(R.plurals.pending_edits, pendingEdits, pendingEdits)
        else activity.getString(R.string.sync))
    }

    // anticlockwise like the turning icon, three quarters of a turn on the way; far enough
    // it snaps to a whole turn, the angle the turning icon then starts from
    private fun turnWithPull(icon: View, fraction: Float) {
        icon.rotation = if (fraction >= 1f) -360f else -270f * fraction
        icon.alpha = 0.4f + 0.6f * fraction.coerceAtMost(1f)
    }

    /** The button while a sync or bulk downloads run: the icon turning. */
    private fun turningIcon(): View = inflate().apply {
        label(this, busyLabel ?: activity.getString(R.string.syncing))
        // anticlockwise, the way the icon's arrows point
        startAnimation(RotateAnimation(
            0f, -360f, Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f
        ).apply {
            duration = 1200
            repeatCount = Animation.INFINITE
            interpolator = LinearInterpolator()
        })
    }

    // an action view shows no title: the label goes to TalkBack. A tap opens the sync
    // dialog (edits waiting, last sync, what runs, Sync now) in every state; a pull of the
    // list syncs at once.
    private fun label(icon: View, label: String?) {
        icon.contentDescription = label
        icon.setOnClickListener { showDialog() }
    }

    /** The sync dialog (SyncDialog): the button tapped. */
    private fun showDialog() {
        dialog?.dismiss()
        dialog = SyncDialog(
            activity,
            details = viewModel::syncDetails,
            planned = viewModel::plannedSyncStatus,
            editCount = { pendingEdits },
            describeEdits = { onResult ->
                viewModel.describePendingEdits { if (!activity.isFinishing && !activity.isDestroyed) onResult(it) }
            },
            syncNow = viewModel::requestLibraryRefresh,
            stopDownloads = viewModel::stopDownloads,
        ).apply { show(viewModel.syncStatus.value, viewModel.downloadProgress.value) }
    }
}
