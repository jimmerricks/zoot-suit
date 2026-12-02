package com.mickstarify.zooforzotero.ZoteroStorage.Annotations

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Annotation
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ZoteroDatabase

/**
 * The annotations on this device: Zotero's copies from a sync ([applyFromZotero]), and
 * the reader's saves and deletions ([save], [delete]) kept until uploaded
 * (AnnotationUploader). Each change is one transaction: the reader's saves arrive on the
 * provider's threads while a sync may write the same rows. Blocking; call off the main
 * thread. The reader's changes are announced in [changes].
 */
class AnnotationStore(private val database: ZoteroDatabase) {
    private val dao get() = database.db.annotationDao()
    private val gson = Gson()

    /** An attachment's annotations, Zotero's data objects with this device's changes. */
    fun forAttachment(group: Int, parentKey: String): List<JsonObject> =
        dao.forAttachment(group, parentKey).map { parse(it.data) }

    /**
     * An attachment's annotations as the reader takes them, in document order (Zotero's
     * sortIndex is a zero-padded string); [readOnly] marks each so. One the reader can't
     * place (no position) is left out.
     */
    fun forReader(group: Int, parentKey: String, readOnly: Boolean): List<JsonObject> =
        forAttachment(group, parentKey)
            .mapNotNull { AnnotationItems.toReader(it, readOnly) }
            .sortedBy { it.get("sortIndex")?.asString ?: "" }

    fun pending(group: Int): List<Annotation> = dao.pending(group)

    fun countPending(group: Int): Int = dao.countPending(group)

    /** Keys of the attachments whose annotations have changes waiting to go up. */
    fun pendingParents(group: Int): Set<String> = dao.pendingParents(group).toSet()

    /**
     * Zotero's copies of annotations of library [group], each with its version. One
     * unchanged here replaces the stored one; one changed here keeps its changes on top
     * of Zotero's (AnnotationItems.merge); one removed here stays removed (its version
     * updated, so the deletion goes up against it).
     */
    fun applyFromZotero(group: Int, items: List<Pair<Int, JsonObject>>) {
        if (items.isEmpty()) return
        database.db.runInTransaction {
            val stored = items.map { it.second.get("key").asString }.chunked(KEY_CHUNK)
                .flatMap { dao.byKeys(it) }.associateBy { it.key }
            val rows = items.mapNotNull { (version, server) ->
                val key = server.get("key")?.asString ?: return@mapNotNull null
                val parent = server.get("parentItem")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                val text = server.toString()
                val local = stored[key]
                when {
                    local == null || local.state == Annotation.SYNCED ->
                        Annotation(key, group, parent, version, text, text, Annotation.SYNCED)
                    local.version >= version -> null // this copy is older than the one here
                    local.state == Annotation.DELETED -> local.copy(version = version, base = text)
                    else -> {
                        // a new one Zotero has already (an upload whose answer was lost) has no base
                        val merged = AnnotationItems.merge(parse(local.base ?: text), parse(local.data), server)
                        val state = if (merged == server) Annotation.SYNCED else Annotation.CHANGED
                        Annotation(key, group, parent, version, merged.toString(), text, state)
                    }
                }
            }
            dao.put(rows)
        }
    }

    /**
     * The reader's [annotations] (its form) of the attachment [parentKey] in library
     * [group], new or edited. Returns how many it stored: one whose id isn't a Zotero key,
     * or that belongs to another attachment, is refused.
     */
    fun save(group: Int, parentKey: String, annotations: List<JsonObject>): Int = database.db.runInTransaction<Int> {
        val wanted = annotations.filter { AnnotationItems.isKey(it.get("id")?.takeIf { e -> e.isJsonPrimitive }?.asString) }
        val stored = wanted.map { it.get("id").asString }.chunked(KEY_CHUNK)
            .flatMap { dao.byKeys(it) }.associateBy { it.key }
        val rows = wanted.mapNotNull { annotation ->
            val key = annotation.get("id").asString
            val local = stored[key]
            if (local != null && (local.group != group || local.parentKey != parentKey)) return@mapNotNull null
            val data = AnnotationItems.fromReader(annotation, parentKey, local?.let { parse(it.data) })
            val base = local?.base?.let(::parse)
            val state = if (base != null && AnnotationItems.changes(base, data).size() == 0) Annotation.SYNCED else Annotation.CHANGED
            Annotation(key, group, parentKey, local?.version ?: 0, data.toString(), local?.base, state)
        }
        dao.put(rows)
        rows.size
    }.also { changed() }

    /** The reader removed [keys] from the attachment [parentKey]: forgotten if never uploaded, else marked. */
    fun delete(group: Int, parentKey: String, keys: List<String>): Int = database.db.runInTransaction<Int> {
        val rows = keys.chunked(KEY_CHUNK).flatMap { dao.byKeys(it) }
            .filter { it.group == group && it.parentKey == parentKey }
        val (neverUploaded, uploaded) = rows.partition { it.base == null }
        dao.delete(neverUploaded.map { it.key })
        dao.put(uploaded.map { it.copy(state = Annotation.DELETED) })
        rows.size
    }.also { changed() }

    /**
     * Zotero took [sent] (the data object an upload was built from) for [key], now at
     * [version]. Synced, unless the reader changed it again meanwhile.
     */
    fun uploaded(key: String, sent: String, version: Int) {
        database.db.runInTransaction {
            val row = dao.byKeys(listOf(key)).firstOrNull() ?: return@runInTransaction
            dao.put(listOf(
                if (row.data == sent && row.state == Annotation.CHANGED) {
                    row.copy(version = version, base = sent, state = Annotation.SYNCED)
                } else {
                    row.copy(version = version, base = sent)
                }
            ))
        }
    }

    /**
     * Zotero's whole list of the annotations of attachment [parentKey] ([items]): applied
     * as [applyFromZotero] does, and those here that Zotero had (a base) but no longer
     * has are forgotten, as a sync's deletions pass does. Ones made here and not uploaded
     * yet stay.
     */
    fun replaceForAttachment(group: Int, parentKey: String, items: List<Pair<Int, JsonObject>>) {
        database.db.runInTransaction {
            applyFromZotero(group, items)
            val there = items.mapNotNull { it.second.get("key")?.asString }.toSet()
            val gone = dao.allForAttachment(group, parentKey).filter { it.base != null && it.key !in there }
            dao.delete(gone.map { it.key })
        }
    }

    /** Gone from Zotero (deleted there or here and uploaded), or refused for good: forgotten. */
    fun forget(keys: List<String>) = keys.chunked(KEY_CHUNK).forEach { dao.delete(it) }

    private fun parse(s: String): JsonObject = gson.fromJson(s, JsonObject::class.java)

    companion object {
        // below SQLite's 999 variables
        private const val KEY_CHUNK = 500

        private val changed = MutableLiveData<Unit>()

        /**
         * Set after each save or deletion from a reader (the built-in one or Riot's, through
         * the provider), so the library's edit count and attachment icons follow without waiting for
         * the screen to come back: the reader writes on a thread of its own, which can finish
         * after the library has resumed. Posted, so a burst of writes is seen once.
         */
        val changes: LiveData<Unit> get() = changed

        private fun changed() = changed.postValue(Unit)
    }
}
