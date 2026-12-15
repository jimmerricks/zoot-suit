package com.mickstarify.zooforzotero.LibraryActivity

import android.content.Context
import android.util.Log
import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.Reader.ReadingPositionSync
import com.mickstarify.zooforzotero.Reader.ReadingPositions
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.OnSyncChangeListener
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncManager
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncNotification
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncStatus
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncUpload
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationStore
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationSync
import com.mickstarify.zooforzotero.ZoteroStorage.Database.GroupInfo
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ZoteroDatabase
import com.mickstarify.zooforzotero.ZoteroStorage.EditedAttachments
import com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits.ItemEditStore
import com.mickstarify.zooforzotero.ZoteroStorage.ZoteroDB.ZoteroDB
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.rx3.await
import kotlinx.coroutines.rx3.awaitSingleOrNull
import kotlinx.coroutines.withContext
import java.util.LinkedList
import java.util.concurrent.TimeUnit

private const val TAG = "LibrarySync"

/**
 * Syncing the library screen's libraries and opening them: a sync of My Library sends
 * this device's edits, then fetches Zotero's changes (SyncManager, which reports back
 * here); a library is opened after a sync, at startup and when a group is chosen, and at
 * startup the screen goes back to the place it was left at.
 *
 * A sync runs under SyncNotification's foreground service, so it finishes with the app
 * away or the display off.
 *
 * @param api the API client, built on first use (see LibraryComponents)
 * @param scope where syncs and library opening run (on the main thread); shared with
 *   SyncManager. Outlives the screen's logic, as the sync does (see SyncManager)
 * @param refreshPendingEdits works out again what's on the device and waits to sync
 * @param hasPendingEdits whether edits wait to sync, as last worked out
 */
