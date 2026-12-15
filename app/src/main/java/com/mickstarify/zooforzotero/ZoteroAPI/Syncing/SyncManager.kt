package com.mickstarify.zooforzotero.ZoteroAPI.Syncing

import android.util.Log
import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.Reader.ReadingPositionSync
import com.mickstarify.zooforzotero.ZoteroAPI.APIKeyRevokedException
import com.mickstarify.zooforzotero.ZoteroAPI.ItemScope
import com.mickstarify.zooforzotero.ZoteroAPI.LibraryVersionMisMatchException
import com.mickstarify.zooforzotero.ZoteroAPI.NetworkErrors
import com.mickstarify.zooforzotero.ZoteroAPI.UpToDateException
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationSync
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Collection
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ZoteroDatabase
import com.mickstarify.zooforzotero.ZoteroStorage.ZoteroDB.ItemsDownloadProgress
import com.mickstarify.zooforzotero.ZoteroStorage.ZoteroDB.ZoteroDB
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.rx3.asFlow
import kotlinx.coroutines.rx3.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Syncs a library with Zotero: this device's changes go up first (a [SyncUpload], My
 * Library's), then its items, collections and trash come down at once, then its annotations
 * (for the reader), then what was deleted in Zotero, then the library is opened again from
 * the database (OnSyncChangeListener.openLibrary). A sync asked for while one runs,
 * in either half, waits behind it ([startCompleteSync]). What it does is reported stage by
 * stage as a [SyncStatus].
 *
 * Runs on coroutines in [scope], on the main thread: the status and the listener's calls
 * stay there, and the network and the database are used on [io]. ZoteroAPI and the database
 * still hand back Rx types; they are awaited (kotlinx-coroutines-rx3), and an API call's
 * blocking pages run on [io] (flowOn).
 *
 * @param scope where syncs run. Not the library screen's: a sync carries on, as before,
 *   when the screen's logic is cleared (Back out of the app), and a cut-off item download
 *   resumes at the next start anyway (ItemsDownloadProgress).
 * @param annotations the reader's annotations, fetched after the items; null: never
 * @param positions the reader's positions, shared with Zotero beside each complete sync;
 *   null: never
 * @param oneAtATime held by a sync from its first request to its library opening again.
 *   Shared by every SyncManager in the process ([processWide]): a sync goes on after its
 *   screen is left (it runs under SyncNotification), and the screen opened next makes a
 *   SyncManager of its own, whose sync waits for the first instead of sending the same
 *   edits or writing the same items beside it.
 */
