package com.mickstarify.zooforzotero.LibraryActivity

import android.app.Application
import android.text.format.DateUtils
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import com.mickstarify.zooforzotero.common.DialogText
import com.mickstarify.zooforzotero.SyncSetup.domain.AuthenticationStorageImpl
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryListViewModel
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryLoadingScreenViewModel
import com.mickstarify.zooforzotero.ZoteroAPI.Model.Note
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncStatus
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Collection
import com.mickstarify.zooforzotero.ZoteroStorage.Database.GroupInfo
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationStore
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentLocalState
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentCounts
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentDownloadWorker
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentDownloads
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentKind
import androidx.work.WorkInfo

/**
 * The library screen's logic and what it shows. As a ViewModel it outlives the activity:
 * a rotation keeps the loaded library, the open group and Back, where every rotation
 * once built a new presenter and model, reloaded the library and lost the place. The
 * activity renders the LiveData here and runs [commands]; the work is done by the parts
 * in LibraryComponents, which report back through [LibraryUi].
 */
class LibraryViewModel(application: Application) : AndroidViewModel(application), LibraryUi {
    private val context: Context get() = getApplication()

    /** Calls to the activity on screen, whichever it is; see ScreenCommands. */
    val commands = ScreenCommands<LibraryScreen>()

    // What the screen shows, kept here so a recreated activity just renders it again
    val title = MutableLiveData<String>()
    val subtitle = MutableLiveData<String?>()
    val sidebar = MutableLiveData<List<SidebarRow>>()
    val pendingEdits = MutableLiveData(0)
    /** The running sync, or the last one (running false); null before any. */
    val syncStatus = MutableLiveData<SyncStatus?>()
    val screen = MutableLiveData<AvailableScreens>()
    /** The item screen is open, over the list, on the item last tapped (LibraryListViewModel.getOnItemClicked). */
    val itemOpen = MutableLiveData(false)

    private fun showScreen(next: AvailableScreens) {
        if (screen.value != next) screen.value = next
    }

    private lateinit var libraryListViewModel: LibraryListViewModel
    private lateinit var libraryLoadingViewModel: LibraryLoadingScreenViewModel

    /** Opens My Library ([GroupInfo.NO_GROUP_ID]) or a group at its top, from the sidebar. */
    fun openLibrary(groupId: Int) {
        if (groupId == GroupInfo.NO_GROUP_ID) {
            openMyLibrary()
        } else {
            parts.groups.getGroupById(groupId)?.also {
                parts.sync.startGroupSync(it)
            }
        }
    }

    override fun startUploadingAttachmentProgress(attachment: Item, position: Int, total: Int) {
        commands.send { it.showAttachmentUploadProgress(attachment, position, total) }
    }

    override fun stopUploadingAttachmentProgress() {
        commands.send { it.hideAttachmentUploadProgress() }
    }

    // the settings as the screen last applied them; Settings is another activity
    private var subcollectionItemsShown: Boolean? = null
    private var groupLibrariesShown: Boolean? = null

    fun onResume() {
        if (library.isLoaded()) {
            checkAttachmentStorageAccess()
            parts.deviceState.refresh()
            val shown = subcollectionItemsShown
            if (shown != null && shown != parts.preferences.showSubcollectionItems()) {
                redisplayItems()
            }
            val groupsOn = parts.preferences.isGroupLibrarySyncEnabled()
            if (groupLibrariesShown != null && groupsOn != groupLibrariesShown) {
                setGroupLibrariesEnabled(groupsOn)
            }
            groupLibrariesShown = groupsOn
        }
        // A sync that ended while the activity was stopped (display asleep) couldn't leave
        // the loading screen: navigation is refused once the activity has saved its state.
        // One that was cut off partway (Doze took the network) continues from its page.
        if (library.isLoaded() && !parts.sync.isSyncing() && !parts.sync.resumeInterruptedSync() &&
            screen.value == AvailableScreens.LIBRARY_LOADING_SCREEN
        ) {
            showScreen(AvailableScreens.LIBRARY_LISTVIEW_SCREEN)
        }
    }

    override fun showGroups() {
        refreshSidebar()
    }

