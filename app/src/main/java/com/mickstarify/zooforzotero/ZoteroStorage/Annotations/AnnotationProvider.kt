package com.mickstarify.zooforzotero.ZoteroStorage.Annotations

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.mickstarify.zooforzotero.di.SingletonComponentsEntryPoint
import dagger.hilt.android.EntryPointAccessors

/**
 * Annotations for Zoot Suit Riot, the reader: `<applicationId>.annotations`, exported but
 * callable only by apps holding `<applicationId>.permission.ANNOTATIONS`, which is
 * signature-level: only Riot, signed with the same key, gets it. Everything goes through
 * [call] (ContentProvider.call checks no permission itself, so this does), JSON in
 * Bundles, the document named by the token it was opened with (AnnotationSessions):
 *
 * - [OPEN]: the document's [READ_ONLY] and the contract's [VERSION].
 * - [ANNOTATIONS] from [OFFSET]: a page of its annotations in the reader's form
 *   ([JSON], an array), and the next page's [OFFSET] or -1. Pages stay well under the
 *   1 MB a Binder transaction carries.
 * - [SAVE] [JSON] (an array of the reader's annotations, new or edited) and
 *   [DELETE] [IDS] (a JSON array of ids): stored at once, uploaded at the next sync;
 *   both answer [COUNT].
 *
 * An unknown token, or a write to a read-only document, throws SecurityException.
 * Keys and names here are the contract with Riot: add, don't rename (bump [VERSION]).
 */
class AnnotationProvider : ContentProvider() {
    private val store by lazy {
        val app = context!!.applicationContext
        AnnotationStore(EntryPointAccessors.fromApplication(app, SingletonComponentsEntryPoint::class.java).getZoteroDatabase())
    }
    private val gson = Gson()

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val context = context!!
        val permission = "${context.packageName}.permission.ANNOTATIONS"
        if (context.checkCallingPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("$permission needed")
        }
        val session = AnnotationSessions.find(context, arg) ?: throw SecurityException("unknown document")
        val result = Bundle()
        when (method) {
            OPEN -> {
                result.putBoolean(READ_ONLY, session.readOnly)
                result.putInt(VERSION, CONTRACT_VERSION)
            }
            ANNOTATIONS -> {
                val all = store.forAttachment(session.group, session.attachmentKey)
                    .mapNotNull { AnnotationItems.toReader(it, session.readOnly) }
                    .sortedBy { it.get("sortIndex")?.asString ?: "" }
                val from = extras?.getInt(OFFSET, 0) ?: 0
                val page = JsonArray()
                var size = 0
                var next = from
                while (next < all.size && (page.size() == 0 || size < PAGE_CHARS)) {
                    val annotation = all[next++]
                    size += annotation.toString().length
                    page.add(annotation)
                }
                result.putString(JSON, page.toString())
                result.putInt(OFFSET, if (next < all.size) next else -1)
            }
            SAVE, DELETE -> {
                if (session.readOnly) throw SecurityException("read-only document")
                val count = if (method == SAVE) {
                    val annotations = gson.fromJson(extras?.getString(JSON) ?: "[]", JsonArray::class.java)
                        .mapNotNull { it as? JsonObject }
                    store.save(session.group, session.attachmentKey, annotations)
                } else {
                    val ids = gson.fromJson(extras?.getString(IDS) ?: "[]", JsonArray::class.java)
                        .mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }
                    store.delete(session.group, session.attachmentKey, ids)
                }
                Log.d("zotero", "Riot: $method of $count annotations on ${session.attachmentKey}")
                result.putInt(COUNT, count)
            }
            else -> throw IllegalArgumentException("unknown method $method")
        }
        return result
    }

    // the provider is all call(): no tables
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val CONTRACT_VERSION = 1

        const val OPEN = "open"
        const val ANNOTATIONS = "annotations"
        const val SAVE = "save"
        const val DELETE = "delete"

        const val READ_ONLY = "readOnly"
        const val VERSION = "version"
        const val OFFSET = "offset"
        const val JSON = "json"
        const val IDS = "ids"
        const val COUNT = "count"

        // characters of JSON per page: Binder's 1 MB holds this as UTF-16 with room to spare
        private const val PAGE_CHARS = 200_000
    }
}
