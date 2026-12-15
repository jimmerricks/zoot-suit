package com.mickstarify.zooforzotero.readerhost

import android.app.Activity
import android.app.AlertDialog
import android.view.WindowManager
import android.widget.EditText

/**
 * The reader's questions (open a link, go to a page, a PDF's password). The module alone
 * asks with Android's AlertDialog ([Framework]); a host app can ask in its own dialog style
 * instead (ReaderActivity.dialogs), so the reader's dialogs look like the rest of the app.
 */
interface ReaderDialogs {
    /**
     * Asks [title], with [message] and/or [field] (focused, keyboard up) under it. [action]
     * does [onAction], which returns false to keep the dialog open (a page that isn't
     * there: it says so on the field). Cancel, Back or a tap beside it does [onCancel];
     * with [cancelable] false only Cancel ends it. [night]: the reader's dark look.
     */
    fun ask(
        activity: Activity, night: Boolean, title: String, message: CharSequence?, field: EditText?,
        action: String, onAction: () -> Boolean, onCancel: () -> Unit = {}, cancelable: Boolean = true,
    )

    /** Android's AlertDialog, in the reader's theme. */
    object Framework : ReaderDialogs {
        override fun ask(
            activity: Activity, night: Boolean, title: String, message: CharSequence?, field: EditText?,
            action: String, onAction: () -> Boolean, onCancel: () -> Unit, cancelable: Boolean,
        ) {
            val dialog = AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .apply { field?.let { setView(Dialogs.padded(activity, it)) } }
                .setPositiveButton(action, null)
                .setNegativeButton(android.R.string.cancel) { _, _ -> onCancel() }
                .setOnCancelListener { onCancel() }
                .setCancelable(cancelable)
                .create()
            // set after show(), or the button closes the dialog whatever onAction decides
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (onAction()) dialog.dismiss() }
            }
            if (field != null) {
                field.setOnEditorActionListener { _, _, _ -> if (onAction()) dialog.dismiss(); true }
                dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            }
            dialog.show()
        }
    }
}
