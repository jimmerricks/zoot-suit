package com.mickstarify.zooforzotero.readerhost

import org.json.JSONArray
import org.json.JSONObject

/**
 * Where a document is being read, in the form Zotero keeps for each attachment and syncs
 * between devices (the setting `lastPageIndex_<library>_<key>`; Zotero desktop's
 * reader.js, `_getStateLastPageIndex`): a PDF's page index (an integer), an EPUB's CFI (a
 * string), a snapshot's scroll position as a percentage (a number). The reader's view
 * state holds more (the scroll inside a page, the zoom); this is the part another device
 * can use.
 *
 * Positions are Int, String or Double here, and JSON text ([toJson]) where they are kept.
 */
object ReadingPosition {
    /**
     * [state]'s position, or null when it has none. For a PDF, [shownPageIndex] when known:
     * the page the reader's bar names (the most visible one, from its view stats). The
     * state's own pageIndex is the page at the very top of the view, which here is the
     * end of the page before while the top is kept clear for the bars (contentInsets):
     * a PDF opened at page 33 would say 32, and drift back a page at each open.
     */
    fun of(type: DocumentType, state: JSONObject?, shownPageIndex: Int? = null): Any? {
        state ?: return null
        return when (type) {
            DocumentType.PDF -> shownPageIndex?.takeIf { it >= 0 } ?: wholeNumber(state.opt("pageIndex"))
            DocumentType.EPUB -> state.optString("cfi").ifEmpty { null }
            DocumentType.SNAPSHOT -> (state.opt("scrollYPercent") as? Number)?.toDouble()
        }
    }

    /**
     * [state] (null: none yet) moved to [position], read elsewhere. What still applies is
     * kept, as Zotero desktop does: a PDF drops its scroll inside the old page and an EPUB
     * its offset from the old CFI; zoom, layout and the rest stay. [state] itself when
     * [position] isn't one for this type (a PDF's must be a whole number, as Zotero checks).
     */
    fun moved(type: DocumentType, state: JSONObject?, position: Any): JSONObject? {
        val moved = JSONObject(state?.toString() ?: "{}")
        when (type) {
            DocumentType.PDF -> {
                moved.put("pageIndex", wholeNumber(position) ?: return state)
                moved.remove("top")
                moved.remove("left")
            }
            DocumentType.EPUB -> {
                moved.put("cfi", position as? String ?: return state)
                moved.remove("cfiElementOffset")
            }
            DocumentType.SNAPSHOT -> moved.put("scrollYPercent", (position as? Number)?.toDouble() ?: return state)
        }
        return moved
    }

    /**
     * Where ReaderBridge.navigate takes an open document to [position]; null where the
     * reader can't go by it (a snapshot's percentage: it scrolls by pixels).
     */
    fun location(type: DocumentType, position: Any): JSONObject? = when (type) {
        DocumentType.PDF -> wholeNumber(position)?.let { JSONObject().put("pageIndex", it) }
        // The view state's CFI is shortened (no "epubcfi(…)" around it), and so is the one
        // Zotero keeps; navigate takes a page label unless it is wrapped (reader cfi.ts)
        DocumentType.EPUB -> (position as? String)?.takeIf { it != EPUB_START }?.let {
            val cfi = if (it.startsWith("epubcfi(") && it.endsWith(")")) it else "epubcfi($it)"
            JSONObject().put("pageNumber", cfi)
        }
        DocumentType.SNAPSHOT -> null
    }

    /** Whether two positions are the same place: 3 and 3.0 are. */
    fun same(a: Any?, b: Any?): Boolean =
        if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b

    /** [position] as JSON text: 12, 42.5, "epubcfi(…)". A whole number has no ".0". */
    fun toJson(position: Any): String {
        val value = if (position is Number && wholeNumber(position) != null) position.toLong() else position
        return JSONArray().put(value).toString().removePrefix("[").removeSuffix("]")
    }

    /** A position from [toJson]'s text (or Zotero's), or null if it is none. */
    fun fromJson(json: String?): Any? {
        json ?: return null
        val value = runCatching { JSONArray("[$json]").get(0) }.getOrNull() ?: return null
        return when (value) {
            is String -> value
            is Number -> wholeNumber(value) ?: value.toDouble()
            else -> null
        }
    }

    /** An EPUB's state before its first mapped place: the start, no CFI to go to. */
    private const val EPUB_START = "_start"

    private fun wholeNumber(value: Any?): Int? {
        val n = (value as? Number)?.toDouble() ?: return null
        return if (n == Math.floor(n) && !n.isInfinite() && n >= 0 && n <= Int.MAX_VALUE) n.toInt() else null
    }
}

/**
 * Where documents were being read, kept across opens by the app's subclass of
 * ReaderActivity (openPositions) for its attachments. Positions here are the reader's view
 * states; ReadingPosition gives the part other devices share.
 */
interface PositionStore {
    /** The view state to open at, or null for the document's start. Blocking: called off the main thread. */
    fun opening(): JSONObject?

    /**
     * Whether the document has been read elsewhere since (Zotero, another device): the
     * position (ReadingPosition) to move to, or null. Blocking and perhaps slow (the
     * network): called off the main thread after [opening], and the reader opens without
     * waiting long for it.
     */
    fun refresh(): Any?

    /**
     * The reader's view state now, and its [position] (ReadingPosition.of). On the main
     * thread, as it scrolls: keep it cheap.
     */
    fun changed(state: JSONObject, position: Any?)

    /** The screen is hidden or closing: a moment to pass the position on. */
    fun leave()
}
