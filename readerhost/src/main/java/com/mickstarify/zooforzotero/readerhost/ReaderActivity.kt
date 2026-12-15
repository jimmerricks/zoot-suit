package com.mickstarify.zooforzotero.readerhost

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.InputType
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.window.OnBackInvokedDispatcher
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.SearchView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shows one PDF, EPUB or HTML snapshot (intent data, a content:// URI) in zotero/reader
 * and lets it be annotated. A subclass keeps the annotations ([openStore]): the app's
 * screen for its attachments keeps Zotero's, read-only where they can't be uploaded
 * (groups). Without one they last as long as the screen.
 */
open class ReaderActivity : Activity(), ReaderBridge.Listener {

    private lateinit var root: FrameLayout
    private var webView: WebView? = null
    private var bridge: ReaderBridge? = null
    private lateinit var tools: ToolStrip
    private lateinit var chrome: Chrome
    private lateinit var navChips: NavChips
    private var popups: Popups? = null

    private lateinit var document: Uri
    private lateinit var type: DocumentType
    private var title: String = ""

    /** Null until loaded: kept ones are read off the main thread, the view waits for them. */
    private var store: AnnotationStore? = null
    /** Annotations shown but not editable: a group's. */
    private var readOnly = false
    /** As the opener's MIME type says until the file's type is known (the window's theme can't wait) */
    private lateinit var appearance: Appearance

    /** Last view state the reader reported (page, scroll, scale), to reopen at it. */
    private var viewState: JSONObject? = null

    /** Where this document was read before ([openPositions]); null: not kept. */
    private var positions: PositionStore? = null
    /** Whether [positions] has been asked where to open (or there is none to ask). */
    private var positionsLoaded = false
    /** Whether [PositionStore.refresh] is still out; the view waits for it a moment. */
    private var refreshing = false
    private var refreshWaitStarted = false
    private var refreshWaitOver = false
    private val refreshWait = Runnable {
        refreshWaitOver = true
        createView()
    }
    /** The position the view was created at, to tell whether the reader has moved since. */
    private var openedPosition: Any? = null
    private var viewCreated = false
    private var outline: JSONArray? = null
    private var canUndo = false
    private var canRedo = false
    /**
     * Whether the reader's history has a place before or after this one. It records a jump
     * (a link, the contents, an annotation, a search result, Go to page) as a place, and
     * scrolling after it as where that place now is, so Back returns to where you were.
     */
    private var canGoBack = false
    private var canGoForward = false
    /** Until when a page change is the Back or Forward chips' own (see showStats). */
    private var navMoveUntil = 0L
    private var searchItem: MenuItem? = null
    /** A PDF's page index as the last view stats gave it: the one the bar names. */
    private var shownPageIndex: Int? = null
    /** Where the reader is, from the last view stats (for Go to page). */
    private var position: PagePosition? = null
    /** A PDF's page labels by page index, as the reader found them (for Go to page). */
    private var pageLabels: List<String> = emptyList()
    /** "Page 3 of 14", shown again when a search closes. */
    private var pageSubtitle: String? = null
    private var loaded = false
    /** Whether the reader has started (onInitialized) and waits for its view options. */
    private var initialized = false
    /** Whether the window was themed dark, to notice a device night-mode change. */
    private var nightShown = false
    private val handler = Handler(Looper.getMainLooper())
    /** The reader holds no rendered pages (the app stayed in the background); see onStop. */
    private var suspended = false
    private val suspend = Runnable {
        suspended = true
        bridge?.setSuspended(true)
    }

    /**
     * The document's id for a look of its own (Appearance), lasting across opens: the
     * app's attachment, say. The URI by default.
     */
    protected open val documentId: String get() = intent.data.toString()

    /** Whether a change of appearance applies to every document of the type (Appearance). */
    protected open val appearanceCarriesOver: Boolean get() = true

    /** How the reader asks its questions (open a link, go to a page, a password); see ReaderDialogs. */
    protected open val dialogs: ReaderDialogs get() = ReaderDialogs.Framework

    private fun appearanceFor(type: DocumentType) = Appearance(this, type, documentId, appearanceCarriesOver)

    override fun onCreate(savedInstanceState: Bundle?) {
        appearance = appearanceFor(
            DocumentType.fromMimeType(intent.type) ?: DocumentType.fromName(intent.data?.lastPathSegment) ?: DocumentType.PDF
        )
        setTheme(if (isNight()) R.style.ReaderHost_Dark else R.style.ReaderHost_Light)
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (uri == null) {
            finish()
            return
        }
        if (!openable(uri)) {
            Toast.makeText(this, R.string.readerhost_unreadable_file, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        document = uri
        viewState = savedInstanceState?.getString(STATE_VIEW)?.let { JSONObject(it) }

        nightShown = isNight()
        Chrome.install(this)
        setContentView(R.layout.readerhost_activity_reader)
        root = findViewById(R.id.reader_root)
        actionBar?.title = ""
        actionBar?.setDisplayHomeAsUpEnabled(true)
        // targetSdk 36: Android 16 no longer calls onBackPressed
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        }
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        // Not on the main thread: the opener's provider answers when it has the file, and
        // a cloud one (Drive, say) may download all of it first
        val rebuilt = savedInstanceState != null
        Thread {
            val head = readHead(uri)
            val name = head?.let { displayName(uri) }
            val detected = head?.let { DocumentType.detect(intent.type ?: mimeType(uri), name, it) }
            runOnUiThread { if (!isDestroyed) open(head != null, detected, name, rebuilt) }
        }.start()
    }

    /** The rest of onCreate, once the file's type is known (or it can't be shown). */
    private fun open(readable: Boolean, detected: DocumentType?, name: String?, rebuilt: Boolean) {
        if (!readable || detected == null) {
            Toast.makeText(this, if (readable) R.string.readerhost_unsupported_file else R.string.readerhost_unreadable_file, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        type = detected
        if (appearance.type != detected) {
            appearance = appearanceFor(detected)
            // the window was themed for another type's scheme
            if (isNight() != nightShown) return recreate()
        }
        title = name ?: getString(R.string.readerhost_reader_label)
        actionBar?.title = title
        tools = ToolStrip(findViewById(R.id.tool_strip), type == DocumentType.PDF, ::onToolChanged, ::onUndo, ::onRedo)
        chrome = Chrome(this, tools, findViewById(R.id.reader_container), root)
        chrome.onInsetsChanged = { if (initialized) bridge?.setContentInsets(contentInsets()) }
        navChips = NavChips(findViewById(R.id.nav_chips), chrome, ::navigateBack, ::navigateForward)
        // The chips come and go with the bars, and sit below them
        chrome.onBarsMoved = { showNavChips() }
        loadStore(document, rebuilt)
        loadPositions(rebuilt)
        startReader()
        invalidateOptionsMenu()
    }

    /** Whether [open] has run: the type, tool strip and bars exist. */
    private val started get() = ::tools.isInitialized

    /**
     * Whether this screen's annotations are kept elsewhere ([openStore]): false keeps
     * them in memory for as long as the screen.
     */
    protected open val keepsAnnotations: Boolean get() = false

    /**
     * The kept annotations of the document this screen opens, or null if they can't be
     * had. Called on a background thread (a few thousand annotations take a while), only
     * when [keepsAnnotations].
     */
    protected open fun openStore(): KeptAnnotationStore? = null

    /**
     * This document's annotation store: the session's, else the kept one ([openStore],
     * read on a background thread), else one in memory. The reader loads meanwhile; its
     * view is created once both are ready.
     *
     * Only a rebuilt screen ([rebuilt]: scheme change, or the system's) takes the store
     * the session kept. A new open reads the annotations anew: a store left by an earlier
     * screen of the same document (destroyed without finishing, or still open in another
     * task) misses what was synced since.
     */
    private fun loadStore(uri: Uri, rebuilt: Boolean) {
        if (rebuilt) Sessions.get(uri)?.let { return useStore(it) } else Sessions.close(uri)
        if (!keepsAnnotations) return useStore(Sessions.add(uri, MemoryAnnotationStore()))
        Thread {
            val opened = try {
                openStore()
            } catch (e: Exception) {
                Log.e(TAG, "annotations not available: $e")
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                // They are kept, but can't be had (the app's data cleared, say): say so,
                // or what is drawn now looks saved and is lost when the screen closes
                if (opened == null) Toast.makeText(this, R.string.readerhost_store_unavailable, Toast.LENGTH_LONG).show()
                useStore(Sessions.add(uri, opened ?: MemoryAnnotationStore()))
            }
        }.start()
    }

    /**
     * Where this document was read, kept across opens ([openPositions]); null: positions
     * aren't kept here. Called once per screen on a background thread.
     */
    protected open fun openPositions(type: DocumentType): PositionStore? = null

    /**
     * Asks the kept positions where to open, then whether the document was read further
     * elsewhere since ([PositionStore.refresh]). The view waits for the first; for the
     * second only [REFRESH_WAIT_MS] once all else is ready. An answer after that moves the
     * page, if it hasn't been moved yet: as a jump, so Go back returns. A rebuilt screen
     * keeps its own state and asks neither.
     */
    private fun loadPositions(rebuilt: Boolean) {
        Thread {
            val store = try {
                openPositions(type)
            } catch (e: Exception) {
                Log.e(TAG, "positions not available: $e")
                null
            }
            val saved = if (rebuilt || store == null) null else try {
                store.opening()
            } catch (e: Exception) {
                Log.e(TAG, "no position to open at: $e")
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                positions = store
                if (viewState == null) viewState = saved
                positionsLoaded = true
                refreshing = store != null && !rebuilt
                createView()
            }
            if (store == null || rebuilt) return@Thread
            val newer = try {
                store.refresh()
            } catch (e: Exception) {
                Log.w(TAG, "position not refreshed: $e")
                null
            }
            runOnUiThread { if (!isDestroyed) refreshed(newer) }
        }.start()
    }

    private fun refreshed(newer: Any?) {
        refreshing = false
        handler.removeCallbacks(refreshWait)
        if (newer != null) {
            if (!viewCreated) {
                viewState = ReadingPosition.moved(type, viewState, newer)
            } else if (ReadingPosition.same(ReadingPosition.of(type, viewState), openedPosition)) {
                ReadingPosition.location(type, newer)?.let {
                    bridge?.navigate(it)
                    Toast.makeText(this, R.string.readerhost_moved_to_synced, Toast.LENGTH_LONG).show()
                }
            }
        }
        createView()
    }

    private fun useStore(s: AnnotationStore) {
        store = s
        (s as? KeptAnnotationStore)?.let { kept ->
            readOnly = kept.readOnly
            kept.onWriteFailed = { Toast.makeText(this, R.string.readerhost_not_saved, Toast.LENGTH_LONG).show() }
        }
        invalidateOptionsMenu()
        createView()
    }

    /** The reader's view, once the reader has started and the annotations are loaded. */
    private fun createView() {
        val s = store ?: return
        val view = webView ?: return
        val b = bridge ?: return
        if (!initialized || !positionsLoaded) return
        if (refreshing && !refreshWaitOver) {
            if (!refreshWaitStarted) {
                refreshWaitStarted = true
                handler.postDelayed(refreshWait, REFRESH_WAIT_MS)
            }
            return
        }
        // From the state alone, as the check in refreshed(): both are the reader's own view
        openedPosition = ReadingPosition.of(type, viewState)
        viewCreated = true
        val p = Popups(this, view, b, s, readOnly)
        popups = p
        b.createView(viewOptions(s))
    }

    private fun startReader() {
        loaded = false
        initialized = false
        webView?.let { root.removeView(it); it.destroy() }
        // A new page renders as usual; onStop suspends it again if the app is hidden
        suspended = false
        // A new page starts with no history (the reader keeps it in the page)
        canGoBack = false
        canGoForward = false
        showNavChips()
        val view = ReaderWebView(ContextThemeWrapper(this, R.style.ReaderHost_ReaderPage))
        root.addView(view, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        webView = view
        val b = ReaderBridge(view, LocalContent(this, document), this)
        bridge = b
        popups = null
        b.load()
    }

    /**
     * content:// only, as the app's attachments are (FileProvider, or the folder the
     * user chose). A file:// URI would be read with the app's own rights: its private
     * files (prefs, database) could show as a "snapshot" if a screen were ever exported.
     */
    private fun openable(uri: Uri) = uri.scheme == ContentResolver.SCHEME_CONTENT

    /** The file's first bytes, or null if it can't be read (no grant, gone). */
    private fun readHead(uri: Uri): ByteArray? = try {
        val head = ByteArray(64)
        contentResolver.openInputStream(uri)?.use { input ->
            // One read() may return less than asked (a pipe from the provider), and
            // detecting an EPUB needs bytes 30-57
            var read = 0
            while (read < head.size) {
                val n = input.read(head, read, head.size - read)
                if (n < 0) break
                read += n
            }
            // An empty file, as before: nothing to show
            if (read == 0) null else head.copyOf(read)
        }
    } catch (e: Exception) {
        null
    }

    /** The provider's name for the file, else the URI's last segment. */
    private fun displayName(uri: Uri): String? {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) return it.getString(0)
            }
        } catch (e: Exception) {
            // file:// or a provider without a name column
        }
        return uri.lastPathSegment
    }

    private fun mimeType(uri: Uri): String? = try {
        contentResolver.getType(uri)
    } catch (e: Exception) {
        null
    }

    // ---- reader events ----

    override fun onEvent(event: String, params: JSONObject) {
        val b = bridge ?: return
        when (event) {
            "onInitialized" -> {
                initialized = true
                createView()
            }
            "onViewContentInitialized" -> loaded = true
            "onSaveAnnotations" -> {
                val saved = Annotations.list(params.optJSONArray("annotations")).map(Annotations::clean)
                if (BuildConfig.DEBUG) saved.forEach { Log.d(TAG, "saved: $it") }
                store?.save(saved)
                // A note just placed with the Note tool (not one coming back by undo/redo)
                if (!params.optBoolean("history")) {
                    saved.firstOrNull { Annotations.isNewNote(it) }?.let {
                        // One note per pick of the tool: with it still in hand, the next tap
                        // meant to turn the page or show the bars made another note
                        tools.clear()
                        popups?.editNewNote(it.optString("id"))
                    }
                }
            }
            "onDeleteAnnotations" -> {
                if (BuildConfig.DEBUG) Log.d(TAG, "deleted: ${params.optJSONArray("ids")}")
                store?.delete(params.optJSONArray("ids").strings())
            }
            "onChangeViewState" -> params.optJSONObject("state")?.let { state ->
                viewState = state
                // The view stats come first, so the page shown is this state's
                positions?.changed(state, ReadingPosition.of(type, state, shownPageIndex))
                // An EPUB's zoom is kept like its layout (Appearance): the next one opens at it
                if (type == DocumentType.EPUB && state.has("scale")) {
                    val scale = state.optDouble("scale", 1.0)
                    if (scale != appearance.epubScale) appearance.epubScale = scale
                }
            }
            "onChangeViewStats" -> showStats(params.optJSONObject("stats"))
            "onChangeUndoHistory" -> {
                canUndo = params.optBoolean("canUndo")
                canRedo = params.optBoolean("canRedo")
                tools.setHistory(canUndo, canRedo)
                invalidateOptionsMenu()
            }
            "onSetPageLabels" -> pageLabels = params.optJSONArray("pageLabels").strings()
            "onSetOutline" -> {
                outline = params.optJSONArray("outline")
                invalidateOptionsMenu()
            }
            "onSetSelectionPopup" -> popups?.selection(params, tools.color)
            "onSetAnnotationPopup" -> popups?.annotation(params)
            "onSetPagePopup" -> popups?.page(params, tools.color) { draw() }
            "onSelectAnnotations" -> if (params.optJSONArray("ids")?.length() == 0) popups?.dismissAnnotation()
            "onOpenLink" -> openLink(params.optString("url"))
            "onFindResult" -> showFindResult(params)
            "onRequestPassword" -> askPassword()
            "onBackdropTap" -> toggleChrome()
            "onViewContentInitializeFailed" -> Toast.makeText(this, R.string.readerhost_open_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onRendererGone() {
        // The page (and with it any half-done selection) is gone; the annotations and
        // the last view state are still here, so rebuild the view at the same place.
        Toast.makeText(this, R.string.readerhost_reader_restarted, Toast.LENGTH_LONG).show()
        popups?.dismissAll()
        startReader()
    }

    private fun viewOptions(store: AnnotationStore) = JSONObject().apply {
        put("type", type.readerType)
        put("url", LocalContent.DOCUMENT_URL)
        put("annotations", Annotations.array(store.all()))
        val state = viewState ?: if (type == DocumentType.EPUB) JSONObject() else null
        // The EPUB layout and zoom are settings, not the document's: they win over the saved state
        if (type == DocumentType.EPUB) state?.put("flowMode", appearance.epubLayout)?.put("scale", appearance.epubScale)
        state?.let { put("viewState", it) }
        // In the scrolled layout a sideways swipe scrolls a screen (reader fork ScrolledFlow)
        put("scrolledSwipe", true)
        // Notes: placed by a tap, marker after the paragraph's last word, not in the margin
        put("inlineNotes", true)
        put("colorScheme", if (isNight()) "dark" else "light")
        appearance.lightTheme?.let { put("lightTheme", it) }
        put("darkTheme", appearance.darkTheme)
        put("authorName", "")
        if (readOnly) put("readOnly", true)
        tools.tool?.let { put("tool", JSONObject().put("type", it).put("color", tools.color)) }
        // The reader fork's touch handles. PDF: it selects text from its glyph boxes and
        // draws the handles (the WebView's selection drifts from the glyphs). EPUB, HTML:
        // the same handles on a selected highlight; selection stays the WebView's
        put("touchTextSelection", "reader")
        // PDF: the first page starts below the bars and the last ends above them
        put("contentInsets", contentInsets())
        // PDF: larger images are downscaled to this once, when decoded (reader fork)
        put("maxImageArea", maxImageArea())
        // PDF: pages drawn on software canvases. On the Tab S2 (Chrome 119, Mali-T760) pages
        // drawn on GPU canvases tear and distort after long renders (reader fork)
        put("pdfHardwareCanvas", false)
    }

    /**
     * Pixels an image in a PDF may keep: 16 MP (64 MB decoded) below 4 GB of RAM (the Tab
     * S2 has 2.8), 32 MP above. Without a limit pdf.js keeps images up to the largest
     * canvas Chromium allows, hundreds of megapixels; a page is drawn at 5 MP at most
     * on mobile, so the cap shows only at deep zoom into a large scan. Only with the
     * pdf.js fork, which downscales without a full-size copy first (mozilla 2d9bc3762)
     */
    private fun maxImageArea(): Int {
        val memory = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        return if (memory.totalMem < 4L * 1024 * 1024 * 1024) 4096 * 4096 else 8192 * 4096
    }

    /** The bars' cover of the page (Chrome.pageInsets) in the page's CSS px. */
    private fun contentInsets(): JSONObject {
        val (top, bottom) = chrome.pageInsets()
        val density = resources.displayMetrics.density
        return JSONObject().put("top", top / density).put("bottom", bottom / density)
    }

    private fun showStats(stats: JSONObject?) {
        stats ?: return
        val back = stats.optBoolean("canNavigateBack")
        val forward = stats.optBoolean("canNavigateForward")
        if (back != canGoBack || forward != canGoForward) {
            canGoBack = back
            canGoForward = forward
            showNavChips()
        }
        if (type == DocumentType.PDF) shownPageIndex = stats.optInt("pageIndex", -1).takeIf { it >= 0 }
        val p = PagePosition.from(stats, type)
        if (position?.count != p.count) invalidateOptionsMenu()
        position = p
        pageSubtitle = describe(p)
        if (searchItem?.isActionViewExpanded != true) actionBar?.subtitle = pageSubtitle
        // Turning the page (or scrolling past one) goes back to fullscreen, as in other
        // readers: the bars over the page are for a moment's control, not for reading.
        // Not while annotating or searching, which use them
        val position = "${stats.optInt("pageIndex", -1)}/${stats.optInt("sectionScreenIndex", -1)}"
        val moved = lastPosition != null && position != lastPosition
        lastPosition = position
        // Nor after Back or Forward (NavChips), which may well be tapped again
        val fromChips = System.currentTimeMillis() < navMoveUntil
        if (moved && !fromChips && !tools.open && searchItem?.isActionViewExpanded != true) chrome.hide()
    }

    /** The reading position last reported, to notice a page turn */
    private var lastPosition: String? = null

    /** "Page 4 of 14"; an EPUB "23%", or "p. 45 · 23%" when it has print pages. */
    private fun describe(p: PagePosition): String? {
        val label = p.label
        if (p.kind == PagePosition.Kind.PAGE) {
            return if (label != null && p.count > 0) getString(R.string.readerhost_page_of, label, p.count) else null
        }
        val page = if (p.kind == PagePosition.Kind.PRINT_PAGE && label != null) getString(R.string.readerhost_print_page, label) else null
        val percent = p.percent?.let { getString(R.string.readerhost_book_percent, it) }
        return listOfNotNull(page, percent).joinToString(" · ").ifEmpty { null }
    }

    private fun showFindResult(result: JSONObject) {
        val total = result.optInt("total", -1)
        if (total < 0) return
        actionBar?.subtitle = if (total == 0) getString(R.string.readerhost_search_none)
        else getString(R.string.readerhost_search_result, result.optInt("index", 0) + 1, total)
    }

    private fun toggleChrome() {
        // The search field and its arrows are in the action bar
        if (searchItem?.isActionViewExpanded == true) return
        chrome.toggle()
    }

    /** The part of the screen the bars leave free, top and bottom, screen coordinates (Popups). */
    fun clearArea(): Pair<Int, Int> {
        val container = findViewById<View>(R.id.reader_container)
        val loc = IntArray(2).also { container.getLocationOnScreen(it) }
        return Pair(loc[1] + chrome.clearTop(), loc[1] + chrome.clearBottom())
    }

    private fun openLink(url: String) {
        // Schemes are case-insensitive: "HTTPS:" is a link too
        val uri = Uri.parse(url).normalizeScheme()
        if (uri.scheme !in listOf("http", "https", "mailto")) return
        dialogs.ask(this, isNight(), getString(R.string.readerhost_open_link), url, null, getString(R.string.readerhost_open), {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, R.string.readerhost_no_app, Toast.LENGTH_SHORT).show()
            }
            true
        })
    }

    /**
     * Asks where to go (GoTo): a PDF's page, an EPUB's print page, else how far into the
     * book. Starts at where the reader is; a page that isn't there is said under the field.
     */
    private fun goTo() {
        val p = position ?: return
        val byPercent = type == DocumentType.EPUB && p.kind == PagePosition.Kind.LOCATION
        val printPage = p.kind == PagePosition.Kind.PRINT_PAGE
        val field = EditText(this).apply {
            inputType = if (byPercent) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            hint = when {
                byPercent -> getString(R.string.readerhost_go_to_percent_hint)
                printPage -> getString(R.string.readerhost_go_to_print_hint)
                else -> getString(R.string.readerhost_go_to_page_hint, p.count)
            }
            setText(if (byPercent) p.percent?.toString() else p.label)
            selectAll()
        }
        dialogs.ask(this, isNight(), getString(R.string.readerhost_go_to_page), null, field, getString(R.string.readerhost_go), {
            val text = field.text.toString()
            val location = when {
                byPercent -> GoTo.percent(text, p.count)
                printPage -> GoTo.printPage(text)
                else -> GoTo.pdf(text, pageLabels, p.count)
            }
            if (location == null) {
                field.error = getString(R.string.readerhost_no_such_page)
                false
            } else {
                bridge?.navigate(location)
                true
            }
        })
    }

    private fun askPassword() {
        val field = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        dialogs.ask(
            this, isNight(), getString(R.string.readerhost_password_title), null, field, getString(R.string.readerhost_open),
            onAction = { bridge?.enterPassword(field.text.toString()); true },
            onCancel = { finish() }, cancelable = false,
        )
    }

    // ---- tools ----

    /** The page popup's Draw: the ink tool in hand, the tool strip open to show it. */
    private fun draw() {
        tools.open = true
        tools.select("ink")
        invalidateOptionsMenu()
        navChips.place()
    }

    private fun onToolChanged(tool: String?, color: String) {
        val b = bridge ?: return
        if (tool == null) b.clearTool() else b.setTool(tool, color.takeIf { tool != "eraser" })
    }

    private fun onUndo() = bridge?.undo()
    private fun onRedo() = bridge?.redo()

    // ---- menu ----

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.readerhost_reader, menu)
        val item = menu.findItem(R.id.search)
        searchItem = item
        val search = item.actionView as SearchView
        search.queryHint = getString(R.string.readerhost_search_hint)
        search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String): Boolean {
                if (query.isNotBlank()) bridge?.search(query)
                search.clearFocus()
                return true
            }

            override fun onQueryTextChange(newText: String) = false
        })
        item.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
            override fun onMenuItemActionExpand(item: MenuItem): Boolean {
                // The search has the bar to itself: the tool strip goes with the other buttons
                if (started && tools.open) tools.open = false
                invalidateOptionsMenu()
                // (isActionViewExpanded turns once this returns)
                showNavChips(searching = true)
                return true
            }
            override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
                bridge?.closeSearch()
                actionBar?.subtitle = pageSubtitle
                invalidateOptionsMenu()
                showNavChips(searching = false)
                return true
            }
        })
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        // While searching the bar holds the field and its arrows only: on a phone the other
        // buttons squeezed the field, and the menu's entries have nothing to do with it
        val searching = searchItem?.isActionViewExpanded == true
        menu.findItem(R.id.find_next).isVisible = searching
        menu.findItem(R.id.find_previous).isVisible = searching
        menu.findItem(R.id.contents).apply { isVisible = !searching; isEnabled = (outline?.length() ?: 0) > 0 }
        menu.findItem(R.id.annotate).apply {
            setTitle(if (started && tools.open) R.string.readerhost_hide_annotation_tools else R.string.readerhost_show_annotation_tools)
            isVisible = !searching && store != null && !readOnly
        }
        menu.findItem(R.id.appearance).apply { isVisible = !searching; isEnabled = started }
        menu.findItem(R.id.go_to).isVisible = !searching && started && type != DocumentType.SNAPSHOT && (position?.count ?: 0) > 0
        menu.findItem(R.id.annotations).apply { isVisible = !searching; isEnabled = store != null }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val b = bridge
        when (item.itemId) {
            android.R.id.home -> finish()
            R.id.annotate -> {
                tools.open = !tools.open
                invalidateOptionsMenu()
                navChips.place()
            }
            R.id.find_next -> b?.findNext()
            R.id.find_previous -> b?.findPrevious()
            R.id.go_to -> goTo()
            R.id.contents -> outline?.let { Dialogs.outline(this, it) { location -> b?.navigate(location) } }
            R.id.annotations -> store?.let { s -> Dialogs.annotations(this, s.all(), onSelect = { b?.select(it) }, onCopy = ::copyAnnotations) }
            R.id.appearance -> Dialogs.appearance(
                this, appearance, getString(appearanceScope()), isNight(), onTheme = { b?.setTheme(it) }, onScheme = ::recreate,
                onLayout = if (type == DocumentType.EPUB) { mode -> b?.setFlowMode(mode) } else null,
            )
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    /** The chips over the page (NavChips) for where the reader's history can go now. */
    private fun showNavChips(searching: Boolean = searchItem?.isActionViewExpanded == true) {
        if (started) navChips.show(canGoBack, canGoForward, searching)
    }

    // Back and Forward keep the bars as they are (showStats): the chips under them would
    // move away from a finger about to tap again
    private fun navigateBack() {
        navMoveUntil = System.currentTimeMillis() + NAV_MOVE_MS
        bridge?.navigateBack()
    }

    private fun navigateForward() {
        navMoveUntil = System.currentTimeMillis() + NAV_MOVE_MS
        bridge?.navigateForward()
    }

    private fun appearanceScope() = when {
        !appearance.carryOver -> R.string.readerhost_appearance_document
        type == DocumentType.EPUB -> R.string.readerhost_appearance_epubs
        type == DocumentType.SNAPSHOT -> R.string.readerhost_appearance_snapshots
        else -> R.string.readerhost_appearance_pdfs
    }

    /** All annotations as the reader's JSON, for checking what would be stored. */
    private fun copyAnnotations() {
        val json = Annotations.array(Annotations.sorted(store?.all() ?: return)).toString(2)
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("annotations", json))
        Toast.makeText(this, R.string.readerhost_copied, Toast.LENGTH_SHORT).show()
    }

    // ---- lifecycle ----

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        popups?.dismissAll()
        // configChanges keeps the page through rotation and night mode; a night mode
        // change we follow needs the window's theme too
        if (appearance.scheme == Appearance.AUTO && isNight() != nightShown) recreate()
    }

    // Memory. On Android 7 the WebView renders in the app's own process, so a page that
    // runs out of memory ends the app; there is no renderer-gone callback to recover from.
    // Leaving the screen keeps only the visible pages (no visible effect on return); a
    // minute in the background drops those too, and they render again on return

    override fun onStart() {
        super.onStart()
        handler.removeCallbacks(suspend)
        if (suspended) {
            suspended = false
            bridge?.setSuspended(false)
        }
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        positions?.leave()
        bridge?.trimMemory()
        handler.postDelayed(suspend, SUSPEND_AFTER_MS)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // RUNNING_LOW and _CRITICAL come while the reader is on screen
        // (UI_HIDDEN follows onStop, which has trimmed already)
        if (level >= TRIM_MEMORY_RUNNING_LOW && level < TRIM_MEMORY_UI_HIDDEN) bridge?.trimMemory()
        // BACKGROUND and above come only while the app is in the background, on the list of
        // processes to end: don't wait the minute
        if (level >= TRIM_MEMORY_BACKGROUND && !suspended) {
            handler.removeCallbacks(suspend)
            suspend.run()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        viewState?.let { outState.putString(STATE_VIEW, it.toString()) }
    }

    /**
     * Back closes a popup, then the search, then puts the tool down, then leaves. (With
     * the callback below, Android 13+ no longer lets the action bar close its search.)
     */
    private fun back() {
        if (popups?.back() == true) return
        if (searchItem?.isActionViewExpanded == true) {
            searchItem?.collapseActionView()
            return
        }
        if (started && tools.tool != null) {
            tools.clear()
            return
        }
        finish()
    }

    @Deprecated("Android 13+ goes through the OnBackInvokedCallback in onCreate")
    override fun onBackPressed() = back()

    override fun onDestroy() {
        handler.removeCallbacks(suspend)
        handler.removeCallbacks(refreshWait)
        if (isFinishing && ::document.isInitialized) store?.let { Sessions.close(document, it) }
        popups?.dismissAll()
        webView?.destroy()
        webView = null
        bridge = null
        super.onDestroy()
    }

    private fun isNight() = appearance.isNight(followedNight(resources.configuration))

    /**
     * Whether the "As the app" scheme is dark: by default as the device ([config]); the app
     * overrides it with its own theme setting.
     */
    protected open fun followedNight(config: Configuration) =
        (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Where on screen a rect from the page (CSS px in the WebView) lies. */
    fun screenRect(rect: JSONArray?): Rect? {
        val view = webView ?: return null
        if (rect == null || rect.length() < 4) return null
        val density = resources.displayMetrics.density
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return Rect(
            loc[0] + (rect.optDouble(0) * density).toInt(), loc[1] + (rect.optDouble(1) * density).toInt(),
            loc[0] + (rect.optDouble(2) * density).toInt(), loc[1] + (rect.optDouble(3) * density).toInt(),
        )
    }

    companion object {
        private const val STATE_VIEW = "viewState"
        /** As the desktop reader suspends a hidden tab (SUSPEND_WHEN_HIDDEN_AFTER). */
        private const val SUSPEND_AFTER_MS = 60_000L
        /** How long after Back or Forward a page change counts as theirs (a PDF's settles in a moment) */
        private const val NAV_MOVE_MS = 1500L
        /**
         * How long the view waits for a position from elsewhere once all else is ready.
         * Short: the reader's own start takes a second or two, and the network question
         * goes out at the same time, so it is usually in by then.
         */
        private const val REFRESH_WAIT_MS = 1000L
        private const val TAG = "ReaderHost"
    }
}

fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { getString(it) }
