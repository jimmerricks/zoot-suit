package com.mickstarify.zooforzotero.common

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.mickstarify.zooforzotero.R

/**
 * A question with its answers as buttons under it, as in Manage attachments: the main
 * answer filled, an [other] one outlined, and Cancel (DialogActions: on one line if they
 * fit). The app's questions and messages all take this form, so their buttons are where
 * every other dialog's are: what acts on the right, what leaves on the left.
 * Each answer is a label and what it does; the dialog closes as it acts.
 */
object ConfirmDialog {
    /**
     * Asks [title]: [main] acts, [other] another way; [leave] ("Cancel") does [onLeave],
     * also when the dialog is cancelled otherwise (Back, a tap beside it).
     */
    fun show(
        context: Context,
        title: String,
        message: CharSequence,
        main: Pair<String, () -> Unit>?,
        other: Pair<String, () -> Unit>? = null,
        leave: String = "Cancel",
        onLeave: () -> Unit = {},
    ): AlertDialog {
        val builder = AlertDialog.Builder(context)
        val view = LayoutInflater.from(builder.context).inflate(R.layout.dialog_confirm, null)
        view.findViewById<TextView>(R.id.textView_confirm_message).text = message
        val dialog = builder
            .setTitle(title)
            .setView(view)
            .create()
        DialogActions.leave(view, dialog, leave, onLeave)
        dialog.setOnCancelListener { onLeave() }
        fun bind(id: Int, answer: Pair<String, () -> Unit>) = view.findViewById<Button>(id).apply {
            visibility = View.VISIBLE
            text = answer.first
            setOnClickListener {
                dialog.dismiss()
                answer.second()
            }
        }
        main?.let { bind(R.id.button_confirm, it) } ?: run {
            view.findViewById<Button>(R.id.button_confirm).visibility = View.GONE
        }
        other?.let { bind(R.id.button_confirm_other, it) }
        dialog.show()
        return dialog
    }

    /** Says [message] (a failure, something to know): only OK, which does [onClose]. */
    fun inform(context: Context, title: String, message: CharSequence, onClose: () -> Unit = {}): AlertDialog =
        show(context, title, message, main = null, leave = "OK", onLeave = onClose)
}
