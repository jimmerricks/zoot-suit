package com.mickstarify.zooforzotero.ZoteroAPI.Syncing

import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.ZoteroAPI.ItemScope
import com.mickstarify.zooforzotero.ZoteroAPI.Model.ItemPOJO
import com.mickstarify.zooforzotero.ZoteroAPI.LibraryVersionMisMatchException
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPIItemsResponse
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationSync
import com.mickstarify.zooforzotero.ZoteroStorage.Database.GroupInfo
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ZoteroDatabase
import com.mickstarify.zooforzotero.ZoteroStorage.ZoteroDB.ItemsDownloadProgress
import com.mickstarify.zooforzotero.ZoteroStorage.ZoteroDB.ZoteroDB
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.subjects.PublishSubject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * The order of a sync's item passes, and what each leaves stored. The sync runs on one
 * eager test dispatcher, as its main thread and as its io: with the API's sources
 * synchronous, a sync asked for has run as far as it can when the call returns.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncManagerTest {
    // what ZoteroDB keeps in its preferences
    private var itemsVersion = -1
    private var progress: ItemsDownloadProgress? = null
    private val events = mutableListOf<String>()

    private val db = mock<ZoteroDB> {
        on { groupID } doReturn GroupInfo.NO_GROUP_ID
        on { getLibraryVersion() } doAnswer { itemsVersion }
        on { setItemsVersion(any()) } doAnswer { itemsVersion = it.getArgument(0); events += "version $itemsVersion"; Unit }
        on { getDownloadProgress() } doAnswer { progress }
        on { setDownloadProgress(any()) } doAnswer { progress = it.getArgument(0); Unit }
        on { destroyDownloadProgress() } doAnswer { progress = null; Unit }
        on { getLastDeletedItemsCheckVersion() } doAnswer { itemsVersion }
    }
    private val database = mock<ZoteroDatabase> {
        on { writeItemPOJOs(any(), any()) } doReturn Completable.complete()
    }
    private val api = mock<ZoteroAPI> {
        // up to date: the items pass decides when a sync ends
        on { getCollections(any(), any()) } doReturn Observable.empty()
        on { getTrashedItems(any(), any()) } doReturn Observable.empty()
        // a first sync's counts (countFirstSync); tests that want them answer it
        on { countItems(any(), any()) } doReturn Single.never()
    }
    private val listener = object : OnSyncChangeListener {
        override fun createErrorAlert(title: String, message: String, onClick: () -> Unit) {}
        override fun notify(message: String) {}
        override suspend fun openLibrary(db: ZoteroDB) { events += "open" }
        override fun showNewItems(db: ZoteroDB) { events += "show" }
        override fun showSyncStatus(status: SyncStatus) { statuses += status }
    }
    private val statuses = mutableListOf<SyncStatus>()
    private var clock = 0L
    private val dispatcher = UnconfinedTestDispatcher()

    // each test its own lock: a sync a test leaves unfinished mustn't hold up the next test's
    private fun syncManager(annotations: AnnotationSync? = null, oneAtATime: Mutex = Mutex()) = SyncManager(
        api, mock<PreferenceManager>(), database, listener, now = { clock }, annotations = annotations,
        scope = TestScope(dispatcher), io = dispatcher, oneAtATime = oneAtATime,
    )

    private var sync = syncManager()

    private fun page(version: Int, total: Int) = ZoteroAPIItemsResponse(emptyList(), version, total)

    private fun serve(scope: ItemScope, vararg pages: ZoteroAPIItemsResponse) {
        whenever(api.getItems(any(), any(), anyOrNull(), eq(scope))) doAnswer {
            events += "fetch $scope"
            Observable.fromArray(*pages)
        }
    }

    @Test
    fun firstSyncOpensTheLibraryBetweenTopLevelItemsAndChildren() {
        serve(ItemScope.TOP, page(100, 0))
        serve(ItemScope.CHILDREN, page(101, 0)) // changed meanwhile

        sync.startCompleteSync(db)

        // the library opens before the children come, and again once all is in;
        // the list shows the first page of top-level items as soon as it's in
        assertEquals(listOf("fetch TOP", "show", "open", "fetch CHILDREN", "version 100", "open"), events)
        assertEquals(100, itemsVersion) // the first pass's: the next sync fetches what changed since
        assertNull(progress)
        assertFalse(sync.isSyncing())
    }

    @Test
    fun aSyncCutOffAfterTheTopLevelPassResumesWithTheChildren() {
        serve(ItemScope.TOP, page(100, 0))
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.CHILDREN))) doReturn
                Observable.error(java.io.IOException("offline"))

        sync.startCompleteSync(db)

        assertEquals(-1, itemsVersion) // not set: a later sync mustn't skip the children
        assertEquals(ItemsDownloadProgress(100, 0, 0, ItemScope.CHILDREN), progress)

        events.clear()
        serve(ItemScope.CHILDREN, page(100, 0))
        sync = syncManager() // the app restarted
        sync.startCompleteSync(db)
        assertEquals(listOf("open", "fetch CHILDREN", "version 100", "open"), events)
    }

    @Test
    fun aChangedLibraryRestartsOnlyTheChildren() {
        progress = ItemsDownloadProgress(100, 300, 900, ItemScope.CHILDREN)
        var calls = 0
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.CHILDREN))) doAnswer {
            events += "fetch CHILDREN from ${it.getArgument<ItemsDownloadProgress?>(2)?.nDownloaded ?: 0}"
            if (calls++ == 0) Observable.error(LibraryVersionMisMatchException("x"))
            else Observable.just(page(105, 0))
        }

        sync.startCompleteSync(db)

        assertEquals(
            listOf("open", "fetch CHILDREN from 300", "open", "fetch CHILDREN from 0", "version 100", "open"),
            events
        )
    }

    @Test
    fun aSyncFromAnotherScreenWaitsForTheRunningOne() {
        itemsVersion = 500
        val running = PublishSubject.create<ZoteroAPIItemsResponse>()
        var calls = 0
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.ALL))) doAnswer {
            events += "fetch ALL"
            if (calls++ == 0) running else Observable.just(page(520, 0))
        }
        // the screen left with its sync still going, and the one opened after it
        val lock = Mutex()
        val left = syncManager(oneAtATime = lock)
        val opened = syncManager(oneAtATime = lock)

        left.startCompleteSync(db)
        opened.startCompleteSync(db)
        assertEquals(listOf("fetch ALL"), events)
        assertTrue(opened.isSyncing())

        running.onNext(page(510, 0))
        running.onComplete()
        assertEquals(listOf("fetch ALL", "version 510", "open", "fetch ALL", "version 520", "open"), events)
        assertFalse(opened.isSyncing())
    }

    @Test
    fun laterSyncsFetchEverythingChangedInOnePass() {
        itemsVersion = 500
        serve(ItemScope.ALL, page(510, 0))

        sync.startCompleteSync(db)

        assertEquals(listOf("fetch ALL", "version 510", "open"), events)
    }

    @Test
    fun theListIsRedrawnEveryTenSecondsWhileChildrenArrive() {
        progress = ItemsDownloadProgress(100, 0, 0, ItemScope.CHILDREN)
        // a page every 6 s, timed as each is written: the source runs ahead of the sync
        // (a buffer between them, as observeOn had), and the sync reads the clock per page
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.CHILDREN))) doReturn
                Observable.fromArray(page(100, 400), page(100, 400), page(100, 400), page(100, 400))
        whenever(database.writeItemPOJOs(any(), any())) doAnswer {
            clock += 6_000
            Completable.complete()
        }

        sync.startCompleteSync(db)

        // at 12 s and 24 s
        assertEquals(listOf("open", "show", "show", "version 100", "open"), events)
    }

    @Test
    fun theChildrenPassIsKnownWhileItRuns() {
        val seen = mutableListOf<Boolean>()
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.TOP))) doReturn
                Observable.just(page(100, 0)).doOnNext { seen += sync.isLoadingChildren(GroupInfo.NO_GROUP_ID) }
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.CHILDREN))) doReturn
                Observable.just(page(100, 0)).doOnNext {
                    seen += sync.isLoadingChildren(GroupInfo.NO_GROUP_ID)
                    seen += sync.isLoadingChildren(1234) // another library
                }

        sync.startCompleteSync(db)

        assertEquals(listOf(false, true, false), seen)
        assertFalse(sync.isLoadingChildren(GroupInfo.NO_GROUP_ID))
    }

    @Test
    fun aFirstSyncReportsBothItemPassesAndEnds() {
        serve(ItemScope.TOP, page(100, 250), page(100, 250))
        serve(ItemScope.CHILDREN, page(100, 0))

        sync.startCompleteSync(db)

        val first = statuses.first()
        assertTrue(first.firstSync)
        assertEquals(StageState.Phase.WAITING, first.stages[SyncStage.CHILDREN]?.phase)
        // the toolbar's count while top-level items arrive (pages are empty here: 0 each)
        assertTrue(statuses.any { it.itemProgress() == (0 to 250) })
        val last = statuses.last()
        assertFalse(last.running)
        assertEquals(StageState.Phase.DONE, last.stages[SyncStage.ITEMS]?.phase)
        assertEquals(StageState.Phase.DONE, last.stages[SyncStage.CHILDREN]?.phase)
        assertEquals(StageState.Phase.DONE, last.stages[SyncStage.DELETIONS]?.phase)
        assertNull(last.itemProgress())
    }

    @Test
    fun laterSyncsHaveOneItemPass() {
        itemsVersion = 500
        serve(ItemScope.ALL, page(510, 0))

        sync.startCompleteSync(db)

        assertFalse(statuses.first().firstSync)
        assertEquals(
            listOf(SyncStage.ITEMS, SyncStage.COLLECTIONS, SyncStage.TRASH, SyncStage.DELETIONS),
            statuses.first().ordered().map { it.first }
        )
    }

    @Test
    fun aStageCutOffOfflineSaysSo() {
        itemsVersion = 500
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.ALL))) doReturn
                Observable.error(java.net.UnknownHostException("api.zotero.org"))

        sync.startCompleteSync(db)

        val items = statuses.last().stages[SyncStage.ITEMS]
        assertEquals(StageState.Phase.FAILED, items?.phase)
        assertEquals("offline", items?.error)
    }

    @Test
    fun aStageTimingOutSaysSoRatherThanOffline() {
        itemsVersion = 500
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.ALL))) doReturn
                Observable.error(java.net.SocketTimeoutException("timeout"))

        sync.startCompleteSync(db)

        val items = statuses.last().stages[SyncStage.ITEMS]
        assertEquals(StageState.Phase.FAILED, items?.phase)
        assertEquals("Zotero didn't answer in time", items?.error)
    }

    @Test
    fun anItemsSyncDuringASyncWaitsForIt() {
        itemsVersion = 500
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.ALL))) doAnswer {
            events += "fetch ALL"
            Observable.never()
        }
        sync.startCompleteSync(db)

        sync.startItemsSync(db) // a note was saved meanwhile

        assertEquals(listOf("fetch ALL"), events) // not a second download alongside
        assertEquals(GroupInfo.NO_GROUP_ID, statuses.last().queued)
    }

    @Test
    fun syncsOfTwoLibrariesAskedForDuringASyncBothRunAfterIt() {
        itemsVersion = 500
        val running = io.reactivex.rxjava3.subjects.PublishSubject.create<ZoteroAPIItemsResponse>()
        var myLibraryFetches = 0
        val groupRunning = io.reactivex.rxjava3.subjects.PublishSubject.create<ZoteroAPIItemsResponse>()
        whenever(api.getItems(any(), any(), anyOrNull(), any())) doAnswer {
            val library = it.getArgument<Int>(1)
            events += "fetch $library"
            when {
                library == 7 -> groupRunning
                ++myLibraryFetches == 1 -> running
                else -> Observable.never()
            }
        }
        val group = mock<ZoteroDB> {
            on { groupID } doReturn 7
            on { getLibraryVersion() } doReturn 300
            on { getLastDeletedItemsCheckVersion() } doReturn 300
        }
        sync.startItemsSync(db)

        sync.startItemsSync(group) // a group refreshing
        sync.startItemsSync(db) // then this device's edits went up: neither replaces the other
        sync.startItemsSync(group) // already waiting

        running.onComplete()
        groupRunning.onComplete()
        assertEquals(listOf("fetch -1", "open", "fetch 7", "open", "fetch -1"), events.filter { it.startsWith("fetch") || it == "open" })
    }

    @Test
    fun aFirstSyncCountsBothPassesAtTheStart() {
        whenever(api.countItems(any(), eq(ItemScope.TOP))) doReturn Single.just(10_306)
        whenever(api.countItems(any(), eq(ItemScope.CHILDREN))) doReturn Single.just(8_007)
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.TOP))) doReturn Observable.never()

        sync.startCompleteSync(db)

        val now = statuses.last()
        assertTrue(now.counted)
        assertEquals(10_306, now.stages[SyncStage.ITEMS]?.total)
        assertEquals(8_007, now.stages[SyncStage.CHILDREN]?.total)
        assertEquals(0, now.percent())
    }

    @Test
    fun anItemsSyncListsTheAnnotationsPassItWillReach() {
        itemsVersion = 500
        whenever(api.getItems(any(), any(), anyOrNull(), eq(ItemScope.ALL))) doReturn Observable.never()
        val annotations = mock<AnnotationSync> { on { wanted() } doReturn true }
        sync = syncManager(annotations)

        sync.startItemsSync(db)

        assertEquals(
            listOf(SyncStage.ITEMS, SyncStage.ANNOTATIONS, SyncStage.DELETIONS),
            statuses.first().ordered().map { it.first }
        )
    }

    @Test
    fun aSyncThatFailsUnexpectedlyStillEnds() {
        itemsVersion = 500
        serve(ItemScope.ALL, page(510, 0))
        doThrow(IllegalStateException("disk full")).whenever(db).setItemsVersion(any())

        sync.startCompleteSync(db)

        // the library opened again, the sync over, the stages it didn't reach failed
        assertEquals("open", events.last())
        assertFalse(sync.isSyncing())
        val last = statuses.last()
        assertFalse(last.running)
        assertEquals(StageState.Phase.FAILED, last.stages[SyncStage.DELETIONS]?.phase)
        assertEquals("disk full", last.stages[SyncStage.DELETIONS]?.error)
    }

    /** This device's changes: [hasChanges] as given; send() logs "send", then waits for the next of [gates], if any. */
    private inner class Changes(private val hasChanges: Boolean = true) : SyncUpload {
        val gates = ArrayDeque<CompletableDeferred<Unit>>()
        override fun hasChanges() = hasChanges
        override suspend fun send() {
            events += "send"
            gates.removeFirstOrNull()?.await()
        }
    }

    @Test
    fun aSyncSendsThisDevicesChangesFirst() {
        itemsVersion = 500
        serve(ItemScope.ALL, page(510, 0))
        val sent = CompletableDeferred<Unit>()
        val changes = Changes().apply { gates += sent }

        sync.startCompleteSync(db, changes)

        // listed first; the download's passes wait while the changes go up
        val sending = statuses.last()
        assertEquals(SyncStage.EDITS, sending.ordered().first().first)
        assertEquals(StageState.Phase.RUNNING, sending.stages[SyncStage.EDITS]?.phase)
        assertEquals(StageState.Phase.WAITING, sending.stages[SyncStage.ITEMS]?.phase)
        assertEquals(listOf("send"), events)

        sent.complete(Unit)

        assertEquals(listOf("send", "fetch ALL", "version 510", "open"), events)
        assertEquals(StageState.Phase.DONE, statuses.last().stages[SyncStage.EDITS]?.phase)
    }

    @Test
    fun aSyncAskedForWhileChangesGoUpWaitsForIt() {
        itemsVersion = 500
        serve(ItemScope.ALL, page(510, 0))
        val firstSend = CompletableDeferred<Unit>()
        val changes = Changes().apply { gates += firstSend }

        sync.startCompleteSync(db, changes)
        sync.startCompleteSync(db, changes) // the list pulled down again meanwhile

        // not sent twice at once: the second waits behind the first
        assertEquals(listOf("send"), events)
        assertEquals(GroupInfo.NO_GROUP_ID, statuses.last().queued)

        firstSend.complete(Unit)

        // the first sync ends; the second sends what's left, then downloads
        assertEquals(
            listOf("send", "fetch ALL", "version 510", "open", "send", "fetch ALL", "version 510", "open"),
            events
        )
        assertFalse(sync.isSyncing())
    }

    @Test
    fun nothingToSendListsNoEditsStage() {
        itemsVersion = 500
        serve(ItemScope.ALL, page(510, 0))

        sync.startCompleteSync(db, Changes(hasChanges = false))

        assertEquals(listOf("send", "fetch ALL", "version 510", "open"), events) // still asked: the count may be stale
        assertNull(statuses.first().stages[SyncStage.EDITS])
        assertNull(statuses.last().stages[SyncStage.EDITS])
    }

    @Test
    fun aFailedSendStillDownloads() {
        itemsVersion = 500
        serve(ItemScope.ALL, page(510, 0))
        val failing = object : SyncUpload {
            override fun hasChanges() = true
            override suspend fun send() = throw IllegalStateException("store closed")
        }

        sync.startCompleteSync(db, failing)

        assertEquals(listOf("fetch ALL", "version 510", "open"), events)
        assertEquals(StageState.Phase.FAILED, statuses.last().stages[SyncStage.EDITS]?.phase)
    }

    @Test
    fun theSyncDialogsPlanListsTheChangesToSend() {
        itemsVersion = 500
        val planned = sync.plannedStatus(db, Changes())
        assertFalse(planned.running)
        assertEquals(SyncStage.EDITS, planned.ordered().first().first)
        assertTrue(planned.stages.values.all { it.phase == StageState.Phase.WAITING })
        assertNull(sync.plannedStatus(db, Changes(hasChanges = false)).stages[SyncStage.EDITS])
    }

    @Test
    fun aTrashPageIsWrittenInOneGoAndItsFirstVersionKept() {
        itemsVersion = 100
        serve(ItemScope.ALL, page(100, 0))
        fun trashed(key: String) = ItemPOJO(key, 90, mapOf("itemType" to "book"), emptyList(), emptyList(), emptyList(), deleted = 1)
        val first = ZoteroAPIItemsResponse(listOf(trashed("AAAAAAAA"), trashed("BBBBBBBB")), 120, 3)
        val second = ZoteroAPIItemsResponse(listOf(trashed("CCCCCCCC")), 121, 3)
        whenever(api.getTrashedItems(any(), any())) doReturn Observable.just(first, second)
        val written = mutableListOf<List<String>>()
        whenever(database.writeItemPOJOs(any(), any())) doAnswer {
            written += it.getArgument<List<ItemPOJO>>(1).map { item -> item.ItemKey }
            Completable.complete()
        }
        var trashVersion = 0
        whenever(db.setTrashVersion(any())) doAnswer { trashVersion = it.getArgument(0); Unit }

        sync.startCompleteSync(db)

        // the items pass's empty page, then one write per trash page
        assertEquals(listOf(emptyList(), listOf("AAAAAAAA", "BBBBBBBB"), listOf("CCCCCCCC")), written)
        assertEquals(120, trashVersion)
    }
}
