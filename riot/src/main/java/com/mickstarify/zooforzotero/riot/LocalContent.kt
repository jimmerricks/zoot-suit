package com.mickstarify.zooforzotero.riot

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Serves the WebView everything it loads, from one made-up https origin (the host
 * WebViewAssetLoader reserves for this): the reader from the APK's assets under
 * /reader/, the open document under /document/. Nothing else answers, and the WebView
 * blocks network loads (ReaderBridge), so a document's requests can't reach the network,
 * in Zoot Suit (which has the INTERNET permission) as in Riot (which hasn't). A
 * preconnect or DNS lookup isn't a request and passes both: the reader fork drops
 * resource-hint links from snapshots and EPUBs (docs/reader-stack.md in Zoot Suit).
 *
 * The document is offered in byte ranges when its provider gives a file (not a pipe):
 * pdf.js then fetches the parts the first page needs at once (the rest follows) into one
 * buffer of the file's size, instead of reading the whole stream before it starts and
 * copying it into one. The WebView itself answers a Range: it skips the stream we return
 * to the range's start and stops at its end (and sets Content-Length from available()),
 * so the response stays the whole file, 200.
 */
class LocalContent(private val context: Context, private val document: Uri) {

    fun response(url: Uri): WebResourceResponse? {
        if (url.scheme != "https" || url.host != HOST) return null
        val path = url.path ?: return notFound()
        return try {
            when {
                path.startsWith(READER_PATH) -> {
                    val asset = path.removePrefix("/").let { if (it.contains("..")) throw FileNotFoundException(it) else it }
                    ok(mimeType(asset), context.assets.open(asset))
                }
                path == DOCUMENT_PATH -> document()
                else -> notFound()
            }
        } catch (e: FileNotFoundException) {
            notFound()
        } catch (e: SecurityException) {
            // the opener's read grant ended (it was revoked, or the opener's task died)
            WebResourceResponse("text/plain", null, 403, "Forbidden", HEADERS, null)
        }
    }

    /**
     * Whether the document is a file (a size, can seek), not a pipe. Asked on the
     * WebView's request thread, the first time the document is.
     */
    private val seekable by lazy {
        try {
            context.contentResolver.openFileDescriptor(document, "r")?.use { it.statSize >= 0 } == true
        } catch (e: Exception) {
            false
        }
    }

    private fun document(): WebResourceResponse {
        val stream = context.contentResolver.openInputStream(document) ?: throw FileNotFoundException(document.toString())
        return WebResourceResponse("application/octet-stream", null, 200, "OK",
            if (seekable) HEADERS + ("Accept-Ranges" to "bytes") else HEADERS, stream)
    }

    private fun ok(mimeType: String, stream: InputStream) =
        WebResourceResponse(mimeType, if (mimeType.startsWith("text/") || mimeType.endsWith("javascript")) "utf-8" else null,
            200, "OK", HEADERS, stream)

    private fun notFound() = WebResourceResponse("text/plain", null, 404, "Not Found", HEADERS, null)

    companion object {
        const val HOST = "appassets.androidplatform.net"
        const val ORIGIN = "https://$HOST"
        private const val READER_PATH = "/reader/"
        private const val DOCUMENT_PATH = "/document"
        const val VIEW_URL = "$ORIGIN${READER_PATH}view.html"
        const val DOCUMENT_URL = "$ORIGIN$DOCUMENT_PATH"

        // Workers and ES modules (pdf.js) are fetched with CORS checks against the page's
        // own origin, which this is; the header just keeps the WebView from caching.
        private val HEADERS = mapOf("Cache-Control" to "no-store")

        /** ES modules (pdf.js's .mjs) must be served as JavaScript or Chrome refuses them. */
        fun mimeType(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
            "html" -> "text/html"
            "js", "mjs" -> "text/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "wasm" -> "application/wasm"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "pfb" -> "application/x-font-type1"
            "ftl", "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}