    /**
     * Redraws the sidebar for the open library and what the list shows. A collection
     * opened from elsewhere (Back, a collection row in search) has its parents expanded.
     */
    fun refreshSidebar() {
        val groupId = library.state.currentGroup.id
        val current = navigator.currentCollection()
        if (current != "unset") parts.preferences.setLibraryPlace(groupId, current)
        val tree = CollectionTree(library.collections)
        var expanded = parts.preferences.getSidebarExpandedCollections(groupId)
        val hiddenBy = tree.ancestorsOf(current).filter { it !in expanded }
        if (hiddenBy.isNotEmpty()) {
            expanded = expanded + hiddenBy
            parts.preferences.setSidebarExpandedCollections(groupId, expanded)
        }
        sidebar.value = SidebarRows.build(
            parts.groups.getGroups(), parts.preferences.isSidebarGroupsExpanded(),
            groupId, current, tree, expanded
        )
    }

    fun toggleSidebarGroups() {
        parts.preferences.setSidebarGroupsExpanded(!parts.preferences.isSidebarGroupsExpanded())
        refreshSidebar()
    }

    fun toggleSidebarCollection(key: String) {
        val groupId = library.state.currentGroup.id
        val expanded = parts.preferences.getSidebarExpandedCollections(groupId)
        parts.preferences.setSidebarExpandedCollections(
            groupId, if (key in expanded) expanded - key else expanded + key
        )
        refreshSidebar()
    }

    fun modifyNote(note: Note) {
        parts.edits.modifyNote(note)
    }

    fun trashNote(note: Note) {
        parts.edits.trashNote(note)
    }

    override fun redisplayItems() {
        // Redraws the current place. Called after a sync finishes and after sort/filter changes.
        if (library.isLoaded() && navigator.currentCollection() != "unset") {
            setCollection(navigator.currentCollection())
        }
    }

    fun cancelAttachmentDownload() {
        parts.attachments.cancelAttachmentDownload()
        commands.send { it.hideAttachmentDownloadProgress() }
    }

    fun warmSearchIndex() = parts.lists.warmSearchIndex()

    /** The open library's search, or "" for none. */
    fun currentSearch(): String = parts.lists.librarySearch

    /** Narrows every list of the open library to items matching [query]; "" ends the search. */
    fun search(query: String) {
        parts.lists.librarySearch = query
        redisplayItems()
    }

    fun loadTags(onResult: (List<Pair<String, Int>>) -> Unit) {
        if (library.isLoaded()) parts.lists.loadTags(onResult) else onResult(emptyList())
    }

    /** The open library: GroupInfo.NO_GROUP_ID for My Library, else the group's id. */
    fun currentLibraryId(): Int = library.state.currentGroup.id

    /** The open library's coloured tags, as the last sync stored them. */
    fun currentTagColors(): TagColors = TagColors.parse(parts.preferences.getTagColors(currentLibraryId()))

    fun getLibraryFilter(): LibraryFilter = parts.lists.libraryFilter

    /** Ends the search and the filter, and redraws the list. */
    fun clearSearchAndFilter() {
        parts.lists.librarySearch = ""
        setLibraryFilter(LibraryFilter())
    }

    /** Sets the list's filter and redraws the list. */
    fun setLibraryFilter(filter: LibraryFilter) {
        parts.lists.libraryFilter = filter
        redisplayItems()
    }

    /**
     * How far the bulk downloads are ("Downloading 3 of 12"), null when none are at work:
     * the toolbar's sync icon turns meanwhile, and the sync dialog shows it.
     */
    val downloadProgress = MutableLiveData<String?>(null)

    /**
     * Follows the bulk downloads' workers: [downloadProgress] while they work, the list's
     * PDF badges as files arrive, and what was done when they stop.
     */
    private fun followDownloads() {
        var lastDone = -1
        observe(AttachmentDownloads.workInfos(context)) { infos ->
            val active = infos.any { !it.state.isFinished }
            val running = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
            val done = running?.progress?.getInt(AttachmentDownloadWorker.DONE, -1) ?: -1
            val total = running?.progress?.getInt(AttachmentDownloadWorker.TOTAL, 0) ?: 0
            val status = when {
                !active -> null
                total > 0 && done >= 0 -> "Downloading ${minOf(done + 1, total)} of $total"
                running == null -> "Downloads waiting for a network"
                else -> "Downloading…"
            }
            if (downloadProgress.value != status) downloadProgress.value = status
            if (done != lastDone && library.isLoaded()) parts.deviceState.refresh()
            lastDone = done
            // also a round that ended while the app was away (or killed) is told at start
            if (!active) reportDownloads()
        }
    }

