package com.mickstarify.zooforzotero

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemSections
import com.mickstarify.zooforzotero.common.DialogActions
import java.util.Collections

/**
 * Settings → Item screen: which sections the item screen shows, and in what order. A row
 * per section with a box and a handle to drag it by (TalkBack: "Move up"/"Move down" on the
 * row). Built like Settings' other dialogs (SettingDialogs): nothing changes until Save;
 * Default puts the default arrangement in the list, for Save to keep.
 *
 * @param value the setting now (ItemSections' string)
 * @param onSave the new setting
 */
class ItemSectionsDialog(
    private val context: Context,
    private val value: String?,
    private val onSave: (String) -> Unit,
) {
    private val choices = ItemSections.parse(value).toMutableList()

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        val builder = AlertDialog.Builder(context)
        val inflater = LayoutInflater.from(builder.context)
        val view = inflater.inflate(R.layout.dialog_item_sections, null)
        val list = view.findViewById<RecyclerView>(R.id.recyclerView_item_sections)
        val save = view.findViewById<Button>(R.id.button_item_sections_save)
        val reset = view.findViewById<Button>(R.id.button_item_sections_default)
        val defaults = ItemSections.parse(null)
        val changed = {
            save.isEnabled = ItemSections.format(choices) != ItemSections.format(ItemSections.parse(value))
            reset.isEnabled = choices != defaults
        }
        lateinit var dragger: ItemTouchHelper

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = choices.size

            fun move(from: Int, to: Int) {
                if (to !in choices.indices) return
                Collections.swap(choices, from, to)
                notifyItemMoved(from, to)
                changed()
            }

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val row = inflater.inflate(R.layout.dialog_item_section_row, parent, false)
                val holder = object : RecyclerView.ViewHolder(row) {}
                val box = row.findViewById<CheckBox>(R.id.checkBox_item_section)
                box.setOnClickListener {
                    val at = holder.bindingAdapterPosition
                    if (at == RecyclerView.NO_POSITION) return@setOnClickListener
                    choices[at] = choices[at].copy(shown = box.isChecked)
                    changed()
                }
                row.findViewById<View>(R.id.imageView_item_section_handle).setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) dragger.startDrag(holder)
                    false
                }
                ViewCompat.addAccessibilityAction(row, "Move up") { _, _ ->
                    holder.bindingAdapterPosition.let { move(it, it - 1) }; true
                }
                ViewCompat.addAccessibilityAction(row, "Move down") { _, _ ->
                    holder.bindingAdapterPosition.let { move(it, it + 1) }; true
                }
                return holder
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val choice = choices[position]
                holder.itemView.findViewById<CheckBox>(R.id.checkBox_item_section).apply {
                    text = choice.section.label
                    isChecked = choice.shown
                }
            }
        }
        dragger = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            // only by the handle (startDrag): a long press on the row stays the box's
            override fun isLongPressDragEnabled() = false

            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                adapter.move(from.bindingAdapterPosition, to.bindingAdapterPosition)
                return true
            }

            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {}
        })
        list.layoutManager = LinearLayoutManager(builder.context)
        list.adapter = adapter
        dragger.attachToRecyclerView(list)

        val dialog = builder.setTitle("Item screen").setView(view).create()
        DialogActions.leave(view, dialog, "Cancel")
        changed()
        reset.setOnClickListener {
            choices.clear()
            choices.addAll(defaults)
            adapter.notifyDataSetChanged()
            changed()
        }
        save.setOnClickListener {
            dialog.dismiss()
            onSave(ItemSections.format(choices))
        }
        dialog.show()
    }
}
