package com.mickstarify.zooforzotero.readerhost

import android.content.Context
import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.WebView

/**
 * The reader's WebView. Text selected in the page gets the reader's own bar (colours, Note,
 * Underline, Copy: Popups.selection), so the system's floating Copy/Share/Select all bar is
 * emptied: an action mode with no items draws nothing. (Refusing the action mode instead
 * makes the WebView drop the selection.)
 *
 * When that bar shows is the reader's to say alone: it makes every touch selection itself
 * (touchTextSelection 'reader', in PDFs, EPUBs and snapshots), so it knows when one is being
 * extended, dragged or scrolled and when it settles.
 */
class ReaderWebView(context: Context) : WebView(context) {

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? =
        super.startActionMode(callback?.let(::Empty), type)

    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? =
        super.startActionMode(callback?.let(::Empty))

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
}
