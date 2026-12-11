package com.mickstarify.zooforzotero.riot

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView

/**
 * The reader's WebView. Text selected in the page gets the reader's own bar (colours,
 * Underline, Copy: Popups.selection), so the system's floating Copy/Share/Select all
 * bar is emptied: an action mode with no items draws nothing. (Refusing the action mode
 * instead makes the WebView drop the selection.)
 *
 * It also tells [onSelectionAdjusting] while a selection is being changed, so the reader's bar
 * can stay out of the way as the system's would: while a finger is on the page (a long
 * press being extended, a scroll) and while the WebView keeps its own bar hidden (it
 * calls hide(ms) on the action mode while a selection handle is dragged or the page
 * flings, again and again, then once more with a short delay to bring the bar back).
 */
class RiotWebView(context: Context) : WebView(context) {

    /** True while the selection is being changed, false once it settles. */
    var onSelectionAdjusting: (Boolean) -> Unit = {}

    private var touching = false
    private var modeHidden = false
    private var adjusting = false
    private val handler = Handler(Looper.getMainLooper())
    private val unhide = Runnable { modeHidden = false; report() }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touching = true; report() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { touching = false; report() }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun report() {
        val now = touching || modeHidden
        if (now != adjusting) {
            adjusting = now
            onSelectionAdjusting(now)
        }
    }

    /** The WebView hid its action mode for [duration] ms (0: shows it again). */
    private fun hidden(duration: Long) {
        handler.removeCallbacks(unhide)
        val ms = if (duration == ActionMode.DEFAULT_HIDE_DURATION.toLong()) {
            ViewConfiguration.getDefaultActionModeHideDuration()
        } else duration
        modeHidden = ms > 0
        if (modeHidden) handler.postDelayed(unhide, ms)
        report()
    }

    private fun ended() {
        handler.removeCallbacks(unhide)
        modeHidden = false
        report()
    }

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? =
        super.startActionMode(callback?.let(::Empty), type)?.let(::Watched)

    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? =
        super.startActionMode(callback?.let(::Empty))?.let(::Watched)

    private class Empty(private val wrapped: ActionMode.Callback) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            val created = wrapped.onCreateActionMode(mode, menu)
            menu.clear()
            return created
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            wrapped.onPrepareActionMode(mode, menu)
            menu.clear()
            return true
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = wrapped.onActionItemClicked(mode, item)
        override fun onDestroyActionMode(mode: ActionMode) = wrapped.onDestroyActionMode(mode)

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            if (wrapped is ActionMode.Callback2) wrapped.onGetContentRect(mode, view, outRect)
            else super.onGetContentRect(mode, view, outRect)
        }
    }

    /** The system's action mode, as the WebView gets it, with hide() and finish() seen. */
    private inner class Watched(private val mode: ActionMode) : ActionMode() {
        override fun hide(duration: Long) {
            mode.hide(duration)
            hidden(duration)
        }

        override fun finish() {
            mode.finish()
            ended()
        }

        override fun setTitle(title: CharSequence?) = mode.setTitle(title)
        override fun setTitle(resId: Int) = mode.setTitle(resId)
        override fun setSubtitle(subtitle: CharSequence?) = mode.setSubtitle(subtitle)
        override fun setSubtitle(resId: Int) = mode.setSubtitle(resId)
        override fun setCustomView(view: View?) = mode.setCustomView(view)
        override fun invalidate() = mode.invalidate()
        override fun invalidateContentRect() = mode.invalidateContentRect()
        override fun getMenu(): Menu = mode.menu
        override fun getTitle(): CharSequence? = mode.title
        override fun getSubtitle(): CharSequence? = mode.subtitle
        override fun getCustomView(): View? = mode.customView
        override fun getMenuInflater(): MenuInflater = mode.menuInflater
        override fun setTitleOptionalHint(titleOptional: Boolean) = mode.setTitleOptionalHint(titleOptional)
        override fun getTitleOptionalHint(): Boolean = mode.titleOptionalHint
        override fun isTitleOptional(): Boolean = mode.isTitleOptional
        override fun setType(type: Int) = mode.setType(type)
        override fun getType(): Int = mode.type
        override fun setTag(tag: Any?) = mode.setTag(tag)
        override fun getTag(): Any? = mode.tag
        override fun onWindowFocusChanged(hasWindowFocus: Boolean) = mode.onWindowFocusChanged(hasWindowFocus)
    }
}
