package com.mickstarify.zooforzotero.readerhost

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.inputmethod.InputMethodManager
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.Toast
import org.json.JSONObject

/**
 * The bars the reader asks for: over a text selection (colours to highlight with, Note for
 * a selected word, Underline, Copy), over a selected annotation (colours, Comment, Delete)
 * and, in a PDF, over a long press away from text (Add note). Placed above the rect the
 * reader gives, else below it.
 *
 * The reader alone says when the selection and annotation bars show: it makes every touch
 * selection and drags every handle, so it hides a bar while a selection is extended, a
 * handle dragged or the page scrolled, and asks again once that settles. A bar asked for
 * again for the same selection or annotation moves to its new place in the same window;
 * only a different one is built anew. (A rebuilt window flickers, and so did the earlier
 * guess made here from the WebView's touches and its action mode, whose bar came back
 * after a fixed wait however long the reader took to answer.)
 */
class Popups(
    private val activity: ReaderActivity,
    private val anchor: View,
    private val bridge: ReaderBridge,
    private val store: AnnotationStore,
    /** The document's annotations can't be changed: selections can only be copied. */
    private val readOnly: Boolean = false,
) {
    private var selectionBar: PopupWindow? = null
    private var annotationBar: PopupWindow? = null
    private var pageBar: PopupWindow? = null
    // What each bar shows (its selection or annotation and the choices on it), so that the
    // same bar asked for again only moves
    private var selectionShown: String? = null
    private var annotationShown: String? = null
    private var editingNewNote = false

    /** onSetSelectionPopup: {rect, annotation} to show, {} to hide. */
    fun selection(params: JSONObject, toolColor: String) {
        val annotation = params.optJSONObject("annotation")
        val rect = annotation?.let { activity.screenRect(params.optJSONArray("rect")) }
        if (annotation == null || rect == null) {
            dismissSelection()
            return
        }
        val shown = "$annotation $toolColor"
        if (moved(selectionBar, selectionShown, shown, rect)) return
        dismissSelection()
        val (bar, dots, actions) = bar()
        if (!readOnly) {
            for ((_, hex) in Annotations.COLORS) {
                dots.addView(dot(hex, hex == toolColor) {
                    create(annotation, "highlight", hex)
                })
            }
            // A sticky note for a selected word: on its paragraph in an EPUB or snapshot,
            // over the word in a PDF. Once the selection is extended it's about the text,
            // which a highlight's comment covers
            if (isWord(annotation.optString("text"))) {
                actions.addView(textButton(R.string.readerhost_tool_note) {
                    bridge.addNoteToSelection(toolColor)
                    dismissSelection()
                })
            }
            actions.addView(textButton(R.string.readerhost_tool_underline) { create(annotation, "underline", toolColor) })
        }
        actions.addView(textButton(R.string.readerhost_copy) {
            val text = annotation.optString("text")
            (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("text", text))
            Toast.makeText(activity, R.string.readerhost_copied, Toast.LENGTH_SHORT).show()
            dismissSelection()
        })
        selectionBar = show(bar, rect)
        selectionShown = shown
    }

    /**
     * onSetPagePopup: a long press on a PDF page away from text, {rect, position, annotation}.
     * One row of three, narrow enough for a phone: Note places the note the reader prepared
     * there (its editor opens as for any new note), Text a text box at the point with its
     * editor and the keyboard up, Draw picks the ink tool ([onDraw]: the tool strip opens,
     * showing the tool in hand). All in the tool's colour. A touch anywhere else lets the
     * offer go.
     */
    fun page(params: JSONObject, toolColor: String, onDraw: () -> Unit) {
        dismissPage()
        if (readOnly) return
        val note = params.optJSONObject("annotation") ?: return
        val position = params.optJSONObject("position") ?: return
        val rect = activity.screenRect(params.optJSONArray("rect")) ?: return
        anchor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            val pad = dp(4)
            setPadding(pad, pad, pad, pad)
            background = activity.getDrawable(R.drawable.readerhost_popup_background)
            elevation = dp(6).toFloat()
        }
        row.addView(textButton(R.string.readerhost_tool_note) {
            dismissPage()
            bridge.addAnnotation(JSONObject(note.toString()).put("color", toolColor))
        })
        row.addView(textButton(R.string.readerhost_tool_text) {
            dismissPage()
            bridge.addTextAt(position, toolColor)
            // The reader focuses the text box's editor; the keyboard needs asking for, as
            // the focus didn't come from a touch on the page
            anchor.requestFocus()
            anchor.postDelayed({
                (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .showSoftInput(anchor, 0)
            }, KEYBOARD_DELAY_MS)
        })
        row.addView(textButton(R.string.readerhost_draw) {
            dismissPage()
            onDraw()
        })
        pageBar = show(row, rect, dismissOnOutsideTouch = true)
    }

    fun dismissPage() {
        pageBar?.dismiss()
        pageBar = null
    }

    /** onSetAnnotationPopup: {rect, annotation} to show, nothing to hide. */
    fun annotation(params: JSONObject) {
        val shown = params.optJSONObject("annotation")
        val rect = shown?.let { activity.screenRect(params.optJSONArray("rect")) }
        // The reader selects a note it just placed; its editor is already open
        if (shown == null || rect == null || editingNewNote || readOnly || shown.optBoolean("readOnly")) {
            dismissAnnotation()
            return
        }
        val id = shown.optString("id")
        val key = "$id ${shown.optString("color")}"
        if (moved(annotationBar, annotationShown, key, rect)) return
        dismissAnnotation()
        val (bar, dots, actions) = bar()
        for ((_, hex) in Annotations.COLORS) {
            dots.addView(dot(hex, hex.equals(shown.optString("color"), true)) {
                bridge.editAnnotation(JSONObject().put("id", id).put("color", hex))
                dismissAnnotation()
            })
        }
        // A note's text is the note itself, not a comment on text: Edit, as for the note
        // tool's own; a highlight's or underline's is a Comment
        val isNote = shown.optString("type") == "note"
        actions.addView(textButton(if (isNote) R.string.readerhost_edit else R.string.readerhost_comment) {
            dismissAnnotation()
            editComment(id, isNote)
        })
        actions.addView(textButton(R.string.readerhost_delete) {
            dismissAnnotation()
            bridge.deleteAnnotations(listOf(id))
        })
        annotationBar = show(bar, rect)
        annotationShown = key
    }

    private fun dismissSelection() {
        selectionBar?.dismiss()
        selectionBar = null
        selectionShown = null
    }

    fun dismissAnnotation() {
        annotationBar?.dismiss()
        annotationBar = null
        annotationShown = null
    }

    /** True if something was open. */
    fun dismissAll(): Boolean {
        val open = selectionBar?.isShowing == true || annotationBar?.isShowing == true || pageBar?.isShowing == true
        dismissSelection()
        dismissAnnotation()
        dismissPage()
        return open
    }

    /**
     * Back: closes what is open, as dismissAll, and ends a text selection with its bar, as
     * Back ends Android's own: the reader then knows the bar is gone. True if something was
     * open.
     */
    fun back(): Boolean {
        if (selectionBar != null) bridge.clearSelection()
        return dismissAll()
    }

    /**
     * A note just placed: its text is the point of it, so the editor opens at once (the
     * reader selected it, so its bar comes up too: dismissed). Leaving it empty, by Cancel,
     * Back or an empty Save, takes the note away again.
     */
    fun editNewNote(id: String) {
        dismissAnnotation()
        editingNewNote = true
        editComment(id, isNote = true, removeIfEmpty = true)
    }

    /** The annotation's text: a note's own (titled Note), else its comment. */
    private fun editComment(id: String, isNote: Boolean, removeIfEmpty: Boolean = false) {
        val current = store.get(id)?.optString("comment") ?: ""
        val field = EditText(activity).apply {
            setText(current)
            setSelection(current.length)
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(if (isNote) R.string.readerhost_tool_note else R.string.readerhost_comment)
            .setView(Dialogs.padded(activity, field))
            .setPositiveButton(R.string.readerhost_save) { _, _ ->
                val text = field.text.toString()
                if (removeIfEmpty && text.isBlank()) bridge.deleteAnnotations(listOf(id))
                else bridge.editAnnotation(JSONObject().put("id", id).put("comment", text))
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> if (removeIfEmpty) bridge.deleteAnnotations(listOf(id)) }
            .setOnCancelListener { if (removeIfEmpty) bridge.deleteAnnotations(listOf(id)) }
            .setOnDismissListener { editingNewNote = false }
            .show()
        // The keyboard comes up with it: typing is what a new note is for
        if (removeIfEmpty) {
            field.requestFocus()
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        }
    }

    private fun create(prepared: JSONObject, type: String, color: String) {
        val annotation = JSONObject(prepared.toString()).put("type", type).put("color", color)
        bridge.addAnnotation(annotation)
        // As the desktop's highlight shortcuts do: the selection has become the
        // annotation, and a selection left behind would take the next tap on it
        bridge.clearSelection()
        dismissSelection()
    }

    /** A card with a row of colour dots over a row of text buttons (fits a phone). */
    private fun bar(): Triple<LinearLayout, LinearLayout, LinearLayout> {
        val dots = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val actions = LinearLayout(activity).apply { gravity = Gravity.END }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(8)
            setPadding(pad, pad + dp(2), pad, 0)
            background = activity.getDrawable(R.drawable.readerhost_popup_background)
            elevation = dp(6).toFloat()
            addView(dots)
            addView(actions, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        return Triple(card, dots, actions)
    }

    private fun dot(hex: String, current: Boolean, onClick: () -> Unit) = View(activity).apply {
        val size = dp(28)
        layoutParams = LinearLayout.LayoutParams(size, size).apply { setMargins(dp(3), 0, dp(3), 0) }
        background = Dialogs.swatch(activity, hex, current)
        contentDescription = Annotations.colorName(hex)
        setOnClickListener { onClick() }
    }

    private fun textButton(label: Int, onClick: () -> Unit) =
        Button(activity, null, 0, android.R.style.Widget_Material_Button_Borderless_Colored).apply {
            setText(label)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener { onClick() }
        }

    /**
     * [dismissOnOutsideTouch]: a bar the reader never takes back itself goes at the next
     * touch elsewhere, which still reaches the page (the bar isn't focusable).
     */
    private fun show(content: ViewGroup, rect: android.graphics.Rect, dismissOnOutsideTouch: Boolean = false): PopupWindow {
        content.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val (x, y) = place(content.measuredWidth, content.measuredHeight, rect)
        return PopupWindow(content, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = dismissOnOutsideTouch
            elevation = dp(6).toFloat()
            showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        }
    }

    /**
     * The [bar] showing [was] asked for again, as [now], over [rect]: if it shows the same,
     * it only moves there (in place, no flicker) and this is true.
     */
    private fun moved(bar: PopupWindow?, was: String?, now: String, rect: android.graphics.Rect): Boolean {
        if (bar?.isShowing != true || was != now) return false
        val (x, y) = place(bar.contentView.width, bar.contentView.height, rect)
        bar.update(x, y, -1, -1)
        return true
    }

    /** Where a bar of [w] x [h] goes for [rect]: above it, else below, on screen. */
    private fun place(w: Int, h: Int, rect: android.graphics.Rect): Pair<Int, Int> {
        val screen = activity.resources.displayMetrics
        val gap = dp(8)
        val x = (rect.centerX() - w / 2).coerceIn(gap, (screen.widthPixels - w - gap).coerceAtLeast(gap))
        // The page runs under the bars (Chrome): keep the bar off them while they show
        val (top, bottom) = activity.clearArea()
        val above = rect.top - h - gap
        // Below, leave room for the selection handles that hang under the last line
        val below = rect.bottom + gap + dp(HANDLE_CLEARANCE_DP)
        val y = when {
            above >= top -> above
            below + h <= bottom -> below
            // The selection fills the screen: keep the bar on it, at the top
            else -> top + gap
        }
        return x to y
    }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    private companion object {
        /** One word, no spaces: a selection just made by a long press, not yet extended. */
        fun isWord(text: String) = text.isNotBlank() && text.trim().none { it.isWhitespace() }

        /** Room for the reader's PDF selection handles (up to 28 dp drops) under a line. */
        const val HANDLE_CLEARANCE_DP = 28
        /** The reader's focus on a new text box lands within a frame or two of the call. */
        const val KEYBOARD_DELAY_MS = 150L
    }
}
