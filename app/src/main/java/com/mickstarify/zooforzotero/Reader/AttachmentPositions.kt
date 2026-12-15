package com.mickstarify.zooforzotero.Reader

import android.util.Log
import com.mickstarify.zooforzotero.readerhost.DocumentType
import com.mickstarify.zooforzotero.readerhost.PositionStore
import com.mickstarify.zooforzotero.readerhost.ReadingPosition
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The reading position of one attachment ([attachmentKey] in library [group], a [type])
 * for the reader screen showing it. The reader reports its view state as it scrolls
 * (debounced to 300 ms); each is written on a thread of its own, the latest only when
 * several come while one waits. With [sync], Zotero is asked for a newer position as the
 * document opens, and this device's is sent when the screen is left (after the writes
 * before it, on the same thread).
 */
class AttachmentPositions(
    private val positions: ReadingPositions,
    private val group: Int,
    private val attachmentKey: String,
    private val type: DocumentType,
    private val sync: ReadingPositionSync? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : PositionStore {
    // One thread, so states are written in the order they came; it ends when idle
    private val writer = ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue())

    @Volatile
    private var latest: Pair<JSONObject, Any?>? = null
    private val writeQueued = AtomicBoolean(false)

    /** When the document was opened: Zotero's position asked for then counts as known then. */
    private var openedAt = 0L
    private var opened: Any? = null

    override fun opening(): JSONObject? {
        openedAt = now()
        return positions.opening(group, attachmentKey, type).also { opened = ReadingPosition.of(type, it) }
    }

    /**
     * Zotero's position if it is newer than the one known here and elsewhere than the one
     * opened at. Known as of the opening: a move made here meanwhile is the newer one, and
     * the reader keeps it.
     */
    override fun refresh(): Any? {
        val json = sync?.refresh(group, attachmentKey, openedAt, REFRESH_TIMEOUT_MS) ?: return null
        return ReadingPosition.fromJson(json)?.takeUnless { ReadingPosition.same(it, opened) }
    }

    override fun changed(state: JSONObject, position: Any?) {
        latest = state to position
        if (!writeQueued.compareAndSet(false, true)) return
        writer.execute {
            writeQueued.set(false)
            val (state, position) = latest ?: return@execute
            try {
                positions.changed(group, attachmentKey, state, position)
            } catch (e: Exception) {
                Log.e("zotero", "reader: the position of $attachmentKey wasn't kept: $e")
            }
        }
    }

    override fun leave() {
        val sync = sync ?: return
        writer.execute {
            try {
                sync.send(group, attachmentKey)
            } catch (e: Exception) {
                // offline, say: it goes with the next sync
                Log.w("zotero", "reader: the position of $attachmentKey wasn't sent: $e")
            }
        }
    }

    private companion object {
        /** Long enough for a slow network, short enough not to keep a thread: the reader waits only a second */
        const val REFRESH_TIMEOUT_MS = 5000L
    }
}
