package com.mickstarify.zooforzotero.ZoteroStorage.ZoteroDB

import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.util.Log
import com.mickstarify.zooforzotero.ZoteroAPI.ItemScope
import com.mickstarify.zooforzotero.ZoteroStorage.Database.GroupInfo
import com.mickstarify.zooforzotero.ZoteroStorage.Database.AttachmentInfo
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Collection
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ZoteroDatabase
import com.mickstarify.zooforzotero.di.SingletonComponentsEntryPoint
import dagger.hilt.android.EntryPointAccessors
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.functions.Action
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.schedulers.Schedulers

class ZoteroDB(
    val context: Context,
    val groupID: Int
) {
    private val zoteroDatabase: ZoteroDatabase
    init {
        val hiltEntryPoint = EntryPointAccessors.fromApplication(context, SingletonComponentsEntryPoint::class.java)
        zoteroDatabase = hiltEntryPoint.getZoteroDatabase()
    }

    val prefix = if (groupID == Collection.NO_GROUP_ID) {
        ""
    } else {
        groupID.toString()
    }

    // replaced whole (never mutated) by loads on the io scheduler and read from the main
    // thread and from background checks; @Volatile so a reader sees the new list
    @Volatile
    var collections: List<Collection>? = null

    // What this device recorded about downloaded files, by attachment key: kept apart from
    // the items, which are Zotero's.
    @Volatile
    var attachmentInfo: MutableMap<String, AttachmentInfo>? = null

    val namespace: String = if (prefix == "") {
        "zoteroDB"
    } else {
        "zoteroDB_${prefix}"
    }

    fun updateDatabaseLastSyncedTimestamp() {
        val editor = context.getSharedPreferences(namespace, MODE_PRIVATE).edit()
        val timestamp = System.currentTimeMillis() //timestamp in milliseconds.
        editor.putLong("lastSynced", timestamp)
        editor.apply()
        Log.d("zotero", "updated last modified timestamp. $timestamp")
    }

    /* Returns the timestamp in milliseconds of when the database was last updated.*/
    fun getLastSyncedTimestamp(): Long {
        val sp = context.getSharedPreferences(namespace, MODE_PRIVATE)
        val timestamp = sp.getLong("lastSynced", 0L)
        return timestamp
    }


    fun loadCollectionsFromDatabase(): Completable {
        return Completable.fromMaybe(zoteroDatabase.getCollections(groupID).doOnSuccess(
            Consumer {
                collections = it
            }
        ))
    }

    /** Loads [attachmentInfo] (what this device recorded about downloaded files). */
    fun loadAttachmentInfoFromDatabase(): Completable = Completable.fromAction {
        val info = HashMap<String, AttachmentInfo>()
        for (attachment in zoteroDatabase.getAttachmentsForGroup(groupID).blockingGet() ?: emptyList()) {
            info[attachment.itemKey] = attachment
        }
        attachmentInfo = info
    }.subscribeOn(Schedulers.io())

    /**
     * Whether the library is open for the library screen: its collections and the
     * attachment records are loaded. Its items stay in the database (RoomItemSource).
     */
    fun isOpen(): Boolean = collections != null && attachmentInfo != null


    fun setItemsVersion(libraryVersion: Int) {
        Log.d("zotero", "setting library version ${libraryVersion} on ${namespace}")
        val sharedPreferences = context.getSharedPreferences(namespace, MODE_PRIVATE)
        val editor = sharedPreferences.edit()
        editor.putInt("ItemsLibraryVersion", libraryVersion)
        // a reset items version means a full resync; collections and annotations start over with it
        if (libraryVersion <= 0) editor.remove("CollectionsLibraryVersion").remove("AnnotationsLibraryVersion")
        editor.apply()
    }

    /**
     * The library version the collections on this device are complete up to. Separate
     * from the items' version so that a failed collections request is retried at the
     * next sync rather than skipped by it. Until a sync stores one (installs from before
     * it existed), it follows the items' version, as before.
     */
    fun getCollectionsVersion(): Int =
        context.getSharedPreferences(namespace, MODE_PRIVATE)
            .getInt("CollectionsLibraryVersion", getLibraryVersion())

    fun setCollectionsVersion(version: Int) {
        context.getSharedPreferences(namespace, MODE_PRIVATE).edit()
            .putInt("CollectionsLibraryVersion", version).apply()
    }

    /** The library version the annotations on this device are complete up to; 0: none fetched. */
    fun getAnnotationsVersion(): Int =
        context.getSharedPreferences(namespace, MODE_PRIVATE).getInt("AnnotationsLibraryVersion", 0)

    fun setAnnotationsVersion(version: Int) {
        context.getSharedPreferences(namespace, MODE_PRIVATE).edit()
            .putInt("AnnotationsLibraryVersion", version).apply()
    }

    fun setDownloadProgress(progress: ItemsDownloadProgress) {
        val sharedPreferences = context.getSharedPreferences(namespace, MODE_PRIVATE)
        val editor = sharedPreferences.edit()
        editor.putInt("downloadedAmount", progress.nDownloaded)
        editor.putInt("total", progress.total)
        editor.putInt("downloadVersion", progress.libraryVersion)
        editor.putString("downloadFilter", progress.scope.stored)
        editor.apply()
    }

    fun destroyDownloadProgress() {
        val sharedPreferences = context.getSharedPreferences(namespace, MODE_PRIVATE)
        val editor = sharedPreferences.edit()
        editor.remove("downloadedAmount")
        editor.remove("total")
        editor.remove("downloadVersion")
        editor.remove("downloadFilter")
        editor.commit()
    }

    fun getDownloadProgress(): ItemsDownloadProgress? {
        val sharedPreferences = context.getSharedPreferences(namespace, MODE_PRIVATE)
        if (!sharedPreferences.contains("downloadVersion")) return null
        val scope = ItemScope.fromStored(sharedPreferences.getString("downloadFilter", ""))
        if (scope == null) {
            // started under a different item filter; its offset doesn't apply. Start over.
            Log.d("zotero", "discarding download progress made under a different item filter")
            return null
        }
        val nDownload = sharedPreferences.getInt("downloadedAmount", 0)
        val total = sharedPreferences.getInt("total", 0)
        val downloadVersion = sharedPreferences.getInt("downloadVersion", 0)
        // a first sync between its passes has fetched none of the children yet
        if (scope != ItemScope.CHILDREN && (nDownload == 0 || total == nDownload)) {
            // completed job. there is no download progress.
            return null
        }
        return ItemsDownloadProgress(downloadVersion, nDownload, total, scope)
    }

    fun getLastDeletedItemsCheckVersion(): Int {
        val sharedPreferences = context.getSharedPreferences(namespace, MODE_PRIVATE)
        return sharedPreferences.getInt("LastDeletedItemsCheckVersion", 0)
    }

    fun setLastDeletedItemsCheckVersion(version: Int) {
        val sharedPreferences = context.getSharedPreferences(namespace, MODE_PRIVATE)
        val editor = sharedPreferences.edit()
        editor.putInt("LastDeletedItemsCheckVersion", version)
        editor.commit()
    }

    fun getLibraryVersion(): Int {
        val sharedPreferences = context.getSharedPreferences(namespace, MODE_PRIVATE)
        return sharedPreferences.getInt("ItemsLibraryVersion", -1)
    }

    fun getTrashVersion(): Int {
        val sharedPreferences = context.getSharedPreferences(namespace, MODE_PRIVATE)
        return sharedPreferences.getInt("TrashLibraryVersion", -1)
    }

    fun setTrashVersion(version: Int) {
        val sharedPreferences = context.getSharedPreferences(namespace, MODE_PRIVATE)
        val editor = sharedPreferences.edit()
        editor.putInt("TrashLibraryVersion", version)
        editor.apply()
    }

    fun clearItemsVersion() {
        try {
            val sharedPreferences =
                context.getSharedPreferences(namespace, MODE_PRIVATE)
            val editor = sharedPreferences.edit()
            editor.remove("ItemsLibraryVersion")
            editor.remove("CollectionsLibraryVersion")
            editor.remove("AnnotationsLibraryVersion")
            editor.apply()
        } catch (e: Exception) {
            Log.e(context.packageName, "error clearing items version from local db.")
        }
    }


    /** Gives [item] the fields left out at load now, e.g. because it is being opened. */
    fun completeItem(item: Item) {
        if (!item.hasAllFields) item.complete(zoteroDatabase.loadRestOfFields(item.itemKey))
    }


    fun getMd5Key(item: Item, onlyWebdav: Boolean = false): String {
        if (attachmentInfo == null) {
            Log.e("zotero", "error attachment metadata isn't loaded")
            return ""
        }
        val attachmentInfo = this.attachmentInfo!![item.itemKey]
        if (attachmentInfo == null) {
            val md5Key = item.data["md5"]
            if (md5Key != null) {
                return md5Key
            }
            Log.d("zotero", "No metadata available for ${item.itemKey}")
            return ""
        }

        return attachmentInfo.md5Key
    }


    fun updateAttachmentMetadata(
        itemKey: String,
        md5Key: String,
        mtime: Long,
        downloadedFrom: String = AttachmentInfo.UNSET
    ): Completable {
        val mDownloadedFrom = if (downloadedFrom == AttachmentInfo.UNSET) {
            // WebDAV, if it's on and this is My Library: groups always use Zotero's storage
            if (groupID == GroupInfo.NO_GROUP_ID &&
                com.mickstarify.zooforzotero.PreferenceManager(context).isWebDAVEnabled()
            ) {
                AttachmentInfo.WEBDAV
            } else {
                AttachmentInfo.ZOTEROAPI
            }
        } else {
            downloadedFrom
        }
        val attachmentInfo = AttachmentInfo(itemKey, groupID, md5Key, mtime, mDownloadedFrom)
        Log.d("zotero", "adding metadata for ${itemKey}, $md5Key - ${mDownloadedFrom}")

        this.attachmentInfo!![itemKey] = attachmentInfo
        return zoteroDatabase.writeAttachmentInfo(attachmentInfo)
    }



    fun getCollectionById(collectionKey: String): Collection? {
        if (this.collections == null){
            return null
        }
        for (collection in this.collections!!){
            if (collection.key == collectionKey){
                return collection
            }
        }
        return null
    }
}
