package com.mickstarify.zooforzotero.LibraryActivity.ItemView

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.mickstarify.zooforzotero.LibraryActivity.ItemIcons
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.ZoteroAPI.Model.Note
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentLocalState
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item

/**
 * Draws the item screen's rows (ItemRows). A change redraws only the rows that changed
 * (DiffUtil), so the screen keeps its place when a tag is added or a file arrives.
 */
class ItemAdapter(private val host: Host) : ListAdapter<ItemRow, RecyclerView.ViewHolder>(DIFF) {

    /** What the rows ask of the screen. */
    interface Host {
        fun openAttachment(attachment: Item)
        fun showAttachmentMenu(attachment: Item)
        fun openLink(url: String)
        fun describeAttachment(attachment: Item, onState: (AttachmentLocalState) -> Unit)
        fun showNote(note: Note)
        fun showNoteMenu(note: Note)
    }

    // the item's attachments and notes by key, for the rows' taps: rows only hold what they show
    private var attachments: Map<String, Item> = emptyMap()
    private var notes: Map<String, Note> = emptyMap()

    // the abstract unfolded by a tap: a redraw (a tag added) keeps it open
    private var unfolded = false

    fun show(item: Item, rows: List<ItemRow>, onShown: () -> Unit = {}) {
        attachments = item.attachments.associateBy { it.itemKey }
        notes = item.notes.associateBy { it.key }
        submitList(rows, onShown)
    }

    /** The attachments' states on this device changed (a download, a removal): their second lines. */
    fun refreshAttachmentStates() {
        currentList.forEachIndexed { i, row -> if (row is ItemRow.Attachment) notifyItemChanged(i, STATE) }
    }

    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is ItemRow.Header -> R.layout.item_row_header
        is ItemRow.Section -> R.layout.item_row_section
        is ItemRow.Field -> R.layout.item_row_field
        is ItemRow.Abstract -> R.layout.item_row_abstract
        is ItemRow.Attachment -> R.layout.item_row_attachment
        is ItemRow.Note -> R.layout.item_row_note
        is ItemRow.Tags -> R.layout.item_row_tags
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
        return object : RecyclerView.ViewHolder(view) {}
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        val row = getItem(position)
        if (payloads.isNotEmpty() && row is ItemRow.Attachment) return showState(holder.itemView, row)
        onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val view = holder.itemView
        when (val row = getItem(position)) {
            is ItemRow.Header -> {
                view.findViewById<TextView>(R.id.textView_item_title).text = row.title
                view.findViewById<View>(R.id.textView_item_pending).visibility =
                    if (row.pending) View.VISIBLE else View.GONE
            }
            is ItemRow.Section -> (view as TextView).text = row.section.label
            is ItemRow.Field -> {
                view.findViewById<TextView>(R.id.textView_label).text = row.label
                view.findViewById<TextView>(R.id.textView_item_info).text = row.value
            }
            is ItemRow.Abstract -> bindAbstract(view as TextView, row)
            is ItemRow.Attachment -> bindAttachment(view, row)
            is ItemRow.Note -> {
                view.findViewById<TextView>(R.id.textView_note).text = row.text
                view.setOnClickListener { notes[row.key]?.let(host::showNote) }
                view.setOnLongClickListener { notes[row.key]?.let(host::showNoteMenu); true }
            }
            is ItemRow.Tags -> bindTags(view.findViewById(R.id.chipGroup_item_tags), row)
        }
    }

    private fun bindAbstract(text: TextView, row: ItemRow.Abstract) {
        text.text = row.text
        val fold = { text.maxLines = if (unfolded) Int.MAX_VALUE else ABSTRACT_LINES }
        fold()
        text.setOnClickListener {
            unfolded = !unfolded
            fold()
        }
    }

    private fun bindAttachment(view: View, row: ItemRow.Attachment) {
        val attachment = attachments[row.key]
        view.findViewById<TextView>(R.id.textView_filename).text = row.label
        view.findViewById<ImageView>(R.id.imageView_attachment_icon).setImageResource(
            ItemIcons.forAttachment(row.linkMode, attachment?.data?.get("contentType") ?: "", attachment?.getFileExtension() ?: "")
        )
        view.setOnClickListener(null)
        view.setOnLongClickListener(null)
        view.isClickable = false
        if (attachment != null) {
            if (row.linkMode == "linked_url") {
                attachment.data["url"]?.let { url -> view.setOnClickListener { host.openLink(url) } }
            } else if (attachment.isDownloadable()) {
                // linked files too: openAttachment tells them apart
                view.setOnClickListener { host.openAttachment(attachment) }
                view.setOnLongClickListener { host.showAttachmentMenu(attachment); true }
            }
        }
        view.findViewById<View>(R.id.textView_attachment_state).visibility = View.GONE
        showState(view, row)
    }

    /** Whether the file is on this device, edited or outdated, under its name; not for links and linked files. */
    private fun showState(view: View, row: ItemRow.Attachment) {
        if (row.linkMode == "linked_file" || row.linkMode == "linked_url") return
        val attachment = attachments[row.key] ?: return
        view.tag = row.key
        host.describeAttachment(attachment) { state ->
            // the row may show another attachment by now
            if (view.tag != row.key) return@describeAttachment
            view.findViewById<TextView>(R.id.textView_attachment_state).apply {
                text = state.label
                visibility = View.VISIBLE
            }
        }
    }

    private fun bindTags(group: ChipGroup, row: ItemRow.Tags) {
        group.removeAllViews()
        val density = group.resources.displayMetrics.density
        for (swatch in row.tags) {
            group.addView(Chip(group.context).apply {
                text = swatch.tag
                isClickable = false
                isFocusable = false
                val dot = swatch.color?.let { runCatching { Color.parseColor(it) }.getOrNull() }
                if (dot != null) {
                    chipIcon = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(dot)
                    }
                    chipIconSize = density * 12
                    iconStartPadding = density * 4
                }
            })
        }
    }

    companion object {
        /** The abstract's lines until tapped. */
        const val ABSTRACT_LINES = 4

        private val STATE = Any()

        private val DIFF = object : DiffUtil.ItemCallback<ItemRow>() {
            override fun areItemsTheSame(old: ItemRow, new: ItemRow) = old.id == new.id
            override fun areContentsTheSame(old: ItemRow, new: ItemRow) = old == new
        }
    }
}
