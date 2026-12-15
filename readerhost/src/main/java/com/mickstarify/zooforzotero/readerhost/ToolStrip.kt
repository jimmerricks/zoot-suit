package com.mickstarify.zooforzotero.readerhost

import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout

/**
 * The annotation tools under the action bar, shown by the menu's Show annotation tools: one button
 * per reader tool, the colour, undo and redo. Tapping the active tool puts it down.
 * EPUBs and snapshots only take highlights, underlines and notes.
 */
class ToolStrip(
    private val strip: View,
    pdf: Boolean,
    private val onToolChanged: (tool: String?, color: String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    private val row: LinearLayout = strip.findViewById(R.id.tool_row)
    private val context = strip.context
    private val buttons = LinkedHashMap<String, ImageButton>()
    private val colorButton: ImageButton
    private val undo: ImageButton
    private val redo: ImageButton

    var tool: String? = null
        private set
    var color: String = Annotations.COLORS[0].second
        private set

    val view: View get() = strip
    val height: Int get() = strip.height

    /** Opened from the menu (Show/Hide annotation tools); closing it puts the tool down. */
    var open = false
        set(value) {
            field = value
            showStrip()
            if (!value) clear()
        }

    /** Whether it's on screen: open, and the bars are showing (Chrome) */
    val visible: Boolean get() = strip.visibility == View.VISIBLE

    private var chromeShown = true

    /** Hidden with the other bars; the tool stays in hand. */
    fun setChromeShown(shown: Boolean) {
        chromeShown = shown
        showStrip()
    }

    private fun showStrip() {
        strip.visibility = if (open && chromeShown) View.VISIBLE else View.GONE
    }

    init {
        for ((type, icon, label) in TOOLS) {
            if (!pdf && type !in TEXT_TOOLS) continue
            buttons[type] = button(icon, label) { pick(type) }
        }
        colorButton = button(0, R.string.readerhost_tool_color) {
            Dialogs.colors(context, color) { picked ->
                color = picked
                showColor()
                tool?.let { onToolChanged(it, color) }
            }
        }
        undo = button(R.drawable.readerhost_ic_undo, R.string.readerhost_undo) { onUndo() }
        redo = button(R.drawable.readerhost_ic_redo, R.string.readerhost_redo) { onRedo() }
        showColor()
        setHistory(false, false)
    }

    fun clear() {
        if (tool == null) return
        tool = null
        showTool()
        onToolChanged(null, color)
    }

    fun setHistory(canUndo: Boolean, canRedo: Boolean) {
        undo.isEnabled = canUndo
        undo.imageAlpha = if (canUndo) 255 else 90
        redo.isEnabled = canRedo
        redo.imageAlpha = if (canRedo) 255 else 90
    }

    /** Puts [type] in hand (the page popup's Draw), as a tap on its button would. */
    fun select(type: String) {
        if (tool != type && type in buttons) pick(type)
    }

    private fun pick(type: String) {
        tool = if (tool == type) null else type
        showTool()
        onToolChanged(tool, color)
    }

    private fun showTool() {
        for ((type, b) in buttons) b.isActivated = type == tool
    }

    private fun showColor() {
        val d = context.resources.displayMetrics.density
        colorButton.setImageDrawable(GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(android.graphics.Color.parseColor(this@ToolStrip.color))
            setSize((20 * d).toInt(), (20 * d).toInt())
        })
    }

    private fun button(icon: Int, label: Int, onClick: () -> Unit): ImageButton {
        val b = ImageButton(context, null, 0, R.style.ReaderHost_ToolButton)
        if (icon != 0) b.setImageResource(icon)
        b.contentDescription = context.getString(label)
        b.setOnClickListener { onClick() }
        b.setOnLongClickListener {
            android.widget.Toast.makeText(context, label, android.widget.Toast.LENGTH_SHORT).show()
            true
        }
        val size = context.resources.getDimensionPixelSize(R.dimen.readerhost_tool_button)
        row.addView(b, LinearLayout.LayoutParams(size, size))
        return b
    }

    companion object {
        /** Reader tool type, icon, label; in Zotero's toolbar order. */
        private val TOOLS = listOf(
            Triple("highlight", R.drawable.readerhost_ic_annotate_highlight, R.string.readerhost_tool_highlight),
            Triple("underline", R.drawable.readerhost_ic_annotate_underline, R.string.readerhost_tool_underline),
            Triple("note", R.drawable.readerhost_ic_annotate_note, R.string.readerhost_tool_note),
            Triple("text", R.drawable.readerhost_ic_annotate_text, R.string.readerhost_tool_text),
            Triple("image", R.drawable.readerhost_ic_annotate_area, R.string.readerhost_tool_image),
            Triple("ink", R.drawable.readerhost_ic_annotate_ink, R.string.readerhost_tool_ink),
            Triple("eraser", R.drawable.readerhost_ic_annotate_eraser, R.string.readerhost_tool_eraser),
        )
        private val TEXT_TOOLS = setOf("highlight", "underline", "note")
    }
}
