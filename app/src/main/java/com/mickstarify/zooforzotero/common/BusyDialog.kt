package com.mickstarify.zooforzotero.common

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.mickstarify.zooforzotero.R

/**
 * Work the user waits for (a download to open, an upload, a bulk edit), shown in the app's
 * dialog style: a title, what is being done, a progress bar, and Cancel if [onCancel] is
 * given. Not dismissed by a tap beside it or Back: the work ends it ([dismiss]), or Cancel.
 * Replaces android.app.ProgressDialog (deprecated), which the library screen used three
 * of, sharing one field between two.
 *
 * @param leaveLabel the leaving button's label: Cancel, or Hide for work that goes on
 *   without the dialog (an upload)
 */
class BusyDialog(
    context: Context,
    title: String?,
    leaveLabel: String = context.getString(android.R.string.cancel),
    onCancel: (() -> Unit)? = null,
) {
    private val view = LayoutInflater.from(context).inflate(R.layout.dialog_busy, null)
    private val message = view.findViewById<TextView>(R.id.textView_busy_message)
    private val detail = view.findViewById<TextView>(R.id.textView_busy_detail)
    private val bar = view.findViewById<LinearProgressIndicator>(R.id.progress_busy)

    private val dialog: AlertDialog = AlertDialog.Builder(context)
        .setTitle(title)
        .setView(view)
        .setCancelable(false)
        .create()

    init {
        if (onCancel != null) {
            view.findViewById<View>(R.id.dialog_actions).visibility = View.VISIBLE
            DialogActions.leave(view, dialog, leaveLabel, onCancel)
        }
    }

    val isShowing get() = dialog.isShowing

    /** Shows (or updates) [text], with [progress] out of [total] if [total] > 0, else a moving bar. */
    fun show(text: String, progress: Long = 0, total: Long = 0, progressText: String? = null) {
        message.text = text
        if (total > 0) {
            if (bar.isIndeterminate) {
                // a determinate bar can't be set while the indeterminate one shows
                bar.visibility = View.INVISIBLE
                bar.isIndeterminate = false
                bar.visibility = View.VISIBLE
            }
            bar.max = 1000
            bar.setProgressCompat((progress * 1000 / total).toInt().coerceIn(0, 1000), true)
        } else if (!bar.isIndeterminate) {
            bar.visibility = View.INVISIBLE
            bar.isIndeterminate = true
            bar.visibility = View.VISIBLE
        }
        detail.text = progressText
        detail.visibility = if (progressText == null) View.GONE else View.VISIBLE
        if (!dialog.isShowing) dialog.show()
    }

    fun dismiss() = dialog.dismiss()
}
