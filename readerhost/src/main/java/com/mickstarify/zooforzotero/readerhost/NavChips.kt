package com.mickstarify.zooforzotero.readerhost

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton

/**
 * Go back and Go forward between the places jumped to (a link, the contents, an
 * annotation, Go to page), as two small round buttons, < and >, over the page's top left
 * corner, as in Xodo. On the action bar they crowded a phone's other buttons out.
 *
 * They show while either has somewhere to go, both at once so Back doesn't move when
 * Forward comes (the one with nowhere to go dimmed), and only with the bars: fullscreen
 * hides them as it does the bars, and searching, which has the screen to itself, too.
 * They sit just below the bars ([place]).
 */
class NavChips(
    /** The layout holding both chips (R.id.nav_chips) */
    private val view: ViewGroup,
    private val chrome: Chrome,
    onBack: () -> Unit,
    onForward: () -> Unit,
) {
    private val back: ImageButton = view.findViewById(R.id.nav_back)
    private val forward: ImageButton = view.findViewById(R.id.nav_forward)
    private val margin = view.resources.getDimensionPixelSize(R.dimen.readerhost_nav_chip_margin)

    init {
        back.setOnClickListener { onBack() }
        forward.setOnClickListener { onForward() }
        if (Build.VERSION.SDK_INT >= 26) {
            back.tooltipText = back.contentDescription
            forward.tooltipText = forward.contentDescription
        }
    }

    fun show(canGoBack: Boolean, canGoForward: Boolean, searching: Boolean) {
        val shown = (canGoBack || canGoForward) && !searching && chrome.shown
        view.visibility = if (shown) View.VISIBLE else View.GONE
        enable(back, canGoBack)
        enable(forward, canGoForward)
        if (shown) place()
    }

    // Only the icon dims: a see-through chip showed the page through it
    private fun enable(chip: ImageButton, enabled: Boolean) {
        chip.isEnabled = enabled
        chip.imageAlpha = if (enabled) 255 else DISABLED_ALPHA
    }

    /**
     * Below the bars that show (Chrome.clearTop), clear of a camera cutout at the side.
     * After a layout pass: the tool strip has no height until it has been laid out.
     */
    fun place() {
        if (view.visibility != View.VISIBLE) return
        view.post {
            val params = view.layoutParams as ViewGroup.MarginLayoutParams
            // the layout's padding leaves room for the chips' shadows
            val top = chrome.clearTop() + margin - view.paddingTop
            val start = chrome.clearStart() + margin - view.paddingStart
            if (params.topMargin != top || params.marginStart != start) {
                params.topMargin = top
                params.marginStart = start
                view.layoutParams = params
            }
        }
    }

    private companion object {
        /** Material's disabled-content opacity, 38% */
        const val DISABLED_ALPHA = 97
    }
}