class LibrarySync(
    private val context: Context,
    private val ui: LibraryUi,
    private val library: OpenLibrary,
    private val api: () -> ZoteroAPI,
    private val zoteroDatabase: ZoteroDatabase,
    private val preferences: PreferenceManager,
    private val itemEdits: ItemEditStore,
    private val editedAttachments: EditedAttachments,
    private val lists: LibraryLists,
    private val attachments: LibraryAttachments,
    private val edits: LibraryItemEdits,
    private val refreshPendingEdits: () -> Unit,
    private val hasPendingEdits: () -> Boolean,
    private val scope: CoroutineScope,
) : OnSyncChangeListener {
    private val navigator get() = library.navigator
    private val state get() = library.state
    private val zoteroDB get() = library.db

    private val syncManager: SyncManager by lazy {
        SyncManager(api(), preferences, zoteroDatabase, this,
            annotations = AnnotationSync(zoteroDatabase.context, api, AnnotationStore(zoteroDatabase)),
            positions = ReadingPositionSync(api, ReadingPositions(zoteroDatabase.db.readingPositionDao()), preferences),
            scope = scope)
    }

    /** Forgets a group being opened (Settings turned group libraries off). */
    fun forgetOpeningGroup() {
        openingGroup = null
        openingGroupCollection = null
    }

    /**
     * This device's changes to My Library, sent as a sync's first stage (SyncManager): item
     * edits and annotations, then edited attachment files. Those that can't go up
     * (offline, refused) stay on the device and are tried again at the next sync; the
     * download runs either way.
     */
    private val myLibraryChanges = object : SyncUpload {
        override fun hasChanges() = hasPendingEdits()

        override suspend fun send() {
            edits.sendItemEdits()
            attachments.sendEditedAttachments()
        }
    }

    /** Syncs the open library: My Library sends this device's changes first; a group only fetches. */
    fun refreshLibrary() {
        if (!state.isUsingGroup()) {
            syncManager.startCompleteSync(zoteroDB, myLibraryChanges)
        } else {
            startGroupSync(state.currentGroup, refresh = true)
        }
    }

    /**
     * The stages a sync of the open library would have, with its edits stage if edits wait
     * (My Library only), for the sync dialog before any sync this session.
     */
    fun plannedStatus(): SyncStatus =
        syncManager.plannedStatus(zoteroDB, myLibraryChanges.takeIf { !state.isUsingGroup() })

    override fun showSyncStatus(status: SyncStatus) {
        if (status.running) {
            SyncNotification.hold(context, this, SyncNotification.syncing(context, status))
        } else {
            SyncNotification.release(this)
        }
        ui.showSyncStatus(status)
    }

    /** Whether [db] (by default the open library) was last synced a day or more ago. */
    fun shouldIUpdateLibrary(db: ZoteroDB = zoteroDB): Boolean {
        val currentTimestamp = System.currentTimeMillis()
        val lastModified = db.getLastSyncedTimestamp()
        Log.d("zotero", "last modified = $lastModified")

        if (TimeUnit.MILLISECONDS.toHours(currentTimestamp - lastModified) >= 24) {
            return true
        }
        return false
    }

    fun downloadLibrary(doRefresh: Boolean = false) {
        if (!doRefresh && zoteroDB.isOpen()) {
            Log.d("zotero", "not resyncing library, already have a copy.")
            return
        }
        syncManager.startCompleteSync(zoteroDB)
    }

    // the group the user asked to open; its load switches the list to it (see openLibrary)
    private var openingGroup: GroupInfo? = null
    // a collection to open in that group once it's loaded (restoring the place at startup)
    private var openingGroupCollection: String? = null

    /**
     * Opens a group, or refreshes the open one ([refresh]). A group synced before opens
     * from the device, offline too and while My Library syncs; one last synced a day or
     * more ago is then refreshed in the background, as My Library is at startup. Only a
     * group never synced here waits for the network.
     */
    fun startGroupSync(group: GroupInfo, refresh: Boolean = false) {
        val db = library.groups.getGroup(group.id)
        if (!refresh) openingGroup = group
        if (!refresh && (db.isOpen() || db.getLastSyncedTimestamp() != 0L)) {
            scope.launch {
                openLibrary(db)
                if (shouldIUpdateLibrary(db) && !syncManager.isSyncing()) {
                    syncManager.startCompleteSync(db)
                }
            }
            return
        }

        if (syncManager.isSyncing()) {
            Log.e("zotero", "cannot sync groups, still in a sync")
            ui.notify("Still syncing. Open the group when the sync finishes.")
            openingGroup = null
            return
        }
        syncManager.startCompleteSync(db)
    }

    fun isSyncing(): Boolean = syncManager.isSyncing()

    /**
     * Continues an item download that stopped partway (offline, or the process ended by
     * Android, which a sync's foreground service makes rare) from the page it reached, and returns true; false if there is
     * none or a sync is running. Downloads only: the sync that stopped sent this device's
     * edits when it started.
     */
    fun resumeInterruptedSync(): Boolean {
        if (!library.isLoaded() || syncManager.isSyncing() || zoteroDB.getDownloadProgress() == null) return false
        Log.d(TAG, "resuming the interrupted item download for ${zoteroDB.groupID}")
        downloadLibrary(doRefresh = true)
        return true
    }

    /** Opens the open library from the database if it isn't yet, then [onFinish] (only then). */
    fun loadLibraryLocally(onFinish: () -> Unit = {}) {
        if (zoteroDB.isOpen()) return
        scope.launch {
            openLibrary(zoteroDB)
            onFinish()
        }
    }

    fun isFirstSync(): Boolean {
        return zoteroDB.getLastSyncedTimestamp() == 0L
    }

    /**
     * Opens library [db] after a sync, at startup or when a group is opened: loads its
     * collections and attachment records and shows it. Its items stay in the database;
     * the list reads what it shows from there (RoomItemSource). Then the upkeep that
     * needs no screen: copies downloaded before AttachmentBase existed get a base, a sync
     * that left the library empty is redone in full next time, and the attachment states
     * are refreshed. Returns after all of it, or once a failure has been said. Called by
     * the SyncManager too.
     */
    override suspend fun openLibrary(db: ZoteroDB) {
        Log.d(TAG, "opening library ${db.groupID}")
        val start = System.nanoTime()
        try {
            withContext(Dispatchers.IO) {
                // a sync wrote Zotero's copies of edited items; edits not uploaded yet go back on
                if (db.groupID == GroupInfo.NO_GROUP_ID) {
                    try {
                        itemEdits.reapply(db.groupID)
                    } catch (e: Exception) {
                        Log.e(TAG, "reapplying item edits failed: $e")
                    }
                }
                try {
                    db.loadCollectionsFromDatabase().await()
                } catch (e: Exception) {
                    Log.e(TAG, "loading collections from db got error $e")
                    db.collections = LinkedList()
                }
                db.loadAttachmentInfoFromDatabase().await()
            }
            Log.d(TAG, "opened library ${db.groupID} in ${(System.nanoTime() - start) / 1_000_000} ms")
            lists.invalidate() // the sync may have changed anything
            ui.showLibraryList()
            showOpenedLibrary(db)
            // before any sync can change Zotero's md5s (startup opens the library first)
            withContext(Dispatchers.IO) { upkeep(db) }
            refreshPendingEdits()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "opening library ${db.groupID} failed: $e")
            ui.createErrorAlert("Couldn't load the library", "Details: ${e.message ?: e}", {})
            ui.showLibraryList()
        }
    }

    // openLibrary's work that needs no screen; blocking
    private fun upkeep(db: ZoteroDB) {
        runCatching { api() } // built here rather than on the main thread; see its declaration
        try {
            editedAttachments.adoptBases(db.groupID)
        } catch (e: Exception) {
            Log.e(TAG, "adopting attachment bases failed: $e")
        }
        try {
            // once, after the upgrades that added them; lists sort and search in SQL from then on
            zoteroDatabase.fillMissingKeys(db.groupID)
        } catch (e: Exception) {
            Log.e(TAG, "filling in sort keys failed: $e")
        }
        try {
            zoteroDatabase.reclaimSpace()
        } catch (e: Exception) {
            Log.e(TAG, "reclaiming database space failed: $e")
        }
        if (zoteroDatabase.countItems(db.groupID) == 0) {
            // in case a sync failed partway, don't leave the library empty: the next one starts over
            db.setItemsVersion(0)
        }
    }

    /**
     * While a first sync is still fetching the open library's attachments and notes, gets
     * [item]'s own in one request and, if any are new, shows them in its row and in the
     * dialog just opened for it. Failing (offline), the sync brings them later.
     */
    fun fetchChildrenWhileSyncing(item: Item) {
        val db = zoteroDB
        if (!syncManager.isLoadingChildren(db.groupID)) return
        fun childKeys(i: Item) = i.attachments.map { it.itemKey }.toSet() + i.notes.map { it.key }.toSet()
        val before = childKeys(item)
        scope.launch {
            val fresh = try {
                withContext(Dispatchers.IO) {
                    zoteroDatabase.writeItemPOJOs(db.groupID, api().getChildItems(item.itemKey, db.groupID).await()).await()
                    zoteroDatabase.loadItemsByKeys(listOf(item.itemKey)).firstOrNull()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "fetching the children of ${item.itemKey} failed: $e")
                return@launch
            }
            if (fresh == null || childKeys(fresh) == before) return@launch
            item.attachments = fresh.attachments
            item.notes = fresh.notes
            // redraws the open dialog in place too
            ui.showEditedItem(item)
        }
    }

    override fun showNewItems(db: ZoteroDB) {
        if (db.groupID != zoteroDB.groupID || !library.isLoaded()) return
        lists.invalidate()
        ui.redisplayItems()
    }

    /** Shows library [db], just opened: My Library, the group being opened, or a refresh of the open one. */
    private fun showOpenedLibrary(db: ZoteroDB) {
        if (db.groupID == GroupInfo.NO_GROUP_ID) {
            ui.receiveCollections(library.collections)
            if (state.currentCollection == "unset") {
                val place = preferences.getLibraryPlace() // before "all" overwrites it
                ui.setCollection("all")
                place?.let { restorePlace(it) }
            } else {
                ui.redisplayItems()
            }
        } else if (openingGroup?.id == db.groupID || state.currentGroup.id == db.groupID) {
            library.useGroup(db.groupID)
            // opening the group; a refresh of the open group keeps its place
            val opening = openingGroup
            if (opening != null && state.currentGroup.id != db.groupID) {
                navigator.openLibrary(opening)
            }
            openingGroup = null
            ui.receiveCollections(library.collections)
            val restore = openingGroupCollection
            openingGroupCollection = null
            if (restore != null && isPlaceInOpenLibrary(restore)) {
                ui.setCollection(restore)
            } else {
                ui.redisplayItems()
            }
        }
        // else: a background refresh of a group the user has since left: loaded, not shown
    }

    /**
     * Reopens where the library screen was when the app last closed: a collection, or a
     * group and a collection in it. Called once My Library has loaded at startup, so
     * Back leads from there to My Library. A group opens only while group libraries
     * are on, and from the device if it was synced before.
     */
    private fun restorePlace(place: Pair<Int, String>) {
        val (groupId, collection) = place
        if (groupId == GroupInfo.NO_GROUP_ID) {
            if (collection != LibraryNavigator.ALL && isPlaceInOpenLibrary(collection)) {
                lists.keepThroughRestore(groupId, collection)
                ui.setCollection(collection)
            }
            return
        }
        if (!preferences.isGroupLibrarySyncEnabled()) return
        scope.launch {
            val groups = try {
                withContext(Dispatchers.IO) { zoteroDatabase.getGroups().awaitSingleOrNull() }.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "could not restore the open group: $e")
                return@launch
            }
            val group = groups.firstOrNull { it.id == groupId } ?: return@launch
            // only if nothing else was opened meanwhile
            if (state.isUsingGroup() || state.currentCollection != LibraryNavigator.ALL) return@launch
            if (collection != LibraryNavigator.GROUP_ALL) openingGroupCollection = collection
            lists.keepThroughRestore(groupId, collection)
            startGroupSync(group)
        }
    }

    /** Whether [collection] (a collection key or a fixed view) exists in the open library. */
    private fun isPlaceInOpenLibrary(collection: String): Boolean =
        SidebarView.entries.any { it.collectionId == collection } ||
                library.collection(collection) != null

    override fun createErrorAlert(title: String, message: String, onClick: () -> Unit) {
        ui.createErrorAlert(title, message, onClick)
    }


    override fun notify(message: String) {
        ui.report(message)
    }
}
