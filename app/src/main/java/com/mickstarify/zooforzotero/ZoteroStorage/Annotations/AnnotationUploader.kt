package com.mickstarify.zooforzotero.ZoteroStorage.Annotations

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.mickstarify.zooforzotero.ZoteroAPI.MAX_ITEMS_PER_WRITE
import com.mickstarify.zooforzotero.ZoteroAPI.NetworkErrors
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Annotation
import com.mickstarify.zooforzotero.ZoteroStorage.Database.GroupInfo

/**
 * Uploads My Library's annotations made, edited or removed in the reader: new ones whole
 * (under the key the reader made, version 0: create, never overwrite), edited ones as
 * the properties changed here, [MAX_ITEMS_PER_WRITE] a request, each against the version
 * it was read at. One that changed in Zotero in between is fetched, merged
 * (AnnotationStore.applyFromZotero) and written again, once. Removals are deleted one by
 * one against their version; one edited in Zotero meanwhile is deleted all the same (a
 * removal wins, as in Zotero's own sync). Groups: never (as for other edits). Blocking.
 */
class AnnotationUploader(private val api: ZoteroAPI, private val store: AnnotationStore) {

    data class Result(
        val uploaded: Int = 0,
        /** New annotations whose attachment was removed from Zotero; dropped. */
        val orphaned: Int = 0,
        val failures: List<Throwable> = emptyList(),
        val offline: Boolean = false,
    ) {
        operator fun plus(other: Result) = Result(
            uploaded + other.uploaded, orphaned + other.orphaned, failures + other.failures, offline || other.offline,
        )

        /** What went wrong, for the person; null if nothing did. */
        fun problems(): String? = listOfNotNull(
            orphaned.takeIf { it > 0 }?.let {
                if (it == 1) "The attachment of 1 new annotation was deleted in Zotero; the annotation was dropped."
                else "The attachments of $it new annotations were deleted in Zotero; the annotations were dropped."
            },
            failures.takeIf { it.isNotEmpty() }?.let { failures ->
                "${failures.size} annotation${if (failures.size == 1) "" else "s"} couldn't be updated; " +
                    "the changes stay on this device and are tried again at the next sync.\n\n" +
                    "Details: ${failures.first().message ?: failures.first()}"
            },
        ).joinToString("\n\n").ifEmpty { null }
    }

    private val gson = Gson()

    /** Those of every attachment, or of the attachment [parentKey] only. */
    fun uploadAll(parentKey: String? = null): Result {
        val pending = store.pending(GROUP).filter { parentKey == null || it.parentKey == parentKey }
        var result = Result()
        val (removed, written) = pending.partition { it.state == Annotation.DELETED }
        try {
            for (batch in written.chunked(MAX_ITEMS_PER_WRITE)) result += write(batch, retry = true)
            for (row in removed) result += remove(row)
        } catch (e: Exception) {
            Log.e("zotero", "uploading annotations failed: $e")
            result += if (NetworkErrors.isOffline(e)) Result(offline = true) else Result(failures = listOf(e))
        }
        return result
    }

    private fun write(rows: List<Annotation>, retry: Boolean): Result {
        var result = Result()
        val sent = rows.map { row ->
            val data = parse(row.data)
            AnnotationItems.changes(row.base?.let(::parse), data).apply {
                addProperty("key", row.key)
                addProperty("version", if (row.base == null) 0 else row.version)
            }
        }
        val (outcomes, version) = api.writeItems(sent)
        val again = ArrayList<String>()
        for ((index, row) in rows.withIndex()) {
            val failure = outcomes[index]
            when {
                failure == null -> {
                    store.uploaded(row.key, row.data, version)
                    result += Result(uploaded = 1)
                }
                // changed in Zotero since it was read here, or (a new one) created already
                failure.code == 412 && retry -> again += row.key
                // a new one's attachment isn't in Zotero (any more)
                failure.code == 409 && row.base == null -> {
                    store.forget(listOf(row.key))
                    result += Result(orphaned = 1)
                }
                else -> result += Result(failures = listOf(Exception("annotation ${row.key}: $failure")))
            }
        }
        if (again.isNotEmpty()) {
            val server = api.getItemsData(again)
            store.applyFromZotero(GROUP, server.values.toList())
            // what is still changed after the merge goes up against Zotero's new version
            val merged = store.pending(GROUP).filter { it.key in again && it.state == Annotation.CHANGED }
            if (merged.isNotEmpty()) result += write(merged, retry = false)
        }
        return result
    }

    private fun remove(row: Annotation): Result {
        var code = api.deleteItemAt(row.key, row.version)
        if (code == 412) {
            // edited in Zotero since: deleted all the same, at its new version
            val (version, _) = api.getItemsData(listOf(row.key))[row.key] ?: (0 to null)
            code = if (version == 0) 404 else api.deleteItemAt(row.key, version)
        }
        return when (code) {
            204, 404 -> {
                store.forget(listOf(row.key))
                Result(uploaded = 1)
            }
            else -> Result(failures = listOf(Exception("annotation ${row.key}: deletion answered $code")))
        }
    }

    private fun parse(s: String): JsonObject = gson.fromJson(s, JsonObject::class.java)

    companion object {
        private const val GROUP = GroupInfo.NO_GROUP_ID
    }
}
