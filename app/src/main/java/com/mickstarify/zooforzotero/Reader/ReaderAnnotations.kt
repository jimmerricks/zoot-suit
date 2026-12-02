package com.mickstarify.zooforzotero.Reader

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationStore
import com.mickstarify.zooforzotero.riot.KeptAnnotationStore
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The annotations of attachment [attachmentKey] in library [group], for the built-in
 * reader: read from the database once, at the start (Riot's ZootSuitStore, without the
 * provider in between), then held here; each save and deletion is written through at
 * once, in order, on a thread of its own (a transaction may wait for a sync's), so a crash
 * loses at most the annotation in progress. Uploaded at the next sync. [readOnly] (a
 * group's: their edits aren't uploaded) shows them and writes nothing.
 */
class ReaderAnnotations private constructor(
    private val store: AnnotationStore,
    private val group: Int,
    private val attachmentKey: String,
    override val readOnly: Boolean,
    loaded: List<JSONObject>,
) : KeptAnnotationStore {
    override var onWriteFailed: () -> Unit = {}

    // One thread, so writes reach the database in the order they were made; it ends when idle
    private val writer = ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue())
    private val main = Handler(Looper.getMainLooper())
    private val gson = Gson()

    private val byId = LinkedHashMap<String, JSONObject>().apply { loaded.forEach { put(it.getString("id"), it) } }

    override fun all() = byId.values.toList()
    override fun get(id: String) = byId[id]

    override fun save(annotations: List<JSONObject>) {
        for (a in annotations) byId[a.getString("id")] = a
        if (readOnly) return
        // org.json → Gson by text: the store works in Zotero's Gson objects
        val converted = annotations.map { gson.fromJson(it.toString(), JsonObject::class.java) }
        write("save") { store.save(group, attachmentKey, converted) }
    }

    override fun delete(ids: List<String>) {
        for (id in ids) byId.remove(id)
        if (readOnly) return
        write("delete") { store.delete(group, attachmentKey, ids) }
    }

    private fun write(what: String, change: () -> Int) {
        writer.execute {
            try {
                Log.d("zotero", "reader: $what of ${change()} annotations on $attachmentKey")
            } catch (e: Exception) {
                Log.e("zotero", "reader: the $what on $attachmentKey failed: $e")
                main.post { onWriteFailed() }
            }
        }
    }

    companion object {
        /** Reads the attachment's annotations: blocking, call it off the main thread. */
        fun open(store: AnnotationStore, group: Int, attachmentKey: String, readOnly: Boolean) = ReaderAnnotations(
            store, group, attachmentKey, readOnly,
            store.forReader(group, attachmentKey, readOnly).map { JSONObject(it.toString()) },
        )
    }
}
