package com.mickstarify.zooforzotero.readerhost

import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Where "Go to page" takes the reader: a location for ReaderBridge.navigate, or null when
 * the document has no such page. The reader records the jump in its history, so Back
 * returns from it.
 *
 * What is asked for follows the document's own numbering (PagePosition): a PDF's page
 * label as printed ("iv", "12") or its page number counting from 1, a label winning, as
 * in Zotero; an EPUB's print page when it carries them; otherwise how far into the book,
 * as a percentage, as the reader's bar shows it.
 */
object GoTo {
    /** [labels]: the PDF's page labels by index (may be empty); [count]: its pages. */
    fun pdf(input: String, labels: List<String>, count: Int): JSONObject? {
        val wanted = input.trim()
        if (wanted.isEmpty()) return null
        val labelled = labels.indexOf(wanted)
        val index = if (labelled >= 0) labelled else wanted.toIntOrNull()?.minus(1)
        return index?.takeIf { it in 0 until count }?.let { JSONObject().put("pageIndex", it) }
    }

    /** An EPUB's print page, by its label; whether the book has it, only the reader knows. */
    fun printPage(input: String): JSONObject? =
        input.trim().takeIf { it.isNotEmpty() }?.let { JSONObject().put("pageNumber", it) }

    /**
     * An EPUB [input] percent of the way in: the location (one every 1,800 characters,
     * [count] of them) at that share. "45" or "45%".
     */
    fun percent(input: String, count: Int): JSONObject? {
        val percent = input.trim().removeSuffix("%").trim().toDoubleOrNull() ?: return null
        if (percent !in 0.0..100.0 || count <= 0) return null
        val index = (percent * count / 100).roundToInt().coerceAtMost(count - 1)
        return JSONObject().put("pageIndex", index)
    }
}
