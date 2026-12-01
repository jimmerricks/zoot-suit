package com.mickstarify.zooforzotero.ZoteroStorage.Annotations

/** AnnotationProvider's pages: what one Binder call carries. */
object AnnotationPages {
    /**
     * The page of [all] (annotations as JSON objects) from [from]: a JSON array of as many
     * as fit in [maxChars] (at least one), and the next page's offset, or -1 after the last.
     */
    fun page(all: List<String>, from: Int, maxChars: Int): Pair<String, Int> {
        val page = StringBuilder("[")
        var next = from.coerceAtLeast(0)
        // +2: the comma before it and the closing bracket
        while (next < all.size && (page.length == 1 || page.length + all[next].length + 2 <= maxChars)) {
            if (page.length > 1) page.append(',')
            page.append(all[next++])
        }
        return page.append(']').toString() to (if (next < all.size) next else -1)
    }
}
