package com.mickstarify.zooforzotero.LibraryActivity

import android.content.Context
import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.SyncSetup.domain.AuthenticationStorageImpl
import com.mickstarify.zooforzotero.ZoteroAPI.AttachmentUploader
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationStore
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentStorageManager
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ZoteroDatabase
import com.mickstarify.zooforzotero.ZoteroStorage.EditedAttachments
import com.mickstarify.zooforzotero.ZoteroStorage.ItemEdits.ItemEditStore
import com.mickstarify.zooforzotero.di.SingletonComponentsEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The parts behind the library screen, made once and wired together: the open library,
 * its lists, sync, attachments, item edits, device state and groups. Each reports to the
 * screen through [ui]. Made by the screen's logic, which outlives activities.
 *
 * @param selectedItem the item open in the item view, if any
 */
class LibraryComponents(
    private val ui: LibraryUi,
    private val context: Context,
    private val selectedItem: () -> Item?,
) {
    private val hilt = EntryPointAccessors.fromApplication(
        context.applicationContext, SingletonComponentsEntryPoint::class.java
    )
    val zoteroDatabase: ZoteroDatabase = hilt.getZoteroDatabase()
    val attachmentStorageManager: AttachmentStorageManager = hilt.getAttachmentStorageManager()
    val preferences: PreferenceManager = hilt.getPreferences()

    // Built on first use, or in the background once the library is open (LibrarySync.openLibrary):
    // OkHttp, Retrofit and Gson take a while to load, and a start without a sync needs none
    // of them before the list is up.
    private val zoteroAPI: ZoteroAPI by lazy {
        val auth = AuthenticationStorageImpl(context)
        ZoteroAPI(auth.getUserKey(), auth.getUserID(), auth.getUsername(), attachmentStorageManager, preferences)
    }

    val library = OpenLibrary(context)

    // Where syncs, uploads and library opening run, on the main thread. Not the screen
    // logic's viewModelScope: a sync or an upload carried on after the screen was left for
    // good (Back), as their Rx chains did, and still does; an item download cut off by the
    // process dying resumes at the next start.
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val groups by lazy { LibraryGroups(ui, { zoteroAPI }, zoteroDatabase, preferences) }

    val lists: LibraryLists by lazy {
        LibraryLists(ui, library, zoteroDatabase, preferences) { deviceState.current }
    }

    private val itemEdits by lazy { ItemEditStore(zoteroDatabase) }

    private val annotations by lazy { AnnotationStore(zoteroDatabase) }

    private val editedAttachments by lazy {
        EditedAttachments(zoteroDatabase, attachmentStorageManager) { library.db.groupID }
    }

    private val uploader by lazy {
        AttachmentUploader({ zoteroAPI }, attachmentStorageManager, preferences, editedAttachments) { library.db }
    }

    val attachments: LibraryAttachments by lazy {
        LibraryAttachments(
            context, ui, library, { zoteroAPI }, attachmentStorageManager, preferences,
            editedAttachments, uploader, zoteroDatabase,
            onDevice = { deviceState.current.onDevice },
            onFilesChanged = { deviceState.refresh() },
            scope = syncScope,
        )
    }

    val edits: LibraryItemEdits by lazy {
        LibraryItemEdits(
            ui, library, { zoteroAPI }, zoteroDatabase, itemEdits, annotations,
            invalidateList = { lists.invalidate() },
            refreshPendingEdits = { deviceState.refresh(it) },
            selectedItem = selectedItem,
            syncItems = { sync.syncItems() },
        )
    }

    val sync: LibrarySync by lazy {
        LibrarySync(
            ui, library, { zoteroAPI }, zoteroDatabase, preferences, itemEdits, editedAttachments,
            lists, attachments, edits,
            refreshPendingEdits = { deviceState.refresh() },
            hasPendingEdits = { deviceState.current.let { it.edited.isNotEmpty() || it.itemEdits.isNotEmpty() || it.annotationEdits > 0 } },
            scope = syncScope,
        )
    }

    val deviceState: LibraryDeviceState by lazy {
        LibraryDeviceState(
            ui, library, editedAttachments, { attachments.findEditedAttachments() }, itemEdits, annotations, zoteroDatabase,
            filterNeedsDeviceState = { lists.libraryFilter.needsDeviceState },
        )
    }
}
