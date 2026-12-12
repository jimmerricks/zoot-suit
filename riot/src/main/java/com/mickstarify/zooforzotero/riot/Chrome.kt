package com.mickstarify.zooforzotero.riot

import android.app.Activity
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/**
 * The reader's bars: action bar, tool strip and the system's status and navigation bars,
 * shown and hidden together (a tap on the page). The page is laid out for the whole
 * window in both states and the bars are drawn over it, as Readium's and KOReader's
 * readers do: hiding or showing them never resizes the page, so an EPUB keeps its page
 * breaks (it re-paginated and lost the place, Riot's docs/plan.md). While shown, the bars cover
 * the top of the page; showing them is a moment of control, and turning the page hides
 * them again (ReaderActivity).
 *
 * Call [install] before setContentView (the action bar's overlay mode is a window feature).
 */
class Chrome(
    private val activity: Activity,
    private val tools: ToolStrip,
    /** The layout holding the page and the strip: it gets the window insets */
    private val container: View,
    /** The page itself: padded only for a camera cutout */
    private val page: View,
) {

    var shown = true
        private set

    /** Called when the bars' sizes may have changed (insets, rotation): see [pageInsets]. */
    var onInsetsChanged: (() -> Unit)? = null

    /** Called when the bars have shown, hidden or changed size: [clearTop] may have moved. */
    var onBarsMoved: (() -> Unit)? = null

    /** Stable top inset (status bar, or a camera cutout), whether or not the bar shows */
    private var statusTop = 0
    private var cutout = IntArray(4)

    init {
        layOutFullWindow()
        container.setOnApplyWindowInsetsListener { _, insets ->
            readInsets(insets)
            placeTools()
            onInsetsChanged?.invoke()
            onBarsMoved?.invoke()
            insets
        }
        container.requestApplyInsets()
    }

    fun show() {
        if (shown) return
        shown = true
        activity.actionBar?.show()
        setSystemBarsShown(true)
        tools.setChromeShown(true)
        placeTools()
        onBarsMoved?.invoke()
    }

    fun hide() {
        if (!shown) return
        shown = false
        activity.actionBar?.hide()
        setSystemBarsShown(false)
        tools.setChromeShown(false)
        onBarsMoved?.invoke()
    }

    fun toggle() = if (shown) hide() else show()

    /** Where the page is free of the bars, in window coordinates: top edge (for popups). */
    fun clearTop(): Int = if (shown) {
        statusTop + actionBarHeight() + if (tools.visible) tools.height else 0
    } else cutout[1]

    /** Left edge free of a camera cutout, window coordinates (the bars cover no side). */
    fun clearStart(): Int = cutout[0]

    /** Bottom edge free of the navigation bar (and a cutout), window coordinates. */
    fun clearBottom(): Int = container.height - if (shown) navigationBottom else cutout[3]

    private var navigationBottom = 0

    /**
     * How much of the page's top and bottom, in px, the bars cover while shown (the tool
     * strip aside: it comes and goes with annotating). The reader pads a PDF's first and
     * last page by it, so neither has to stay under a bar.
     */
    fun pageInsets(): Pair<Int, Int> =
        Pair((statusTop + actionBarSizeAttr() - cutout[1]).coerceAtLeast(0), (navigationBottom - cutout[3]).coerceAtLeast(0))

    private fun actionBarHeight(): Int {
        activity.actionBar?.height?.takeIf { it > 0 }?.let { return it }
        return actionBarSizeAttr()
    }

    /** The theme's action bar height: current after a rotation, before the bar's relayout */
    private fun actionBarSizeAttr(): Int {
        val value = TypedValue()
        if (!activity.theme.resolveAttribute(android.R.attr.actionBarSize, value, true)) return 0
        return TypedValue.complexToDimensionPixelSize(value.data, activity.resources.displayMetrics)
    }

    /** The strip hangs under the action bar */
    private fun placeTools() {
        val params = tools.view.layoutParams as ViewGroup.MarginLayoutParams
        val top = statusTop + actionBarHeight()
        if (params.topMargin != top) {
            params.topMargin = top
            tools.view.layoutParams = params
        }
    }

    @Suppress("DEPRECATION")
    private fun readInsets(insets: WindowInsets) {
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
            statusTop = bars.top
            navigationBottom = bars.bottom
            val c = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
            cutout = intArrayOf(c.left, c.top, c.right, c.bottom)
        } else {
            // The window's own insets: the overlay action bar's layout consumes the status
            // bar's before they reach the container (0 here on Android 7, so the tool strip
            // hung a status bar's height under the action bar). Stable insets: as if the
            // bars showed, whether or not they do
            val root = container.rootWindowInsets ?: insets
            statusTop = root.stableInsetTop
            navigationBottom = root.stableInsetBottom
            if (Build.VERSION.SDK_INT >= 28) {
                root.displayCutout?.let { cutout = intArrayOf(it.safeInsetLeft, it.safeInsetTop, it.safeInsetRight, it.safeInsetBottom) }
            }
        }
        // Text never goes under a camera cutout: those don't move with the bars
        page.setPadding(cutout[0], cutout[1], cutout[2], cutout[3])
    }

    @Suppress("DEPRECATION")
    private fun layOutFullWindow() {
        val window = activity.window
        if (Build.VERSION.SDK_INT >= 28) {
            // Short edges: the window keeps its size when the status bar hides on a phone
            // with a cutout (else it's laid out below the cutout only while the bar shows)
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            window.decorView.systemUiVisibility = LAYOUT_FLAGS
        }
    }

    @Suppress("DEPRECATION")
    private fun setSystemBarsShown(visible: Boolean) {
        val window = activity.window
        if (Build.VERSION.SDK_INT >= 30) {
            val types = WindowInsets.Type.systemBars()
            if (visible) window.insetsController?.show(types) else window.insetsController?.hide(types)
        } else {
            // Immersive sticky: a swipe from the edge shows the bars for a moment over the
            // page without leaving fullscreen
            window.decorView.systemUiVisibility = if (visible) LAYOUT_FLAGS else LAYOUT_FLAGS or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    companion object {
        @Suppress("DEPRECATION")
        private const val LAYOUT_FLAGS = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

        /** The action bar over the page instead of above it */
        fun install(activity: Activity) {
            activity.window.requestFeature(Window.FEATURE_ACTION_BAR_OVERLAY)
        }
    }
}
