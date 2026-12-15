package com.mickstarify.zooforzotero.readerhost

import android.net.Uri

/**
 * Each open document's annotation store, for as long as the process lives: it survives
 * the screen being rebuilt (scheme change, renderer restart). A kept store
 * (KeptAnnotationStore) has them in the app's database as well; others are only here,
 * until the screen finishes and drops its document's store.
 */
object Sessions {
    private val stores = HashMap<Uri, AnnotationStore>()

    fun get(document: Uri): AnnotationStore? = stores[document]

    /** Keeps [store] for [document], unless one is kept already (a screen rebuilt while
     *  its store loaded): returns the one kept. */
    fun add(document: Uri, store: AnnotationStore): AnnotationStore = stores.getOrPut(document) { store }

    /** Drops [document]'s store; only if it is [store], when one is given (another
     *  screen may have opened the document since and keep its own). */
    fun close(document: Uri, store: AnnotationStore? = null) {
        if (store == null) stores.remove(document) else stores.remove(document, store)
    }
}