class SyncManager(
    val zoteroAPI: ZoteroAPI,
    private val preferenceManager: PreferenceManager,
    private val zoteroDatabase: ZoteroDatabase,
    val syncChangeListener: OnSyncChangeListener,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val annotations: AnnotationSync? = null,
    private val positions: ReadingPositionSync? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val oneAtATime: Mutex = processWide,
) {

    // from a sync's start until its library is open again and the next waiting one started
    private var syncing = false
    // syncs asked for while one runs (see startCompleteSync), one per library, in order
    private val queued = LinkedHashMap<Int, Request>()

    // a complete sync of [db], sending [upload] first if there is one
    private class Request(val db: ZoteroDB, val upload: SyncUpload?)

    fun isSyncing(): Boolean = syncing

    // the library whose children a first sync is fetching, while it does
    private var childrenGroup: Int? = null

    /** Whether a first sync of library [groupID] is still fetching its attachments and notes. */
    fun isLoadingChildren(groupID: Int): Boolean = childrenGroup == groupID

    /** The running sync's stages, or the last one's; null before the first. */
    var status: SyncStatus? = null
        private set

    private fun report(stage: SyncStage, change: (StageState) -> StageState) {
        val current = status ?: return
        status = current.with(stage, change).also { syncChangeListener.showSyncStatus(it) }
    }

    private fun begin(next: SyncStatus) {
        status = next
        syncChangeListener.showSyncStatus(next)
    }

    private fun failure(e: Throwable): (StageState) -> StageState = {
        // a timeout is the server being slow (a cold query on a large library), not the
        // device being offline: the other stages of the same sync may well have gone through
        val error = when {
            NetworkErrors.isTimeout(e) -> "Zotero didn't answer in time"
            NetworkErrors.isOffline(e) -> "offline"
            else -> e.message ?: e.toString()
        }
        it.copy(phase = StageState.Phase.FAILED, error = error)
    }

    /** Offline makes every request of a sync fail; say so once, as a toast. */
    private var reportedOffline = false

    private fun reportError(title: String, e: Throwable) {
        if (NetworkErrors.isOffline(e)) {
            if (!reportedOffline) {
                reportedOffline = true
                syncChangeListener.notify(
                    "Offline: library not synced. Edits stay on this device until the next sync."
                )
            }
        } else {
            syncChangeListener.createErrorAlert(title, "Pull down to try again.\n\nDetails: ${e.message ?: e}") {}
        }
    }

    /**
     * Syncs [zoteroDB] in full: [upload] first, if given, then items, collections and
     * trash at once, then annotations and deletions (see the class). While a sync runs, this
     * one waits behind it: the running sync may be another library's (a group refreshing),
     * still be sending (sending the same edits twice at once would make one of the two fail
     * or apply them twice), or have fetched before this request's edits went up. One per
     * library: a second request for one already waiting changes nothing but adds its upload,
     * and a request for another library doesn't replace the one waiting.
     */
    fun startCompleteSync(zoteroDB: ZoteroDB, upload: SyncUpload? = null) {
        if (syncing) {
            Log.d("zotero", "sync of ${zoteroDB.groupID} queued behind the running one")
            queued[zoteroDB.groupID] = Request(zoteroDB, upload ?: queued[zoteroDB.groupID]?.upload)
            status?.let { if (it.queued == null) begin(it.copy(queued = zoteroDB.groupID)) }
            return
        }
        Log.d("zotero", "initializing sync for ${zoteroDB.groupID}")
        start(zoteroDB, initialStatus(zoteroDB, upload, StageState(StageState.Phase.RUNNING)), complete = true, upload)
        syncTagColors(zoteroDB.groupID)
        syncReadingPositions()
    }

    /**
     * Fetches [db]'s changed items only, then annotations and deletions as every sync ends.
     * While a sync runs, a complete one is queued behind it instead: a second item download
     * alongside the running one would write the same progress and end the sync twice.
     */
    fun startItemsSync(db: ZoteroDB) {
        if (syncing) {
            startCompleteSync(db)
            return
        }
        // the items, then the passes every sync ends with: annotations and deletions
        start(db, SyncStatus(db.groupID, false, fetchedBefore = db.getLastSyncedTimestamp(),
            stages = mapOf(SyncStage.ITEMS to StageState(StageState.Phase.RUNNING)) +
                    annotationsStage() + mapOf(SyncStage.DELETIONS to StageState())), complete = false)
    }

    /**
     * Runs a sync of [db] that begins as [first]: [upload], if any; the item pass, with
     * collections and trash beside it if [complete]; once all three have ended, however
     * they ended, annotations and deletions; then the library is opened again and the next
     * waiting sync starts. Each pass reports its own failure and lets the others go on;
     * anything else that goes wrong is reported on the stages still unfinished, and the
     * sync ends all the same, so it never stays "syncing".
     */
    private fun start(db: ZoteroDB, first: SyncStatus, complete: Boolean, upload: SyncUpload? = null) {
        syncing = true
        reportedOffline = false
        // while the changes go up, the download's passes wait; then they start as [first] has them
        val downloading = first.stages.filter { (stage, state) ->
            stage != SyncStage.EDITS && state.phase == StageState.Phase.RUNNING
        }.keys
        val sending = first.stages.containsKey(SyncStage.EDITS)
        begin(if (sending) first.copy(stages = first.stages.mapValues { (stage, state) ->
            if (stage in downloading) StageState() else state
        }) else first)
        scope.launch {
            // the status already says running: it is, as far as this screen goes
            oneAtATime.withLock { run(db, first, complete, upload, sending, downloading) }
            finishSync()
        }
    }

    // the sync [start] launched, once no other is running in the app; the library is open again at its end
    private suspend fun run(
        db: ZoteroDB, first: SyncStatus, complete: Boolean, upload: SyncUpload?,
        sending: Boolean, downloading: Set<SyncStage>,
    ): Unit = coroutineScope {
        if (upload != null) send(upload)
        if (sending) downloading.forEach { report(it) { state -> state.copy(phase = StageState.Phase.RUNNING) } }
        // beside the passes, not one of them: it ends with the sync, answered or not
        val counting = if (first.firstSync && complete) launch { countFirstSync(db) } else null
        try {
            coroutineScope {
                launch { loadItems(db) }
                if (complete) {
                    launch { loadCollections(db) }
                    launch { loadTrashedItems(db) }
                }
            }
            loadAnnotations(db)
            removeDeleted(db)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("zotero", "sync of ${db.groupID} failed: $e")
            failUnfinished(e)
        } finally {
            counting?.cancel()
            childrenGroup = null
        }
        // reloads what's stored and stops the sync animation, whatever happened above
        openLibrary(db)
    }

    // the stages not done when something unexpected ended the sync
    private fun failUnfinished(e: Throwable) {
        val unfinished = status?.stages?.filterValues {
            it.phase == StageState.Phase.WAITING || it.phase == StageState.Phase.RUNNING
        }?.keys.orEmpty()
        unfinished.forEach { report(it, failure(e)) }
    }

    /** Opens [db] again from the database; returns once it's open. */
    private suspend fun openLibrary(db: ZoteroDB) = syncChangeListener.openLibrary(db)

    /** After the library is open and the animation stopped: runs the first queued sync (the rest after it). */
    private fun finishSync() {
        syncing = false
        status?.let { begin(it.copy(running = false, queued = null)) }
        queued.keys.firstOrNull()?.let { group ->
            val next = queued.remove(group)!!
            startCompleteSync(next.db, next.upload)
        }
    }

    /**
     * Sends this device's changes, the sync's first stage when it lists one (anything
     * waited when the sync began). The sender reports its own problems; if it fails
     * outright, the stage says so and the download runs all the same, as it does offline.
     */
    private suspend fun send(upload: SyncUpload) {
        val listed = status?.stages?.containsKey(SyncStage.EDITS) == true
        try {
            upload.send()
            if (listed) report(SyncStage.EDITS) { it.copy(phase = StageState.Phase.DONE) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("zotero", "sending this device's changes failed: $e")
            if (listed) report(SyncStage.EDITS, failure(e))
        }
    }

    /**
     * The library's tag colours, beside the sync rather than one of its stages: they only
     * decorate the list, so a failure is logged, not reported, and the next sync asks again.
     * Stored in preferences, whose change the list listens for (an unchanged value
     * notifies nobody).
     */
    private fun syncTagColors(groupID: Int) {
        scope.launch {
            try {
                withContext(io) { preferenceManager.setTagColors(groupID, zoteroAPI.getTagColors(groupID)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("zotero", "tag colours of library $groupID not synced: $e")
            }
        }
    }

    /**
     * The reader's positions, sent and fetched beside the sync as tag colours are: a
     * failure (offline, say) is logged and the next sync tries again. They are the user's,
     * not a library's, so any library's sync shares them all; Zotero sends only those
     * changed since the last time.
     */
    private fun syncReadingPositions() {
        val positions = positions ?: return
        scope.launch {
            try {
                withContext(io) { positions.sync() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("zotero", "reading positions not synced: $e")
            }
        }
    }

    /**
     * The stages a complete sync of [db] would have (sending [upload] first), none of them
     * started: the sync dialog lists them before the sync begins, so its lines stay the
     * same from then to the end. Not [SyncStatus.running].
     */
    fun plannedStatus(db: ZoteroDB, upload: SyncUpload? = null): SyncStatus =
        initialStatus(db, upload, StageState()).let { status ->
            status.copy(running = false, stages = status.stages.mapValues { (_, state) ->
                if (state.phase == StageState.Phase.RUNNING) StageState() else state
            })
        }

    /**
     * The stages of a complete sync of [db] about to start; a first sync has two item
     * passes. Sending [upload] is listed first, as [sending], when it has changes (listed
     * only then: "sent" for nothing would mislead). Annotations are listed from the start
     * when they will be fetched, so their line doesn't appear near the end.
     */
    private fun initialStatus(db: ZoteroDB, upload: SyncUpload? = null, sending: StageState = StageState()): SyncStatus {
        val progress = db.getDownloadProgress()
        val first = progress?.scope == ItemScope.TOP || progress?.scope == ItemScope.CHILDREN ||
                (progress == null && db.getLibraryVersion() <= 0)
        val running = StageState(StageState.Phase.RUNNING)
        val items = if (!first) {
            mapOf(SyncStage.ITEMS to running)
        } else if (progress?.scope == ItemScope.CHILDREN) {
            mapOf(SyncStage.ITEMS to StageState(StageState.Phase.DONE), SyncStage.CHILDREN to running)
        } else {
            mapOf(SyncStage.ITEMS to running, SyncStage.CHILDREN to StageState())
        }
        val edits = if (upload?.hasChanges() == true) mapOf(SyncStage.EDITS to sending) else emptyMap()
        return SyncStatus(
            db.groupID, first, fetchedBefore = db.getLastSyncedTimestamp(),
            stages = edits + items + mapOf(SyncStage.COLLECTIONS to running, SyncStage.TRASH to running) +
                    annotationsStage() + mapOf(SyncStage.DELETIONS to StageState()),
        )
    }

    // the annotations pass, listed from the start when it will run (loadAnnotations)
    private fun annotationsStage(): Map<SyncStage, StageState> =
        if (annotations?.wanted() == true) mapOf(SyncStage.ANNOTATIONS to StageState()) else emptyMap()

    /**
     * Asks Zotero how many items each pass of a first sync of [db] will fetch, so the
     * toolbar's percentage weighs them by size from the start (SyncStatus.percent). A
     * count a pass has reported itself is kept; without an answer, the passes go by halves.
     */
    private suspend fun countFirstSync(db: ZoteroDB) {
        val (top, children) = try {
            withContext(io) {
                zoteroAPI.countItems(db.groupID, ItemScope.TOP).await() to
                        zoteroAPI.countItems(db.groupID, ItemScope.CHILDREN).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d("zotero", "counting the first sync's items failed: $e")
            return
        }
        if (status?.running != true || status?.groupID != db.groupID) return
        status = status?.copy(counted = true)
        report(SyncStage.ITEMS) { if (it.total == 0) it.copy(total = top) else it }
        report(SyncStage.CHILDREN) { if (it.total == 0) it.copy(total = children) else it }
    }

    private suspend fun loadCollections(db: ZoteroDB) {
        var version = -1
        var received = 0
        try {
            zoteroAPI.getCollections(db.getCollectionsVersion(), db.groupID).asFlow()
                .map { response ->
                    // written as they come, on the network's thread
                    if (response.collections.isNotEmpty()) {
                        val collectionObjects = response.collections.map { Collection(it, db.groupID) }
                        zoteroDatabase.writeCollections(collectionObjects).blockingAwait()
                    }
                    response
                }
                .flowOn(io)
                .collect { response ->
                    if (version == -1) version = response.lastModifiedVersion
                    received += response.collections.size
                    report(SyncStage.COLLECTIONS) { it.copy(done = received, total = response.totalResults) }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpToDateException) {
            Log.d("zotero", "local copy of collections is already up to date.")
            report(SyncStage.COLLECTIONS) { it.copy(phase = StageState.Phase.UP_TO_DATE) }
            return
        } catch (e: APIKeyRevokedException) {
            report(SyncStage.COLLECTIONS, failure(e))
            syncChangeListener.createErrorAlert(
                "API key no longer valid",
                "Zotero rejected this app's API key (it may have been revoked). " +
                        "To sign in again, choose Settings → Sign out."
            ) {}
            return
        } catch (e: Exception) {
            report(SyncStage.COLLECTIONS, failure(e))
            reportError("Couldn't sync collections", e)
            return
        }
        Log.d("zotero", "finished getting collections.")
        // only now are they complete up to this version; on an error the stored version
        // stays and the next sync asks again
        if (version > 0) db.setCollectionsVersion(version)
        report(SyncStage.COLLECTIONS) { it.copy(phase = StageState.Phase.DONE) }
    }

    private suspend fun loadTrashedItems(db: ZoteroDB) {
        var received = 0
        var trashLibraryVersion = 0
        try {
            zoteroAPI.getTrashedItems(db.groupID, db.getTrashVersion()).asFlow()
                .map { response ->
                    // a page in one transaction, as the items' pass does; Zotero marks each
                    // one "deleted", which is what puts it in the trash here too
                    zoteroDatabase.writeItemPOJOs(db.groupID, response.items).blockingAwait()
                    response
                }
                .flowOn(io)
                .collect { response ->
                    received += response.items.size
                    // the first page's, as for items: the trash can change while it pages,
                    // and items trashed meanwhile may be on pages already read; stored as
                    // a later version, they would never be fetched
                    if (trashLibraryVersion == 0) trashLibraryVersion = response.LastModifiedVersion
                    report(SyncStage.TRASH) { it.copy(done = received, total = response.totalResults) }
                    Log.d("zotero", "received $received of ${response.totalResults} trash items")
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpToDateException) {
            Log.d("zotero", "trashed items has not changed")
            report(SyncStage.TRASH) { it.copy(phase = StageState.Phase.UP_TO_DATE) }
            return
        } catch (e: Exception) {
            Log.e("zotero", "got error from request to /trash $e")
            report(SyncStage.TRASH, failure(e))
            return
        }
        db.setTrashVersion(trashLibraryVersion)
        report(SyncStage.TRASH) { it.copy(phase = StageState.Phase.DONE) }
    }

    private suspend fun loadItems(db: ZoteroDB) {
        val progress = db.getDownloadProgress()
        when {
            progress?.scope == ItemScope.CHILDREN ->
                downloadItems(db, ItemScope.CHILDREN, progress, progress.libraryVersion)
            progress != null -> downloadItems(db, progress.scope, progress, -1)
            // a first sync, or one starting over: top-level items first (see ItemScope)
            db.getLibraryVersion() <= 0 -> downloadItems(db, ItemScope.TOP, null, -1)
            else -> downloadItems(db, ItemScope.ALL, null, -1)
        }
    }

    /**
     * Downloads the items in [itemScope], continuing [progress] if a download of them
     * stopped partway. [startVersion] is the library version a first sync began at once its
     * top-level pass fixed it, else -1: the first page's. A first sync's [ItemScope.TOP]
     * pass is followed by its [ItemScope.CHILDREN] pass, with the library open meanwhile;
     * only the end of that sets the items version, so a sync cut off in between never
     * leaves later syncs skipping the children.
     */
    private suspend fun downloadItems(
        db: ZoteroDB,
        itemScope: ItemScope,
        progress: ItemsDownloadProgress?,
        startVersion: Int,
    ) {
        childrenGroup = if (itemScope == ItemScope.CHILDREN) db.groupID else null
        if (itemScope == ItemScope.CHILDREN) openBeforeChildren(db)
        var libraryVersion = startVersion // -1: the first page's
        var downloaded = progress?.nDownloaded ?: 0
        var shownAt = now()
        var shownOnce = false
        try {
            zoteroAPI.getItems(db.getLibraryVersion(), db.groupID, downloadProgress = progress, scope = itemScope)
                .asFlow()
                .map { response ->
                    Log.d("zotero", "About to write ${response.items.size} items to DB for groupID=${db.groupID}")
                    zoteroDatabase.writeItemPOJOs(db.groupID, response.items).blockingAwait()
                    response
                }
                .flowOn(io)
                .collect { response ->
                    // The version the download started from, not the latest page's: if the
                    // library changes while it pages through, items changed meanwhile can
                    // move to pages already read. Stored as the newer version, they would
                    // never be fetched; from the first, the next sync fetches them.
                    if (libraryVersion == -1) libraryVersion = response.LastModifiedVersion
                    downloaded += response.items.size

                    if (downloaded < response.totalResults) {
                        db.setDownloadProgress(
                            ItemsDownloadProgress(libraryVersion, downloaded, response.totalResults, itemScope)
                        )
                    }
                    report(stageOf(itemScope)) {
                        it.copy(phase = StageState.Phase.RUNNING, done = downloaded, total = response.totalResults)
                    }
                    Log.d("zotero", "got $downloaded of ${response.totalResults} items ($itemScope)")
                    // a first sync's list fills as the items come: the top-level items from
                    // the first page on, then the attachment icons, filters and note search
                    val firstPage = itemScope == ItemScope.TOP && !shownOnce
                    if (itemScope != ItemScope.ALL && (firstPage || now() - shownAt >= SHOW_NEW_ITEMS_EVERY_MS)) {
                        shownAt = now()
                        shownOnce = true
                        syncChangeListener.showNewItems(db)
                    }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpToDateException) {
            // no message: the sync icon stops, and the sync dialog says "Up to date"
            Log.d("zotero", "our items are already up to date.")
            report(stageOf(itemScope)) { it.copy(phase = StageState.Phase.UP_TO_DATE) }
            db.updateDatabaseLastSyncedTimestamp()
            return
        } catch (e: LibraryVersionMisMatchException) {
            if (itemScope == ItemScope.CHILDREN) {
                // the top-level items stay; the children again from the start. The first
                // pass's version is still the one stored at the end, so the next sync
                // fetches whatever changed meanwhile.
                Log.d("zotero", "library changed during the children pass, restarting it")
                db.setDownloadProgress(ItemsDownloadProgress(libraryVersion, 0, 0, ItemScope.CHILDREN))
                report(SyncStage.CHILDREN) { StageState(StageState.Phase.RUNNING) }
                return downloadItems(db, ItemScope.CHILDREN, null, libraryVersion)
            }
            // again without the progress
            Log.d("zotero", "mismatched, reloading items.")
            db.destroyDownloadProgress()
            report(SyncStage.ITEMS) { StageState(StageState.Phase.RUNNING) }
            syncChangeListener.notify("The library changed in Zotero during the sync. Starting over.")
            return loadItems(db)
        } catch (e: Exception) {
            Log.e("zotero", "items ($itemScope) not synced: $e")
            report(stageOf(itemScope), failure(e))
            reportError("Couldn't sync items", e)
            return
        }

        Log.d("zotero", "load Items ($itemScope) complete")
        if (itemScope == ItemScope.TOP) {
            // stored before the library opens, so a sync cut off now resumes here
            db.setDownloadProgress(ItemsDownloadProgress(libraryVersion, 0, 0, ItemScope.CHILDREN))
            report(SyncStage.ITEMS) { it.copy(phase = StageState.Phase.DONE) }
            // keeps the count asked for at the start (countFirstSync)
            report(SyncStage.CHILDREN) { it.copy(phase = StageState.Phase.RUNNING) }
            syncChangeListener.notify("Library ready. Attachment details and notes are still downloading.")
            return downloadItems(db, ItemScope.CHILDREN, null, libraryVersion)
        }
        if (itemScope == ItemScope.ALL && db.getLibraryVersion() > -1) {
            syncChangeListener.notify(when (downloaded) {
                0 -> "Already up to date."
                1 -> "Updated 1 item."
                else -> "Updated $downloaded items."
            })
        }
        report(stageOf(itemScope)) { it.copy(phase = StageState.Phase.DONE) }
        db.destroyDownloadProgress()
        db.setItemsVersion(libraryVersion)
        db.updateDatabaseLastSyncedTimestamp()
    }

    private fun stageOf(scope: ItemScope) = if (scope == ItemScope.CHILDREN) SyncStage.CHILDREN else SyncStage.ITEMS

    /**
     * Shows the library while its attachment records and notes download: not waited for,
     * but begun at once (undispatched, up to its first wait), before the download starts.
     */
    private fun openBeforeChildren(db: ZoteroDB) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { syncChangeListener.openLibrary(db) }
    }

    /**
     * The annotations pass (AnnotationSync), after the items and before the deletions,
     * which may name annotations too. Listed only while they are wanted (AnnotationSync).
     * A failure is reported in the details and the sync goes on: the next one asks again.
     */
    private suspend fun loadAnnotations(db: ZoteroDB) {
        val sync = annotations ?: return
        val shown = sync.wanted()
        if (shown) report(SyncStage.ANNOTATIONS) { it.copy(phase = StageState.Phase.RUNNING) }
        try {
            val received = withContext(io) {
                sync.download(db) { done, total ->
                    // on the network's thread: reported from the main one
                    if (shown) scope.launch { report(SyncStage.ANNOTATIONS) { it.copy(done = done, total = total) } }
                }
            }
            if (shown) report(SyncStage.ANNOTATIONS) {
                if (received < 0) it.copy(phase = StageState.Phase.UP_TO_DATE)
                else it.copy(phase = StageState.Phase.DONE, done = received, total = received)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("zotero", "annotations of ${db.groupID} not synced: $e")
            if (shown) report(SyncStage.ANNOTATIONS, failure(e))
        }
    }

    /** Mirrors what was deleted in Zotero since the last check; a failure is reported and the sync ends as usual. */
    private suspend fun removeDeleted(db: ZoteroDB) {
        report(SyncStage.DELETIONS) { it.copy(phase = StageState.Phase.RUNNING) }
        try {
            updateDeletedEntries(db)
            report(SyncStage.DELETIONS) { it.copy(phase = StageState.Phase.DONE) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("zotero", "there was an error processing deleted Entries, $e")
            report(SyncStage.DELETIONS, failure(e))
            reportError("Couldn't sync deletions", e)
        }
    }

    // nothing to ask while the library's version is the one last checked
    private suspend fun updateDeletedEntries(db: ZoteroDB) {
        val deletedItemsCheckVersion = db.getLastDeletedItemsCheckVersion()
        val libraryVersion = db.getLibraryVersion()
        if (deletedItemsCheckVersion == libraryVersion) {
            Log.d("zotero", "not checking deleted items because library hasn't changed. $libraryVersion")
            return
        }
        withContext(io) {
            val deleted = zoteroAPI.getDeletedEntries(deletedItemsCheckVersion, db.groupID).await()
            zoteroDatabase.deleteEntries(deleted.items, deleted.collections)
            Log.d("zotero", "Setting deletedLibraryVersion to $libraryVersion from $deletedItemsCheckVersion")
            db.setLastDeletedItemsCheckVersion(libraryVersion)
        }
    }

    companion object {
        // how often the list is redrawn while a first sync's items arrive: each redraw
        // re-reads the rows on screen, and the list grows under the reader
        const val SHOW_NEW_ITEMS_EVERY_MS = 10_000L

        /** The default [oneAtATime]: one sync at a time in the app, whichever screen started it. */
        val processWide = Mutex()
    }
}