    private fun reportDownloads() {
        val state = AttachmentDownloads.queue(context).takeReport() ?: return
        // the worker records its downloads in the database only: the open library's copy
        // of those records (the md5s an upload or a download checks against) is read again
        if (library.isLoaded()) {
            library.db.loadAttachmentInfoFromDatabase()
                .subscribe({}, { Log.e("zotero", "re-reading the download records failed: $it") })
        }
        if (state.stopped) {
            report("Downloads stopped. ${DialogText.files(state.downloaded)} downloaded.")
        } else if (state.failed == 0) {
            report(
                if (state.downloaded == 0) "No files were downloaded." else "Downloaded ${DialogText.files(state.downloaded)}."
            )
        } else {
            createErrorAlert(
                "Some files weren't downloaded",
                (if (state.downloaded == 0) "${DialogText.files(state.failed)} couldn't be downloaded."
                else "Downloaded ${DialogText.files(state.downloaded)}; ${DialogText.files(state.failed)} couldn't be.") +
                        state.firstError?.let { "\n\n$it" }.orEmpty()
            ) {}
        }
    }

    fun stopDownloads() = AttachmentDownloads.stop(context)

    /** The stored files of the items [keys] by kind (Manage attachments), on the main thread. */
    fun countAttachments(keys: List<String>, onResult: (Map<AttachmentKind, AttachmentCounts>) -> Unit) =
        parts.attachments.countAttachments(keys, onResult)

    /** The keys of the items the list shows (its place, search and filter), in order. */
    fun listedKeys(): List<String> = libraryListViewModel.getItems().value?.rows?.keys ?: emptyList()

    fun downloadAttachments(attachments: List<Item>) = parts.attachments.downloadAttachments(attachments)

    fun findEditedFiles(files: List<Item>, onResult: (List<Item>) -> Unit) = parts.attachments.findEdited(files, onResult)

    fun deleteLocalFiles(files: List<Item>) = parts.attachments.deleteLocalAttachments(files)

    /** The folder the user chose for attachments, or null for the app's own storage. */
    fun chosenAttachmentFolder() = parts.attachmentStorageManager.chosenFolderName()

    /**
     * Toolbar subtitle naming the active search and filter with the count, if the list goes
     * through them; and what the list says if it is empty.
     */
    private fun showFilterSummary() {
        val search = parts.lists.librarySearch
        val filter = parts.lists.libraryFilter
        val shown = parts.lists.lastFilteredCount
        subtitle.value =
            if ((search.isEmpty() && !filter.isActive) || shown == null) null
            else listOfNotNull(
                "Search: “$search”".takeIf { search.isNotEmpty() },
                "Filter: ${filter.describe()}".takeIf { filter.isActive },
                "$shown " + if (shown == 1) "item" else "items",
            ).joinToString(" · ")
        libraryListViewModel.setEmptyMessage(
            EmptyListMessage.forList(
                search, filter, shown != null, navigator.currentCollection(),
                downloading = isDownloadingOpenLibrary(syncStatus.value),
            )
        )
    }

    override fun showLoadingAlertDialog(message: String) {
        commands.send { it.showLoadingAlertDialog(message) }
    }

    override fun hideLoadingAlertDialog() {
        commands.send { it.hideLoadingAlertDialog() }
    }

    override fun attachmentDownloadError(message: String) {
        commands.send { it.hideAttachmentDownloadProgress() }
        if (message == "") {
            createErrorAlert("Couldn't download the file", "Check your connection and try again.") { }
        } else {
            createErrorAlert("Couldn't download the file", message) { }
        }
    }

    override fun finishDownloadingAttachment() {
        commands.send { it.hideAttachmentDownloadProgress() }
    }

    override fun finishLibrary() {
        commands.send { it.finish() }
    }

    override fun confirm(title: String, message: String, action: String, onConfirm: () -> Unit) {
        commands.send { it.confirm(title, message, action, onConfirm) }
    }

