package com.mickstarify.zooforzotero.Reader

import com.mickstarify.zooforzotero.ZoteroStorage.Database.ReadingPosition
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ReadingPositionDao
import com.mickstarify.zooforzotero.readerhost.DocumentType
import org.json.JSONObject
import com.mickstarify.zooforzotero.readerhost.ReadingPosition as Position

/**
 * Where attachments were read (ReadingPosition rows): this device's place in the reader,
 * and Zotero's, which other devices set.
 *
 * When the two differ, the one this device learned of last wins: Zotero's if it came
 * after this device last moved, else this device's. Zotero's arrives with a sync, or as a
 * document opens; it was set before it arrived, so a place read here before then is
 * older, one read here after is newer. Opening, or only zooming, isn't moving: the place
 * shown when a document opens at Zotero's position doesn't make it this device's. Zotero
 * keeps no time with a position, so this is the closest to "the latest" there is.
 *
 * One lock for all instances: the reader writes while a sync may be fetching. Blocking;
 * call off the main thread.
 */
class ReadingPositions(
    private val dao: ReadingPositionDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * The view state to open [attachmentKey] of library [group] (a [type]) at: this
     * device's, moved to Zotero's position when Zotero's is the newer; null for its start.
     */
    fun opening(group: Int, attachmentKey: String, type: DocumentType): JSONObject? = synchronized(LOCK) {
        val row = dao.get(group, attachmentKey) ?: return null
        val state = row.viewState?.let { runCatching { JSONObject(it) }.getOrNull() }
        val zotero = Position.fromJson(row.zotero)
        if (zotero != null && zoteroIsNewer(row)) Position.moved(type, state, zotero) else state
    }

    /**
     * Keeps the reader's view state [state] and its [shown] position (readerhost
     * ReadingPosition.of); it moved if the position changed. In the order the reader
     * reported them (one writer per screen).
     */
    fun changed(group: Int, attachmentKey: String, state: JSONObject, shown: Any?) = synchronized(LOCK) {
        val row = dao.get(group, attachmentKey) ?: ReadingPosition(group, attachmentKey)
        val position = shown?.let(Position::toJson)
        val moved = !same(position, row.position)
        dao.put(row.copy(viewState = state.toString(), position = position, movedAt = if (moved) now() else row.movedAt))
    }

    /** Positions moved here that Zotero doesn't have: to send. */
    fun pending(): List<ReadingPosition> = synchronized(LOCK) {
        dao.movedSinceZotero().filter(::isPending)
    }

    /** [attachmentKey]'s position, if it is one to send. */
    fun pending(group: Int, attachmentKey: String): ReadingPosition? = synchronized(LOCK) {
        dao.get(group, attachmentKey)?.takeIf(::isPending)
    }

    /**
     * Zotero has [json] for [attachmentKey] at setting [version], as learned at [seenAt]
     * (by default now). Kept only if newer than the version known here; returns whether
     * it was.
     */
    fun fromZotero(group: Int, attachmentKey: String, json: String, version: Int, seenAt: Long = now()): Boolean = synchronized(LOCK) {
        val row = dao.get(group, attachmentKey) ?: ReadingPosition(group, attachmentKey)
        if (version <= row.zoteroVersion) return false
        dao.put(row.copy(zotero = json, zoteroVersion = version, zoteroSeenAt = seenAt))
        true
    }

    /** Zotero has no position for [attachmentKey] (any more): a write creates one. */
    fun noneInZotero(group: Int, attachmentKey: String) = synchronized(LOCK) {
        dao.get(group, attachmentKey)?.let { dao.put(it.copy(zotero = null, zoteroVersion = 0)) }
    }

    /**
     * [sent]'s position is Zotero's now, at setting [version]. Learned as of when it was
     * read here, so a move made while it was on its way is still to send.
     */
    fun sent(sent: ReadingPosition, version: Int) = synchronized(LOCK) {
        val row = dao.get(sent.group, sent.attachmentKey) ?: return
        dao.put(row.copy(zotero = sent.position, zoteroVersion = version, zoteroSeenAt = sent.movedAt))
    }

    private fun isPending(row: ReadingPosition) =
        row.position != null && row.movedAt > row.zoteroSeenAt && !same(row.position, row.zotero)

    private fun zoteroIsNewer(row: ReadingPosition) =
        row.zoteroSeenAt >= row.movedAt && !same(row.zotero, row.position)

    private fun same(a: String?, b: String?) = Position.same(Position.fromJson(a), Position.fromJson(b))

    private companion object {
        val LOCK = Any()
    }
}
