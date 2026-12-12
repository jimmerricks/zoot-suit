package com.mickstarify.zooforzotero.riot

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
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
    private var noteBar: PopupWindow? = null
    // The selection's bar as last asked for, and whether the selection is being changed
    // (RiotWebView.onSelectionAdjusting): the bar waits until it settles
    private var shownSelection: Pair<JSONObject, String>? = null
    private var adjusting = false
    // After the selection settles the bar comes back as it was, unless the reader says
    // otherwise first: a tap that clears the selection, the selection's new place after a drag
    private val showSettled = Runnable { shownSelection?.let { (params, color) -> selection(params, color) } }
    private var editingNewNote = false

    /** onSetSelectionPopup: {rect, annotation} to show, {} to hide. */
    fun selection(params: JSONObject, toolColor: String) {
        anchor.removeCallbacks(showSettled)
        selectionBar?.dismiss()
        selectionBar = null
        shownSelection = if (params.has("annotation")) params to toolColor else null
        if (adjusting) return
        val annotation = params.optJSONObject("annotation") ?: return
        val rect = activity.screenRect(params.optJSONArray("rect")) ?: return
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
                actions.addView(textButton(R.string.riot_tool_note) {
                    bridge.addNoteToSelection(toolColor)
                    selectionBar?.dismiss()
                    selectionBar = null
                    shownSelection = null
                })
            }
            actions.addView(textButton(R.string.riot_tool_underline) { create(annotation, "underline", toolColor) })
        }
        actions.addView(textButton(R.string.riot_copy) {
            val text = annotation.optString("text")
            (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("text", text))
            Toast.makeText(activity, R.string.riot_copied, Toast.LENGTH_SHORT).show()
            selectionBar?.dismiss()
        })
        selectionBar = show(bar, rect)
    }

    /**
     * onSetNotePopup: a long press on a PDF page away from text, {rect, annotation} with the
     * note the reader would place there. Add note places it (in the tool's colour), and its
     * editor opens as for any new note; a touch anywhere else lets the offer go.
     */
    fun note(params: JSONObject, toolColor: String) {
        dismissNote()
        if (readOnly) return
        val prepared = params.optJSONObject("annotation") ?: return
        val rect = activity.screenRect(params.optJSONArray("rect")) ?: return
        anchor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val (bar, _, actions) = bar()
        actions.addView(textButton(R.string.riot_add_note) {
            dismissNote()
            bridge.addAnnotation(JSONObject(prepared.toString()).put("color", toolColor))
        })
        noteBar = show(bar, rect, dismissOnOutsideTouch = true)
    }

    fun dismissNote() {
        noteBar?.dismiss()
        noteBar = null
    }

    /** onSetAnnotationPopup: {rect, annotation} to show, nothing to hide. */
    fun annotation(params: JSONObject) {
        dismissAnnotation()
        // The reader selects a note it just placed; its editor is already open
        if (editingNewNote) return
        val shown = params.optJSONObject("annotation") ?: return
        if (readOnly || shown.optBoolean("readOnly")) return
        val rect = activity.screenRect(params.optJSONArray("rect")) ?: return
        val id = shown.optString("id")
        val (bar, dots, actions) = bar()
        for ((_, hex) in Annotations.COLORS) {
            dots.addView(dot(hex, hex.equals(shown.optString("color"), true)) {
                bridge.editAnnotation(JSONObject().put("id", id).put("color", hex))
                dismissAnnotation()
            })
        }
        actions.addView(textButton(R.string.riot_comment) {
            dismissAnnotation()
            editComment(id)
        })
        actions.addView(textButton(R.string.riot_delete) {
            dismissAnnotation()
            bridge.deleteAnnotations(listOf(id))
        })
        annotationBar = show(bar, rect)
    }

    /**
     * The selection is being changed (true: a handle dragged, a long press extended, a
     * scroll) or has settled (false). Its bar hides meanwhile, as the system's does, and
     * comes back over the selection as it is then: the reader answers a finger's lift
     * itself (it clears the selection on a tap, places the bar after a drag), so the bar
     * as it was comes back only if the reader says nothing within [SETTLE_WAIT_MS].
     */
    fun selectionAdjusting(now: Boolean) {
        if (now == adjusting) return
        adjusting = now
        anchor.removeCallbacks(showSettled)
        if (now) {
            selectionBar?.dismiss()
            selectionBar = null
        } else if (shownSelection != null) {
            anchor.postDelayed(showSettled, SETTLE_WAIT_MS)
        }
    }

    fun dismissAnnotation() {
        annotationBar?.dismiss()
        annotationBar = null
    }

    /** True if something was open. */
    fun dismissAll(): Boolean {
        anchor.removeCallbacks(showSettled)
        val open = selectionBar?.isShowing == true || annotationBar?.isShowing == true || noteBar?.isShowing == true
        selectionBar?.dismiss()
        selectionBar = null
        shownSelection = null
        dismissAnnotation()
        dismissNote()
        return open
    }

    /**
     * A note just placed: its text is the point of it, so the editor opens at once (the
     * reader selected it, so its bar comes up too: dismissed). Leaving it empty, by Cancel,
     * Back or an empty Save, takes the note away again.
     */
    fun editNewNote(id: String) {
        dismissAnnotation()
        editingNewNote = true
        editComment(id, removeIfEmpty = true)
    }

    private fun editComment(id: String, removeIfEmpty: Boolean = false) {
        val current = store.get(id)?.optString("comment") ?: ""
        val field = EditText(activity).apply {
            setText(current)
            setSelection(current.length)
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.riot_comment)
            .setView(Dialogs.padded(activity, field))
            .setPositiveButton(R.string.riot_save) { _, _ ->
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
        selectionBar?.dismiss()
        selectionBar = null
    }

    /** A card with a row of colour dots over a row of text buttons (fits a phone). */
    private fun bar(): Triple<LinearLayout, LinearLayout, LinearLayout> {
        val dots = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val actions = LinearLayout(activity).apply { gravity = Gravity.END }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(8)
            setPadding(pad, pad + dp(2), pad, 0)
            background = activity.getDrawable(R.drawable.riot_popup_background)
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
        val w = content.measuredWidth
        val h = content.measuredHeight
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
        return PopupWindow(content, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = dismissOnOutsideTouch
            elevation = dp(6).toFloat()
            showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        }
    }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    private companion object {
        /** One word, no spaces: a selection just made by a long press, not yet extended. */
        fun isWord(text: String) = text.isNotBlank() && text.trim().none { it.isWhitespace() }

        /** Room for the reader's PDF selection handles (up to 28 dp drops) under a line. */
        const val HANDLE_CLEARANCE_DP = 28
        /**
         * How long the bar waits for the reader after a selection settles: its answer to a
         * lift comes within a few frames, and a scroll settles in its 250 ms.
         */
        const val SETTLE_WAIT_MS = 300L
    }
}