    override fun showSyncStatus(status: SyncStatus) {
        val wasDownloading = isDownloadingOpenLibrary(syncStatus.value)
        syncStatus.value = status
        // the empty list was drawn before the first sync began, or says it's downloading
        if (isDownloadingOpenLibrary(status) != wasDownloading) showFilterSummary()
    }

    /** Whether [status] is the open library's first sync, still running. */
    private fun isDownloadingOpenLibrary(status: SyncStatus?): Boolean =
        status != null && status.running && status.firstSync && status.groupID == library.state.currentGroup.id

    /** What the sync details dialog says about [status]. */
    fun syncDetails(status: SyncStatus) = SyncDetails(
        status,
        libraryName = { id ->
            if (id == GroupInfo.NO_GROUP_ID) "My Library" else parts.groups.getGroupById(id)?.name ?: "a group library"
        },
        lastFetched = status.lastFetched(library.library(status.groupID).getLastSyncedTimestamp()),
        formatTime = ::formatTime,
    )

    /** The stages a sync of the open library would have, for the sync dialog before any sync this session. */
    fun plannedSyncStatus() = parts.sync.plannedStatus()

    private fun formatTime(ms: Long) =
        DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)

    /** The edits waiting to sync, a line per item, for the sync dialog. */
    fun describePendingEdits(onResult: (List<String>) -> Unit) = parts.deviceState.describePending(onResult)

    override fun showPendingEdits(count: Int) {
        pendingEdits.value = count
    }

    override fun showAttachmentStates(onDevice: Set<String>, edited: Set<String>) {
        commands.send { it.showAttachmentStates(onDevice, edited) }
    }

    override fun showLibraryList() {
        showScreen(AvailableScreens.LIBRARY_LISTVIEW_SCREEN)
    }

    fun openAttachment(item: Item) {
        parts.attachments.openAttachment(item)
    }

    override fun updateAttachmentDownloadProgress(progress: Long, total: Long) {
        val progressKB = (progress / 1000).toInt()
        val totalKB = (total / 1000).toInt()
        commands.send { it.updateAttachmentDownloadProgress(progressKB, totalKB) }
    }


    fun requestLibraryRefresh() {
        parts.sync.refreshLibrary()
    }

    fun selectItem(
        item: Item,
        longPress: Boolean = false
    ) {
        Log.d("zotero", "pressed ${item.itemType}")
        if (item.itemType == "attachment") {
            this.openAttachment(item)
        } else if (item.itemType == "note") {
            val note = Note(item)
            commands.send { it.showNote(note) }
        } else {
            library.db.completeItem(item)
            selectedItem = item
            itemOpen.value = true
            parts.sync.fetchChildrenWhileSyncing(item)
        }
    }

    fun addNote(item: Item, text: String) = parts.edits.addNote(item, text)

    fun hasPendingEdits(item: Item) = parts.deviceState.hasPendingEdits(item)

    fun canEditItems() = !library.state.isUsingGroup()

    /** Whether a search or filter narrows the list on screen. */
    fun titleTapClears() = parts.preferences.titleTapClears()

    /** The item screen's sections, in the order Settings give. */
    fun itemSections() = parts.preferences.itemSections()

    fun isListNarrowed() = parts.lists.librarySearch.isNotEmpty() || parts.lists.libraryFilter.isActive

    /** Whether edited attachments of the open library can be uploaded: My Library, uploading on. */
    fun canUploadAttachments() = canEditItems() && parts.preferences.isAttachmentUploadingEnabled()

    override fun showEditedItem(item: Item) {
        libraryListViewModel.onItemChanged(item)
        showEditedItems()
    }

    override fun showEditedItems(collectionsChanged: Boolean) {
        // only a list that can depend on tags is redrawn; a large one is slow to redraw
        if (collectionsChanged || parts.lists.libraryFilter.tags.isNotEmpty() ||
            parts.lists.librarySearch.isNotEmpty()
        ) redisplayItems()
    }

    /** The items selected in the list, in the order chosen. */
    fun selectedKeys() = libraryListViewModel.getSelection().value!!.keys()

    /** Puts the tags [add] on the items [keys] and takes [remove] off them. */
    fun editTags(keys: List<String>, add: List<String>, remove: List<String>) = parts.edits.editTags(keys, add, remove)

    /** The open collection's key and name, or null if the list isn't a collection. */
    fun currentCollection(): Pair<String, String>? {
        if (!library.isLoaded()) return null
        val key = navigator.currentCollection()
        return library.collection(key)?.let { key to it.name }
    }

    /** The open library's collections, parents before children, with their depth. */
    fun collectionsForPicker(): List<Pair<Collection, Int>> = CollectionTree(library.collections).flattened()

    /** Puts the items [keys] in the collections [add] and takes them out of [remove] (collection keys). */
    fun editCollections(keys: List<String>, add: List<String>, remove: List<String>) =
        parts.edits.editCollections(keys, add, remove, library.collections.associate { it.key to it.name })

    /** The collections the (top-level) items among [keys] are in, each with how many, and how many there are. */
    fun loadCollectionsOf(keys: List<String>, onResult: (topLevel: Int, counts: Map<String, Int>) -> Unit) =
        parts.edits.collectionsOf(keys, onResult)

    /** The tags on the items [keys], each with how many of them carry it. */
    fun loadTagsOf(keys: List<String>, onResult: (List<Pair<String, Int>>) -> Unit) =
        parts.edits.tagsOf(keys, onResult)

    /** Back to the list from the item screen. */
    fun closeItem() {
        selectedItem = null
        itemOpen.value = false
    }

    override fun refreshItemView() {
        // not closed and opened again: that blinked and lost the dialog's scroll
        selectedItem?.let { libraryListViewModel.onItemChanged(it) }
    }

    fun openMyPublications() {
        if (!library.isLoaded()) {
            Log.e("zotero", "tried to change collection before fully loaded!")
            return
        }
        title.value = "My Publications"
        navigator.setCollection("zooforzotero_my_publications")
        showList(LibraryPlace.MyPublications)
        refreshSidebar()
    }

    fun openTrash() {
        if (!library.isLoaded()) {
            Log.e("zotero", "tried to change collection before fully loaded!")
            return
        }
        title.value = "Trash"
        navigator.setCollection("zooforzotero_Trash")
        showList(LibraryPlace.Trash)
        refreshSidebar()
    }

    /**
     * Builds the list for [place] off the main thread and shows it with its subtitle. A
     * list asked for meanwhile replaces this one (see LibraryLists.listItems).
     */
    private fun showList(place: LibraryPlace) {
        parts.lists.listItems(place) { pages ->
            // bulk actions on trashed items aren't offered
            libraryListViewModel.selectable = place != LibraryPlace.Trash
            libraryListViewModel.setItems(pages)
            showFilterSummary()
        }
    }

    fun uploadAttachment(item: Item) {
        parts.attachments.uploadAttachment(item)
    }

    /** Back: the previous place in the library. False at the first place: Back is Android's then. */
    fun backButtonPressed(): Boolean {
        if (!loadPriorState()) return false
        refreshSidebar()
        return true
    }

    override fun setCollection(collectionKey: String) {
        /*SetCollection is the method used to display items on the listView. It
        * has to get the data, then sort it, then provide it to the view.*/
        if (!library.isLoaded()) {
            Log.e("zotero", "tried to change collection before fully loaded!")
            return
        }
        Log.d("zotero", "Got request to change collection to ${collectionKey}")
        subcollectionItemsShown = parts.preferences.showSubcollectionItems()
        navigator.setCollection(collectionKey)
        if (collectionKey == "zooforzotero_Trash") {
            openTrash()
            return
        }
        if (collectionKey == "zooforzotero_my_publications") {
            openMyPublications()
            return
        }
        val place = if (collectionKey == "all" && !navigator.isUsingGroup()) {
            title.value = "My Library"
            LibraryPlace.Library
        } else if (collectionKey == "unfiled_items") {
            title.value = "Unfiled Items"
            LibraryPlace.Unfiled
        } else if (collectionKey == "group_all" && navigator.isUsingGroup()) {
            title.value = navigator.currentGroup()?.name ?: "ERROR"
            LibraryPlace.Library
        } else {
            // a collection, in My Library or the open group;
            // subcollections are reached through the sidebar's tree, not as rows here
            title.value = library.collection(collectionKey)?.name ?: "Unknown Collection"
            LibraryPlace.Collection(collectionKey)
        }
        showList(place)
        refreshSidebar()
    }

    override fun receiveCollections(collections: List<Collection>) {
        refreshSidebar()
    }

    override fun createErrorAlert(
        title: String,
        message: String,
        onClick: () -> Unit
    ) {
        commands.send { it.createErrorAlert(title, message, onClick) }
    }

    override fun notify(message: String, action: NoticeAction?) {
        commands.send { it.notify(message, action) }
    }

    override fun report(message: String) {
        commands.send { it.report(message) }
    }

    // stores the current item being viewed by the user. (useful for refreshing the view)
    var selectedItem: Item? = null

    private val parts by lazy { LibraryComponents(this, context) { selectedItem } }
    private val library get() = parts.library
    private val navigator get() = library.navigator

    private var started = false

    /**
     * Takes over a newly created activity, given its [list] and [loading] ViewModels: the
     * first one starts loading the library; a recreated one (rotation) is drawn from what
     * is already loaded, so the library, the open group and Back all survive.
     */
    fun attach(list: LibraryListViewModel, loading: LibraryLoadingScreenViewModel) {
        // the activity's own ViewModels: the same instances across a rotation
        libraryListViewModel = list
        libraryLoadingViewModel = loading

        if (!started) {
            started = true
            start()
        } else if (library.isLoaded()) {
            // the list, title, sidebar and edit count are LiveData the activity observes;
            // only the badges' snapshot is refreshed (files may have changed meanwhile)
            parts.deviceState.refresh()
        } else {
            showScreen(AvailableScreens.LIBRARY_LOADING_SCREEN)
        }
    }

    private fun start() {
        checkCredentials()
        checkAttachmentStorageAccess()
        groupLibrariesShown = parts.preferences.isGroupLibrarySyncEnabled()
        title.value = "Loading"
        showScreen(AvailableScreens.LIBRARY_LOADING_SCREEN)
        libraryLoadingViewModel.setLoadingMessage("Loading your library")

        Log.d(
            "zotero",
            "On Launch have parts.sync.shouldIUpdateLibrary()=${parts.sync.shouldIUpdateLibrary()}"
        )
        if (parts.sync.isFirstSync()) {
            Log.d("zotero", "First sync - loading library from scratch")
            parts.groups.loadGroups()
            // the empty list at once, filling as the items arrive; progress and details
            // in the toolbar ("Syncing n/m"): a first sync of a large library takes minutes
            parts.sync.loadLibraryLocally {
                this.requestLibraryRefresh()
            }
        } else if (parts.sync.shouldIUpdateLibrary()) {
            Log.d("zotero", "Updating library")
            parts.groups.loadGroups()
            parts.sync.loadLibraryLocally {
                this.requestLibraryRefresh()
            }
        } else {
            Log.d("zotero", "Loading library locally")
            parts.groups.loadGroups()
            parts.sync.loadLibraryLocally()
        }

        // observed for this ViewModel's lifetime, not the activity's: re-observing in a
        // recreated activity would replay the last click (and reopen an attachment)
        observe(libraryListViewModel.getOnItemClicked()) { item ->
            this.selectItem(item, longPress = false)
        }
        observe(libraryListViewModel.getOnAttachmentClicked()) {
            this.openAttachment(it)
        }
        observe(libraryListViewModel.getOnLibraryRefreshRequested()) {
            this.requestLibraryRefresh()
        }
        followDownloads()
        // the empty list's button: clears whatever it named, search and filter alike
        observe(libraryListViewModel.getOnClearFilterRequested()) { clearSearchAndFilter() }
        // a reader's annotation edits: the edit count and the PDF's icon
        observe(AnnotationStore.changes) { if (library.isLoaded()) parts.deviceState.refresh() }
    }

    private val observers = mutableListOf<() -> Unit>()

    private fun <T> observe(data: LiveData<T>, onChange: (T) -> Unit) {
        val observer = Observer<T> { onChange(it) }
        data.observeForever(observer)
        observers.add { data.removeObserver(observer) }
    }

    /** The activity is finishing for good. */
    override fun onCleared() {
        observers.forEach { it() }
        observers.clear()
    }

    override fun startActivity(intent: Intent, onNoApp: () -> Unit) {
        commands.send {
            try {
                it.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                Log.d("zotero", "no app for $intent")
                onNoApp()
            }
        }
    }

    fun describeAttachment(attachment: Item, onState: (AttachmentLocalState) -> Unit) {
        parts.attachments.describeAttachment(attachment, onState)
    }

    fun syncAttachment(attachment: Item) {
        parts.attachments.syncAttachment(attachment)
    }

    fun uploadChanges(attachment: Item) {
        parts.attachments.uploadChanges(attachment)
    }

    fun downloadAttachmentOnly(attachment: Item) {
        parts.attachments.downloadAttachmentOnly(attachment)
    }

    fun deleteLocalAttachment(attachment: Item) {
        parts.attachments.deleteLocalAttachment(attachment)
    }

    fun keptCopies(attachment: Item, onResult: (List<java.io.File>) -> Unit) =
        parts.attachments.keptCopies(attachment, onResult)

    fun openKeptCopy(attachment: Item, file: java.io.File) = parts.attachments.openKeptCopy(attachment, file)

    fun shareKeptCopy(attachment: Item, file: java.io.File) = parts.attachments.shareKeptCopy(attachment, file)

    fun deleteKeptCopy(file: java.io.File) = parts.attachments.deleteKeptCopy(file)

    /**
     * Without a stored login the library can't sync: says so and closes the screen
     * (LibraryActivity sends the user to sign in when it can see that first).
     */
    private fun checkCredentials() {
        val auth = AuthenticationStorageImpl(context)
        if (!auth.hasCredentials()) {
            createErrorAlert(
                "Sign in again",
                "The stored Zotero login is no longer valid."
            ) { finishLibrary() }
            auth.destroyCredentials()
            library.db.clearItemsVersion()
        }
    }

    fun checkAttachmentStorageAccess() {
        try {
            if (parts.attachmentStorageManager.testStorage() == false) {
                throw Exception()
            }
        } catch (e: Exception) {
            Log.e("zotero", "error testing storage. ${e}")
            createErrorAlert(
                "Can't use the attachment folder",
                "The app can't access the folder set in Settings → Attachment folder, so " +
                        "it's back to the default. Choose the folder again in Settings.",
                {})
            parts.preferences.useExternalCache()
        }
    }

    /** Switches the list and the sidebar to My Library, at its top. */
    private fun openMyLibrary() {
        if (library.state.isUsingGroup()) {
            library.usePersonalLibrary()
            navigator.openLibrary(null)
            receiveCollections(library.collections)
        } else {
            navigator.openLibrary(null)
        }
        redisplayItems()
    }

    /**
     * Applies Settings → Group libraries at once. On: the groups are listed. Off: they
     * go from the sidebar, an open group closes (back to My Library) and Back forgets
     * places in groups. Groups only sync when opened, so nothing else depends on it.
     */
    private fun setGroupLibrariesEnabled(enabled: Boolean) {
        if (enabled) {
            parts.groups.loadGroups()
            return
        }
        parts.groups.clear()
        parts.sync.forgetOpeningGroup()
        if (navigator.leaveGroups()) {
            library.usePersonalLibrary()
            receiveCollections(library.collections)
            redisplayItems()
        }
        showGroups()
    }

    /**
     * Goes back to the previous place in the library; false (and nothing done) at the first.
     * There, Back leaves the app as in any other ("Press Back again to exit" was here: Android
     * keeps the screen as it was, so a Back too many costs nothing).
     */
    private fun loadPriorState(): Boolean {
        val states = navigator.states
        // the first state is a junk state, so the first place is at 2
        if (states.size <= 2) return false
        val oldState = states.peek()
        states.pop()
        val state = library.state
        if (oldState.currentGroup.id != state.currentGroup.id) {
            // back into another library; its database was loaded when we were there
            if (state.isUsingGroup()) {
                library.useGroup(state.currentGroup.id)
            } else {
                library.usePersonalLibrary()
            }
            receiveCollections(library.collections)
            redisplayItems()
        } else if (oldState.currentCollection != state.currentCollection) {
            redisplayItems()
        } else {
            Log.e("zotero", "error unable to determine state differences!!")
        }
        return true
    }
}
