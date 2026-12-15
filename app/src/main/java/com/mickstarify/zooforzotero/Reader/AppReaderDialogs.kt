package com.mickstarify.zooforzotero.Reader

import android.app.Activity
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.common.DialogActions
import com.mickstarify.zooforzotero.readerhost.ReaderDialogs

/**
 * The reader's questions in the app's dialog layout (ConfirmDialog's: the answer on the
 * right, Cancel on the left, DialogActions), so they look like the library's. The
 * reader's window has its own (framework) theme, light or dark by the document's look:
 * the dialog takes the app's theme in that mode, not the app's own mode.
 */
object AppReaderDialogs : ReaderDialogs {
    override fun ask(
        activity: Activity, night: Boolean, title: String, message: CharSequence?, field: EditText?,
        action: String, onAction: () -> Boolean, onCancel: () -> Unit, cancelable: Boolean,
    ) {
        val context = ContextThemeWrapper(activity, R.style.Theme_ZooForZotero_NoActionBar).apply {
            applyOverrideConfiguration(Configuration(activity.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            })
        }
        val builder = AlertDialog.Builder(context)
        val view = LayoutInflater.from(builder.context).inflate(R.layout.dialog_confirm, null)
        val text = view.findViewById<TextView>(R.id.textView_confirm_message)
        if (message != null) text.text = message else text.visibility = View.GONE
        if (field != null) {
            (field.parent as? ViewGroup)?.removeView(field)
            (view as LinearLayout).addView(
                field, 1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
            )
        }
        val dialog = builder.setTitle(title).setView(view).setCancelable(cancelable).create()
        DialogActions.leave(view, dialog, context.getString(android.R.string.cancel), onCancel)
        dialog.setOnCancelListener { onCancel() }
        val act = { if (onAction()) dialog.dismiss() }
        view.findViewById<Button>(R.id.button_confirm).apply {
            this.text = action
            setOnClickListener { act() }
        }
        if (field != null) {
            field.setOnEditorActionListener { _, _, _ -> act(); true }
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            field.requestFocus()
        }
        dialog.show()
    }
}
