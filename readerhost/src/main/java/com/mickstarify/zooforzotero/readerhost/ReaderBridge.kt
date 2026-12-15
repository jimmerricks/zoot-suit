package com.mickstarify.zooforzotero.readerhost

import android.annotation.SuppressLint
import android.net.Uri
import android.util.Base64
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * Talks to zotero/reader's Android view (reader/src/index.android.js) in a WebView.
 * The page posts JSON over a MessagePort ({handlerName, message: {event, params}});
 * we call its window functions, passing JSON either inline or base64-encoded where the
 * page decodes it (createView, addAnnotation, navigate, search, …).
 */
class ReaderBridge(
    private val webView: WebView,
    private val content: LocalContent,
    private val listener: Listener,
) {
    interface Listener {
        /** Every `textHandler` event: onInitialized, onSaveAnnotations, onSetOutline, … */
        fun onEvent(event: String, params: JSONObject)
        /** The WebView's renderer died; the view is gone and must be rebuilt. */
        fun onRendererGone()
    }

    private var port: WebMessagePort? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun load() {
        webView.settings.apply {
            javaScriptEnabled = true
            // Everything comes through LocalContent; no file:// or content:// from the page
            allowFileAccess = false
            allowContentAccess = false
            // Nothing from the network either: the app has the INTERNET permission (it
            // syncs), but a document's loads LocalContent doesn't answer (it 404s them)
            // stop here too. Requests LocalContent answers are served before this applies
            blockNetworkLoads = true
            domStorageEnabled = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (BuildConfig.DEBUG) Log.d(TAG, "console: ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                return true
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                content.response(request.url)
                    // anything else (a snapshot's remote image, say) gets nothing
                    ?: WebResourceResponse("text/plain", null, 404, "Not Found", emptyMap(), null)

            // Links inside the document come as onOpenLink; nothing navigates the page itself
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun onPageFinished(view: WebView, url: String) {
                if (url != LocalContent.VIEW_URL || port != null) return
                val (ours, theirs) = webView.createWebMessageChannel()
                ours.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(port: WebMessagePort, message: WebMessage) = receive(message.data)
                })
                port = ours
                webView.postWebMessage(WebMessage("initPort", arrayOf(theirs)), Uri.parse(LocalContent.ORIGIN))
            }

            // Android 8+ only. Before it (the Tab S2's 7.0) the WebView renders in the app's
            // own process by default: a renderer crash takes the app down with it, so there is
            // no dead page to recover, and nothing to switch off there
            @android.annotation.TargetApi(26)
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Log.w(TAG, "renderer gone, crashed=${detail.didCrash()}")
                port = null
                listener.onRendererGone()
                return true
            }
        }
        webView.loadUrl(LocalContent.VIEW_URL)
    }

    private fun receive(data: String?) {
        val body = try {
            JSONObject(data ?: return)
        } catch (e: Exception) {
            Log.w(TAG, "unreadable message", e)
            return
        }
        when (body.optString("handlerName")) {
            "logHandler" -> if (BuildConfig.DEBUG) Log.d(TAG, "reader: ${body.opt("message")}")
            "textHandler" -> {
                val message = body.optJSONObject("message") ?: return
                listener.onEvent(message.optString("event"), message.optJSONObject("params") ?: JSONObject())
            }
        }
    }

    // ---- calls into the page ----

    fun createView(options: JSONObject) = call("createView('${b64(options.toString())}')")

    fun setTool(type: String, color: String?) = call(
        "setTool(${JSONObject().put("type", type).apply { if (color != null) put("color", color) }})"
    )

    fun clearTool() = call("clearTool()")

    fun addAnnotation(annotation: JSONObject) =
        call("addAnnotation({ annotation: '${b64(annotation.toString())}' })")

    /**
     * A note for the text selection: on its paragraph (EPUB, snapshot) or over the selected
     * word (PDF); the selection goes. Comes back as a new note (onSaveAnnotations).
     */
    fun addNoteToSelection(color: String) =
        call("addNoteToSelection({ color: ${JSONObject.quote(color)} })")

    /**
     * A text box at [position]'s point (PDF; the page popup's position), its inline editor
     * focused. Comes back as a new text annotation (onSaveAnnotations).
     */
    fun addTextAt(position: JSONObject, color: String) =
        call("addTextAt({ position: $position, color: ${JSONObject.quote(color)} })")

    /** Drops the text selection (the reader fork's window.clearSelection). */
    fun clearSelection() = call("clearSelection()")

    /** Changes some properties (id plus the changed ones); goes into the undo history. */
    fun editAnnotation(change: JSONObject) =
        call("editAnnotation({ annotation: '${b64(change.toString())}' })")

    fun deleteAnnotations(ids: List<String>) =
        call("deleteAnnotations({ ids: '${b64(JSONArray(ids).toString())}' })")

    fun select(id: String) = call("select(${JSONObject().put("key", id).put("centerInDocument", true)})")

    fun navigate(location: JSONObject) = call("navigate({ location: '${b64(location.toString())}' })")

    /** Back and forward through the places jumped between (the reader's own history). */
    fun navigateBack() = call("navigateBack()")
    fun navigateForward() = call("navigateForward()")

    fun undo() = call("undo()")
    fun redo() = call("redo()")

    fun search(term: String) = call("search({ term: '${b64(term)}' })")
    fun findNext() = call("window._view && window._view.findNext()")
    fun findPrevious() = call("window._view && window._view.findPrevious()")
    fun closeSearch() = call("window._view && window._view.find()")

    fun enterPassword(password: String) = call("enterPassword({ password: '${b64(password)}' })")

    fun setColorScheme(dark: Boolean) =
        call("window._view && window._view.setColorScheme('${if (dark) "dark" else "light"}')")

    /** One of the reader's DEFAULT_THEMES ids (dark, black, snow, sepia), or null for none. */
    fun setTheme(themeId: String?) =
        call("window._view && window._view.setTheme(${if (themeId == null) "null" else JSONObject.quote(themeId)})")

    /** PDF: room for the bars before the first page and after the last, in CSS px. */
    fun setContentInsets(insets: JSONObject) = call("setContentInsets($insets)")

    /** EPUB: "paginated" or "scrolled"; the reader keeps the place. */
    fun setFlowMode(mode: String) = call("setFlowMode({ mode: ${JSONObject.quote(mode)} })")

    /** Keep only the visible pages and drop the worker's decoded fonts and images. */
    fun trimMemory() = call("window.trimMemory && trimMemory()")

    /** true: no rendered pages at all while the reader is hidden; false: render the visible ones. */
    fun setSuspended(suspended: Boolean) = call("window.setSuspended && setSuspended($suspended)")

    private fun call(js: String) = webView.evaluateJavascript(js, null)

    private fun b64(text: String) = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)

    companion object {
        private const val TAG = "ReaderHost"
    }
}
