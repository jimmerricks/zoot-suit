package com.mickstarify.zooforzotero.Reader

import android.util.Log
import com.mickstarify.zooforzotero.riot.DocumentType
import com.mickstarify.zooforzotero.riot.PositionStore
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The reading position of one attachment ([attachmentKey] in library [group], a [type])
 * for the reader screen showing it. The reader reports its view state as it scrolls
 * (debounced to 300 ms); each is written on a thread of its own, the latest only when
 * several come while one waits.
 */
class AttachmentPositions(
    private val positions: ReadingPositions,
    private val group: Int,
    private val attachmentKey: String,
    private val type: DocumentType,
) : PositionStore {
    // One thread, so states are written in the order they came; it ends when idle
    private val writer = ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue())

    @Volatile
    private var latest: JSONObject? = null
    private val writeQueued = AtomicBoolean(false)

    override fun opening(): JSONObject? = positions.opening(group, attachmentKey, type)

    override fun refresh(): Any? = null

    override fun changed(state: JSONObject) {
        latest = state
        if (!writeQueued.compareAndSet(false, true)) return
        writer.execute {
            writeQueued.set(false)
            val state = latest ?: return@execute
            try {
                positions.changed(group, attachmentKey, type, state)
            } catch (e: Exception) {
                Log.e("zotero", "reader: the position of $attachmentKey wasn't kept: $e")
            }
        }
    }

    override fun leave() {}
}
