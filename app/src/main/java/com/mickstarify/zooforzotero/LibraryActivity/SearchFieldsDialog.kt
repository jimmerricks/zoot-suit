package com.mickstarify.zooforzotero.LibraryActivity

import android.content.Context
import android.view.LayoutInflater
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.common.DialogActions

/**
 * Which fields the toolbar's search looks in, from its menu while the search field is
 * open: a box per LibrarySearch.Field, Apply (with one ticked, and a change) and Cancel.
 * The choice is kept for later searches; [onApplied] runs after it's saved.
 */
class SearchFieldsDialog(private val context: Context, private val onApplied: () -> Unit) {
    private val preferences = PreferenceManager(context)

    fun show() {
        val builder = AlertDialog.Builder(context)
        val view = LayoutInflater.from(builder.context).inflate(R.layout.dialog_search_fields, null)
        val list = view.findViewById<LinearLayout>(R.id.layout_search_fields)
        val apply = view.findViewById<Button>(R.id.button_apply_fields)
        val chosen = preferences.getSearchFields()
        val minHeight = (36 * context.resources.displayMetrics.density).toInt()
        val boxes = LibrarySearch.Field.entries.associateWith { field ->
            CheckBox(builder.context).apply {
                text = field.label
                isChecked = field in chosen
                this.minHeight = minHeight
                list.addView(this, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        }
        fun ticked() = boxes.filterValues { it.isChecked }.keys
        fun update() {
            apply.isEnabled = ticked().isNotEmpty() && ticked() != chosen
        }
        boxes.values.forEach { it.setOnCheckedChangeListener { _, _ -> update() } }
        update()

        val dialog = builder.setTitle(R.string.search_in).setView(view).create()
        DialogActions.leave(view, dialog, "Cancel")
        apply.setOnClickListener {
            preferences.setSearchFields(ticked())
            dialog.dismiss()
            onApplied()
        }
        dialog.show()
    }

    companion object {
        /** "title, creators, year": the fields a search looks in, for the field's hint. */
        fun describe(fields: Set<LibrarySearch.Field>): String =
            LibrarySearch.Field.entries.filter { it in fields }
                .joinToString(", ") { it.label.substringBefore(" (").lowercase() }
    }
}
