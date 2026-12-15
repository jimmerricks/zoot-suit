package com.mickstarify.zooforzotero.LibraryActivity

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.text.format.Formatter
import android.util.Log
import android.view.GestureDetector
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.google.android.material.snackbar.Snackbar
import com.mickstarify.zooforzotero.SyncSetup.domain.AuthenticationStorageImpl
import com.mickstarify.zooforzotero.SyncSetup.SyncSetupActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar

import androidx.core.content.getSystemService
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mickstarify.zooforzotero.LibraryActivity.Fragments.LibraryListFragment
import com.mickstarify.zooforzotero.LibraryActivity.Fragments.LibraryLoadingScreen
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemCitation
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemFragment
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemSection
import com.mickstarify.zooforzotero.LibraryActivity.Notes.EditNoteDialog
import com.mickstarify.zooforzotero.LibraryActivity.Notes.NoteInteractionListener
import com.mickstarify.zooforzotero.LibraryActivity.Notes.NoteView
import com.mickstarify.zooforzotero.LibraryActivity.Notes.onEditNoteChangeListener
import com.mickstarify.zooforzotero.LibraryActivity.Notes.editNoteAsText
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.AttachmentStates
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryListViewModel
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryLoadingScreenViewModel
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.common.BusyDialog
import com.mickstarify.zooforzotero.common.ConfirmDialog
import com.mickstarify.zooforzotero.common.DialogText
import com.mickstarify.zooforzotero.SettingsActivity
import com.mickstarify.zooforzotero.ZoteroAPI.Model.Note
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentLocalState
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentCounts
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentKind
import dagger.hilt.android.AndroidEntryPoint

private const val TAG = "LibraryActivity"

@AndroidEntryPoint
class LibraryActivity : AppCompatActivity(),
    SidebarAdapter.Listener,
    ItemFragment.Host,
    NoteInteractionListener, // a note's dialog (NoteView)
    LibraryScreen {

    private lateinit var viewModel: LibraryViewModel


    private lateinit var libraryListViewModel: LibraryListViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        // white status bar icons: the toolbar colour shows through the status bar
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))

        super.onCreate(savedInstanceState)

        // Without a stored login the library can't be built (its API client needs
        // the API key). MainActivity checks this, but the activity is also reachable
        // from recents or its exported filter intent after the login was removed.
        if (!AuthenticationStorageImpl(this).hasCredentials()) {
            startActivity(Intent(this, SyncSetupActivity::class.java))
            finish()
            return
        }

        setContentView(R.layout.activity_library)

        // Back closes the sidebar, else leaves the item screen, else ends the selection, else
        // steps back through the library; at its first place, Android's Back. A callback rather than onBackPressed(): with targetSdk 36,
        // Android 16 no longer calls onBackPressed() and Back would just close the app.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val drawer = findViewById<DrawerLayout>(R.id.drawerlayout_library)
                if (drawer.isDrawerOpen(GravityCompat.START)) {
                    drawer.closeDrawer(GravityCompat.START)
                } else if (itemShown) {
                    viewModel.closeItem()
                } else if (libraryListViewModel.isSelecting()) {
                    libraryListViewModel.changeSelection { end() }
                } else if (!viewModel.backButtonPressed()) {
                    // at the library's first place: Android's Back (leaves, keeping the screen)
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })

        setupToolbar()

        libraryListViewModel = ViewModelProvider(this).get(LibraryListViewModel::class.java)

        this.setupActionbar()

        initUI()
        viewModel = ViewModelProvider(this).get(LibraryViewModel::class.java)
        viewModel.commands.attach(this, this)
        viewModel.attach(
            libraryListViewModel,
            ViewModelProvider(this).get(LibraryLoadingScreenViewModel::class.java)
        )

        // LibraryViewModel's state outlives this activity; a recreated one just renders it
        viewModel.title.observe(this) { showTitle() }
        viewModel.subtitle.observe(this) { showTitle() }
        libraryListViewModel.getSelection().observe(this) { showSelectionMode(it.active, it.isEmpty()) }
        viewModel.sidebar.observe(this) { showSidebar(it) }
        viewModel.pendingEdits.observe(this) { syncButton.showPendingEdits(it) }
        viewModel.syncStatus.observe(this) {
            syncButton.showSyncStatus(it)
            // the long one: the rest are mostly over before their notification would show
            if (it?.running == true && it.firstSync) askForNotifications()
        }
        viewModel.downloadProgress.observe(this) {
            syncButton.showDownloads(it)
            if (it != null) askForNotifications()
        }
        libraryListViewModel.getItems().observe(this) { pages ->
            val none = pages.size == 0 && !viewModel.isListNarrowed()
            // set with the place, before its list arrives
            val canSelect = pages.size > 0 && libraryListViewModel.selectable
            val narrowedNow = viewModel.isListNarrowed()
            if (none != nothingToNarrow || canSelect != listSelectable || narrowedNow != narrowed) {
                nothingToNarrow = none
                listSelectable = canSelect
                narrowed = narrowedNow
                invalidateOptionsMenu()
            }
        }
        // the loading screen until the library is open; a recreated activity gets its
        // fragment back from the FragmentManager, then the observer finds it in place
        if (viewModel.screen.value == null) showScreen(AvailableScreens.LIBRARY_LOADING_SCREEN)
        viewModel.screen.observe(this) { showScreen(it!!) }
        viewModel.itemOpen.observe(this) { showItem(it) }
    }

    // the item screen is open over the list (showItem)
    private var itemShown = false

    /**
     * Opens the item screen over the list, or closes it: the list stays where it was,
     * hidden under it, so Back returns to the same place, search and filter. The toolbar
     * becomes the item's: its citation ("Chun & Son, 2025") for a title, Up in the drawer button's place (the drawer
     * locked shut) and the item's edits for a menu. A recreated activity finds the screen
     * in place (the FragmentManager kept it); one restored after Android ended the app has
     * no item to show, and closes it. It opens and closes as an attachment does in the
     * reader: with Android's own activity animations (activityAnimations), so the item
     * screen moves like a screen of its own on each version.
     */
    private fun showItem(open: Boolean) {
        val fragments = supportFragmentManager
        val shown = fragments.findFragmentById(R.id.item_container)
        val list = fragments.findFragmentById(R.id.nav_host_fragment_container)
        if (open && shown == null) {
            fragments.beginTransaction()
                .setCustomAnimations(activityAnimations[0], activityAnimations[1])
                .add(R.id.item_container, ItemFragment(), ITEM_SCREEN)
                .apply { if (list != null) hide(list) }
                .commitNow()
        } else if (!open && (shown != null || list?.isHidden == true)) {
            fragments.beginTransaction()
                .setCustomAnimations(activityAnimations[2], activityAnimations[3])
                .apply { if (shown != null) remove(shown) }
                .apply { if (list != null) show(list) }
                .commitNow()
        }
        if (open == itemShown) return
        itemShown = open
        showHomeButton()
        showTitle()
        invalidateOptionsMenu()
    }

    /**
     * The platform's activity open (enter, exit) and close (enter, exit) animations, the
     * ones another screen of the app, the reader say, opens and closes with. Read from
     * Android's default activity animation style: a fragment transition's own defaults
     * (TRANSIT_FRAGMENT_OPEN) are AndroidX's scale and fade on every version.
     */
    private val activityAnimations: IntArray by lazy {
        val attrs = intArrayOf(
            android.R.attr.activityOpenEnterAnimation, android.R.attr.activityOpenExitAnimation,
            android.R.attr.activityCloseEnterAnimation, android.R.attr.activityCloseExitAnimation,
        )
        val values = obtainStyledAttributes(android.R.style.Animation_Activity, attrs)
        try {
            IntArray(attrs.size) { values.getResourceId(it, 0) }
        } finally {
            values.recycle()
        }
    }

    /**
     * The toolbar's start button and the drawer: Up on the item screen, ✕ while selecting,
     * else the drawer's button. The drawer opens only with its button.
     */
    private fun showHomeButton() {
        val drawer = findViewById<DrawerLayout>(R.id.drawerlayout_library)
        drawer.setDrawerLockMode(
            if (itemShown || selecting) DrawerLayout.LOCK_MODE_LOCKED_CLOSED else DrawerLayout.LOCK_MODE_UNLOCKED
        )
        mDrawerToggle.isDrawerIndicatorEnabled = !itemShown && !selecting
        when {
            // null: the theme's arrow, which names itself "Navigate up"
            itemShown -> mDrawerToggle.setHomeAsUpIndicator(null)
            selecting -> {
                mDrawerToggle.setHomeAsUpIndicator(R.drawable.baseline_close_24)
                // the drawer's button names itself again when it comes back
                supportActionBar?.setHomeActionContentDescription(R.string.end_selection)
            }
        }
    }

    // the place on screen holds nothing and no search or filter narrows it (an empty trash,
    // say): search, filter and sort have nothing to work on, so they're hidden
    private var nothingToNarrow = false

    // the list on screen has items and isn't the trash: Select items is offered
    private var listSelectable = false

    // a search or filter is set: a tap on the title can clear them (titleTapClears)
    private var narrowed = false

    private var selecting = false
    // selecting with nothing chosen: the bulk actions are hidden
    private var selectedNone = true

    /**
     * The toolbar in selection mode: the count chosen for a title, ✕ to end it in place of
     * the drawer's button, Select all and Invert as buttons, and the bulk actions in the menu. The drawer is locked shut, so
     * the list (and the selection) stay where they are.
     */
    private fun showSelectionMode(on: Boolean, none: Boolean) {
        if (none != selectedNone) {
            selectedNone = none
            if (on == selecting) invalidateOptionsMenu()
        }
        if (on != selecting) {
            selecting = on
            showHomeButton()
            invalidateOptionsMenu()
        }
        showTitle()
    }

    private fun showTitle() {
        val actionBar = supportActionBar ?: return
        val item = libraryListViewModel.getOnItemClicked().value
        if (itemShown && item != null) {
            actionBar.title = ItemCitation.of(item)
            actionBar.subtitle = null
        } else if (selecting) {
            val count = libraryListViewModel.getSelection().value!!.size
            actionBar.title = resources.getQuantityString(R.plurals.selected_items, count, count)
            actionBar.subtitle = null
        } else {
            actionBar.title = viewModel.title.value
            actionBar.subtitle = viewModel.subtitle.value
        }
    }

    private fun libraryLoadingScreenShown() {
        mDrawerToggle.isDrawerIndicatorEnabled = !selecting && !itemShown
        supportActionBar?.setDisplayHomeAsUpEnabled(false)
    }

    private fun libraryListScreenShown() {
        mDrawerToggle.isDrawerIndicatorEnabled = !selecting && !itemShown
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    private val sidebarAdapter = SidebarAdapter(this)
    private lateinit var sidebar: RecyclerView

    private fun initUI() {
        setupActionbar()
        sidebar = findViewById(R.id.sidebar)
        sidebar.layoutManager = LinearLayoutManager(this)
        sidebar.adapter = sidebarAdapter
        // A closed drawer is still laid out, rows and all, in the first frame, which then
        // waits for them. The rows are made once the main thread is idle after it, or when
        // the drawer starts to open, whichever comes first.
        sidebar.visibility = View.GONE
        val showSidebarRows = { sidebar.visibility = View.VISIBLE }
        Looper.myQueue().addIdleHandler { showSidebarRows(); false }
        findViewById<DrawerLayout>(R.id.drawerlayout_library).addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerStateChanged(newState: Int) {
                if (newState != DrawerLayout.STATE_IDLE) showSidebarRows()
            }
        })
        findViewById<View>(R.id.sidebar_settings).setOnClickListener {
            findViewById<DrawerLayout>(R.id.drawerlayout_library).closeDrawer(GravityCompat.START)
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        val statusBarStrip = findViewById<View>(R.id.sidebar_status_bar)
        val footer = findViewById<View>(R.id.sidebar_footer)
        val padding = sidebar.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.sidebar_container)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            statusBarStrip.layoutParams.height = bars.top
            statusBarStrip.requestLayout()
            // the footer, last, keeps clear of the navigation bar
            sidebar.updatePadding(top = bars.top + padding)
            footer.updatePadding(bottom = bars.bottom + padding)
            insets
        }
    }

    /**
     * Shows [screen], the list or the loading screen, as the only fragment in the
     * container, without a back stack: Back is ours (handleOnBackPressed). Replacing the
     * loading screen fades, as the navigation graph's action did.
     */
    private fun showScreen(screen: AvailableScreens) {
        val fragments = supportFragmentManager
        val current = fragments.findFragmentById(R.id.nav_host_fragment_container)
        if (current?.tag != screen.name) {
            val fragment = when (screen) {
                AvailableScreens.LIBRARY_LOADING_SCREEN -> LibraryLoadingScreen()
                AvailableScreens.LIBRARY_LISTVIEW_SCREEN -> LibraryListFragment()
            }
            fragments.beginTransaction()
                .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
                .replace(R.id.nav_host_fragment_container, fragment, screen.name)
                .commitNow()
        }
        when (screen) {
            AvailableScreens.LIBRARY_LOADING_SCREEN -> libraryLoadingScreenShown()
            AvailableScreens.LIBRARY_LISTVIEW_SCREEN -> libraryListScreenShown()
        }
        invalidateOptionsMenu()
    }

    private var sidebarSelection: String? = null

    /**
     * Redraws the sidebar; see [SidebarRows]. When the selection moved (Back, a search
     * result), scrolls the new one into view; expanding or collapsing doesn't scroll.
     */
    fun showSidebar(rows: List<SidebarRow>) {
        val selected = rows.indexOfFirst { it.isCurrent }
        val selection = rows.getOrNull(selected)?.id
        val moved = selection != sidebarSelection
        sidebarSelection = selection
        sidebarAdapter.submitList(rows) {
            if (!moved || selected < 0) return@submitList
            (sidebar.layoutManager as LinearLayoutManager).let {
                if (selected < it.findFirstCompletelyVisibleItemPosition() ||
                    selected > it.findLastCompletelyVisibleItemPosition()
                ) {
                    it.scrollToPosition(selected)
                }
            }
        }
    }

    private fun closeSidebar() {
        findViewById<DrawerLayout>(R.id.drawerlayout_library).closeDrawer(GravityCompat.START)
    }

    override fun onLibrarySelected(groupId: Int) {
        closeSidebar()
        viewModel.openLibrary(groupId)
    }

    override fun onGroupsToggled() {
        viewModel.toggleSidebarGroups()
    }

    override fun onCollectionSelected(key: String) {
        closeSidebar()
        viewModel.setCollection(key)
    }

    override fun onCollectionToggled(key: String) {
        viewModel.toggleSidebarCollection(key)
    }

    override fun onViewSelected(view: SidebarView) {
        closeSidebar()
        when (view) {
            SidebarView.UNFILED -> viewModel.setCollection(view.collectionId)
            SidebarView.MY_PUBLICATIONS -> viewModel.openMyPublications()
            SidebarView.TRASH -> viewModel.openTrash()
        }
    }

    fun showFilterMenu() {
        LibrarySortDialog(this, viewModel.currentLibraryId()) { viewModel.redisplayItems() }.show()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (mDrawerToggle.onOptionsItemSelected(item)) {
            return true
        }

        when (item.itemId) {
            R.id.item_attachments -> openItemKeys()?.let { showManageAttachments(it, DialogText.Scope.OPEN_ITEM) }
            R.id.item_tags -> openItemKeys()?.let { showTagEditor(it, DialogText.Scope.OPEN_ITEM) }
            R.id.item_collections -> openItemKeys()?.let { showCollectionEditor(it, DialogText.Scope.OPEN_ITEM) }
            R.id.item_add_note -> viewModel.selectedItem?.let { showAddNote(it) }
            R.id.selection_tags -> showTagEditor(viewModel.selectedKeys(), DialogText.Scope.SELECTED)
            R.id.selection_collections -> showCollectionEditor(viewModel.selectedKeys(), DialogText.Scope.SELECTED)
            R.id.selection_attachments -> showManageAttachments(viewModel.selectedKeys(), DialogText.Scope.SELECTED)
            R.id.manage_attachments -> showManageAttachments(viewModel.listedKeys(), DialogText.Scope.LISTED)
            R.id.select_all -> libraryListViewModel.changeSelection { selectAll(it) }
            R.id.invert_selection -> libraryListViewModel.changeSelection { invert(it) }
            R.id.end_selection -> afterMenuCloses { libraryListViewModel.changeSelection { end() } }
            R.id.start_selection -> afterMenuCloses { libraryListViewModel.startSelecting() }

            R.id.filter_menu -> {
                showFilterMenu()
            }

            R.id.search -> {
                viewModel.warmSearchIndex()
                LibrarySearchDialog(this, viewModel.currentSearch()) { viewModel.search(it) }.show()
            }

            R.id.library_filter -> {
                viewModel.loadTags { tags ->
                    if (isFinishing || isDestroyed) return@loadTags
                    LibraryFilterDialog(this, viewModel.getLibraryFilter(), tags, viewModel.currentTagColors()) {
                        viewModel.setLibraryFilter(it)
                    }.show()
                }
            }

            android.R.id.home -> {
                // Up on the item screen, ✕ while selecting: Back does either
                onBackPressedDispatcher.onBackPressed()
            }

        }
        return super.onOptionsItemSelected(item)
    }

    /**
     * Runs [action] once the menu it was chosen from has faded. Selection mode swaps the
     * whole menu: swapped at once, the closing menu showed the other mode's items.
     */
    private fun afterMenuCloses(action: () -> Unit) {
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        toolbar.dismissPopupMenus()
        toolbar.postDelayed(action, resources.getInteger(android.R.integer.config_shortAnimTime).toLong())
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* shown or not, they run */ }

    /**
     * Downloads, a sync and uploads run under a notification (DownloadNotification,
     * SyncNotification); from Android 13 the app must ask to show it. Asked once, the first
     * time downloads start, a first sync runs or files upload: a refusal stands (it can be
     * changed in Android's settings) and the work runs all the same, unseen.
     */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
        if (prefs.getBoolean(ASKED_NOTIFICATIONS, false)) return
        prefs.edit().putBoolean(ASKED_NOTIFICATIONS, true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** The toolbar's sync button and its dialog (SyncButton). */
    private val syncButton by lazy { SyncButton(this, viewModel) }

    /** The list is pulled [fraction] of the way to a sync (PullToSyncLayout). */
    fun showPull(fraction: Float) = syncButton.showPull(fraction)

    /** The pull ended (after the sync it asked for, if any, has started). */
    fun endPull() = syncButton.endPull()

    private var manageAttachmentsDialog: ManageAttachmentsDialog? = null

    /** The open item's key, for the edit dialogs; null if the screen has closed meanwhile. */
    private fun openItemKeys(): List<String>? = viewModel.selectedItem?.let { listOf(it.itemKey) }

    /** Asks for a note to add to [item]: added on this device at once, to Zotero with the next sync. */
    private fun showAddNote(item: Item) {
        EditNoteDialog().show(this, "", object : onEditNoteChangeListener {
            override fun onCancel() {}

            override fun onSubmit(noteText: String) {
                viewModel.addNote(item, noteText)
            }
        })
    }

    // The edit dialogs, the same for the selection, the whole list and the open item: each
    // acts on the items [keys], which [scope] names in its lead line

    /** "Manage attachments": the items' files, downloaded or removed by kind. */
    private fun showManageAttachments(keys: List<String>, scope: DialogText.Scope) =
        viewModel.countAttachments(keys) { counts ->
            if (isFinishing || isDestroyed) return@countAttachments
            manageAttachmentsDialog = ManageAttachmentsDialog(this, keys.size, scope, counts,
                onDownload = { viewModel.downloadAttachments(it) },
                onRemove = { files -> confirmRemoveFiles(files) },
            ).apply { show() }
        }

    /** "Add and remove tags"; the library's tags reach its field once read. */
    private fun showTagEditor(keys: List<String>, scope: DialogText.Scope) =
        viewModel.loadTagsOf(keys) { tags ->
            if (isFinishing || isDestroyed) return@loadTagsOf
            val libraryTags = BulkTagsDialog(this, keys.size, scope, tags, viewModel.currentTagColors()) { add, remove ->
                viewModel.editTags(keys, add, remove)
            }.show()
            viewModel.loadTags { all -> libraryTags(all.map { it.first }) }
        }

    /** "Change collections", for the top-level items among [keys]. */
    private fun showCollectionEditor(keys: List<String>, scope: DialogText.Scope) {
        val collections = viewModel.collectionsForPicker()
        if (collections.isEmpty()) return SelectionDialogs(this).noCollections()
        viewModel.loadCollectionsOf(keys) { topLevel, counts ->
            if (isFinishing || isDestroyed) return@loadCollectionsOf
            if (topLevel == 0) {
                notify("Attachments and notes can't be in collections: they go with their parent.")
                return@loadCollectionsOf
            }
            BulkCollectionsDialog(this, topLevel, scope, collections, counts, viewModel.currentCollection()?.first) { add, remove ->
                viewModel.editCollections(keys, add, remove)
            }.show()
        }
    }

    /** Removes [files] from this device after asking, saying which have edits not uploaded. */
    private fun confirmRemoveFiles(files: List<Item>) {
        viewModel.findEditedFiles(files) { edited ->
            if (isFinishing || isDestroyed) return@findEditedFiles
            SelectionDialogs(this).confirmDelete(files, edited, viewModel.chosenAttachmentFolder()) { viewModel.deleteLocalFiles(it) }
        }
    }

    override fun onDestroy() {
        loadingHandler.removeCallbacks(showLoading)
        syncButton.dismissDialog()
        manageAttachmentsDialog?.dismiss()
        super.onDestroy()
    }

    /** Attachment keys whose file is on this device / has edits to sync, for the list's attachment icons. */
    override fun showAttachmentStates(onDevice: Set<String>, edited: Set<String>) {
        libraryListViewModel.setAttachmentStates(AttachmentStates(onDevice, edited))
    }

    /**
     * The toolbar's menu, for the whole screen (the fragments add none): nothing while the
     * library loads, the item's on the item screen, the selection's while selecting, else
     * the library's. Rebuilt (invalidateOptionsMenu) when the screen or the mode changes.
     */
    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        super.onCreateOptionsMenu(menu)
        when {
            !::viewModel.isInitialized || viewModel.screen.value != AvailableScreens.LIBRARY_LISTVIEW_SCREEN -> {}
            itemShown -> menuInflater.inflate(R.menu.item_screen, menu)
            selecting -> menuInflater.inflate(R.menu.library_selection, menu)
            else -> menuInflater.inflate(R.menu.activity_library_actionbar, menu)
        }
        return true
    }

    // what shows depends on the state now; onCreateOptionsMenu only picks the menu
    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        // the actions need something selected; choosing (select all, invert) stays
        menu.setGroupVisible(R.id.selection_edits, viewModel.canEditItems() && !selectedNone)
        menu.setGroupVisible(R.id.selection_files, !selectedNone)
        // as for a selection: edits in My Library, and none of them in the trash
        menu.setGroupVisible(R.id.item_edits, viewModel.canEditItems() && libraryListViewModel.selectable)
        menu.setGroupVisible(R.id.item_files, libraryListViewModel.selectable)
        // the sync button, at any width and always first, so it never moves; none while
        // selecting (the selection's own actions have the toolbar)
        menu.findItem(R.id.sync)?.let { syncButton.prepare(it) } ?: syncButton.detach()
        // Android caps the toolbar's buttons by its width, and the sync icon takes a place:
        // search (and filter, from 600dp wide) keep theirs beside it rather than move to the
        // menu. Narrower, filter and sort are in the menu always, so they don't move.
        menu.findItem(R.id.search)?.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        if (resources.getBoolean(R.bool.sort_filter_in_toolbar)) {
            menu.findItem(R.id.library_filter)?.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        } else {
            menu.findItem(R.id.library_filter)?.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            menu.findItem(R.id.filter_menu)?.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        }
        for (id in listOf(R.id.search, R.id.library_filter, R.id.filter_menu)) {
            menu.findItem(id)?.isVisible = !nothingToNarrow
        }
        menu.findItem(R.id.start_selection)?.isVisible = listSelectable
        // not in the trash, whose items' files aren't counted
        menu.findItem(R.id.manage_attachments)?.isVisible = listSelectable
        return super.onPrepareOptionsMenu(menu)
    }

    override fun createErrorAlert(title: String, message: String, onClick: () -> Unit) {
        if (isFinishing || isDestroyed) {
            Log.e("zotero", "cannot show \"$title\": the screen is gone")
            return
        }
        ConfirmDialog.inform(this, title, message, onClick)
    }

    lateinit var mDrawerToggle: ActionBarDrawerToggle
    private fun setupActionbar() {
        val drawer = findViewById<DrawerLayout>(R.id.drawerlayout_library)
        mDrawerToggle = ActionBarDrawerToggle(
            this,
            drawer,
            R.string.navigation_drawer_open,
            R.string.navigation_drawer_close
        )

        mDrawerToggle.isDrawerIndicatorEnabled = true
        mDrawerToggle.isDrawerSlideAnimationEnabled = true
        // the button while items are selected (showSelectionMode)
        mDrawerToggle.setHomeAsUpIndicator(R.drawable.baseline_close_24)

        drawer.addDrawerListener(mDrawerToggle)
        mDrawerToggle.syncState()

        supportActionBar?.setDisplayShowHomeEnabled(true)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.show()
    }

    override fun onPostCreate(savedInstanceState: Bundle?, persistentState: PersistableBundle?) {
        super.onPostCreate(savedInstanceState, persistentState)
        mDrawerToggle.syncState()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mDrawerToggle.syncState()
    }

    override fun showNote(note: Note) {
        val noteView = NoteView(this, note, this)
        noteView.show()
    }

    /** A note's actions, from a long press on it on the item screen. */
    override fun showNoteMenu(note: Note) {
        AlertDialog.Builder(this)
            .setTitle("Note")
            .setItems(arrayOf("View", "Edit", "Move to trash")) { _, which ->
                when (which) {
                    0 -> showNote(note)
                    1 -> editNote(note)
                    else -> trashNote(note)
                }
            }.show()
    }

    /**
     * A link attachment: asks first, as the reader does for a link in a document. The URL
     * comes from the server (in a group, from any member): a file:// link threw
     * FileUriExposedException (the app closed), and file:// or content:// would point
     * another app at this device's files, so those two aren't opened.
     */
    override fun openLink(url: String) {
        val uri = android.net.Uri.parse(url.trim()).normalizeScheme()
        if (uri.scheme == null || uri.scheme in LOCAL_SCHEMES) {
            ConfirmDialog.inform(this, "This link isn't a web address", url)
            return
        }
        ConfirmDialog.show(this, "Open this link?", url, "Open" to {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e: android.content.ActivityNotFoundException) {
                ConfirmDialog.inform(this, "No app opens this link", url)
            }
        })
    }

    // Three kinds of waiting, each its own dialog (BusyDialog), so one ending never closes another

    /** A bulk edit or a count the screen waits for ("Looking at the attachments…"). */
    private var loadingDialog: BusyDialog? = null
    private var loadingMessage = ""
    private val loadingHandler = Handler(Looper.getMainLooper())
    private val showLoading = Runnable {
        if (isFinishing || isDestroyed) return@Runnable
        (loadingDialog ?: BusyDialog(this, null).also { loadingDialog = it }).show(loadingMessage)
    }

    /**
     * Shows [message] only once the work has taken [LOADING_DELAY_MS]: most of it (a few
     * items' attachments counted, one file removed) ends sooner, and a dialog that came and
     * went in a blink said nothing and looked like a fault.
     */
    override fun showLoadingAlertDialog(message: String) {
        loadingMessage = message
        if (loadingDialog != null) return showLoading.run()
        loadingHandler.removeCallbacks(showLoading)
        loadingHandler.postDelayed(showLoading, LOADING_DELAY_MS)
    }

    override fun hideLoadingAlertDialog() {
        loadingHandler.removeCallbacks(showLoading)
        // dismissed, not hidden: a hidden dialog stays attached and showed again, stale, when
        // the screen came back from another app (the file just opened, a share)
        loadingDialog?.dismiss()
        loadingDialog = null
    }

    /** A file downloading to be opened, with Cancel. */
    private var downloadDialog: BusyDialog? = null

    override fun updateAttachmentDownloadProgress(progress: Int, total: Int) {
        val dialog = downloadDialog
            ?: BusyDialog(this, getString(R.string.downloading)) { viewModel.cancelAttachmentDownload() }
                .also { downloadDialog = it }
        // in KB; the size once the server has said it
        val size = { kb: Int -> Formatter.formatShortFileSize(this, kb * 1024L) }
        dialog.show(
            getString(R.string.downloading_to_open),
            progress.toLong(), total.toLong(),
            when {
                progress == 0 -> null
                total > 0 -> getString(R.string.progress_of, size(progress), size(total))
                else -> size(progress)
            },
        )
    }

    override fun hideAttachmentDownloadProgress() {
        downloadDialog?.dismiss() // see hideLoadingAlertDialog
        downloadDialog = null
    }

    /**
     * Edited files uploading. Not cancellable (a half-sent file is Zotero's problem), but
     * it can be hidden: the upload runs under the sync's notification (SyncNotification),
     * with the app away too. Hidden, it stays so for the rest of the upload.
     */
    private var uploadDialog: BusyDialog? = null
    private var uploadDialogHidden = false

    override fun showAttachmentUploadProgress(attachment: Item, position: Int, total: Int) {
        if (position == 1) askForNotifications()
        if (uploadDialogHidden) return
        val dialog = uploadDialog ?: BusyDialog(this, null, getString(R.string.hide)) {
            uploadDialogHidden = true
            uploadDialog = null
        }.also { uploadDialog = it }
        dialog.show(
            (if (total == 1) "Uploading" else "Uploading $position of $total") + ": " +
                    (attachment.data["filename"] ?: attachment.getTitle()),
            progressText = "It goes on if you hide this or leave the app.",
        )
    }

    override fun hideAttachmentUploadProgress() {
        uploadDialog?.dismiss()
        uploadDialog = null
        uploadDialogHidden = false
    }

    override fun confirm(title: String, message: String, action: String, onConfirm: () -> Unit) {
        if (isFinishing || isDestroyed) {
            Log.e("zotero", "cannot ask \"$title\": the screen is gone")
            return
        }
        ConfirmDialog.show(this, title, message, action to onConfirm)
    }

    override fun openAttachment(attachment: Item) {
        viewModel.openAttachment(attachment)
    }


    override fun describeAttachment(attachment: Item, onState: (AttachmentLocalState) -> Unit) {
        viewModel.describeAttachment(attachment, onState)
    }

    /**
     * Long-press menu for an attachment, from the library list's attachment icon and from the
     * item view. A plain tap opens it (fetching Zotero's latest version first).
     */
    /** The actions that apply to [item]'s file as it stands (AttachmentMenu), worked out first. */
    override fun showAttachmentMenu(attachment: Item) {
        viewModel.describeAttachment(attachment) { state ->
            viewModel.keptCopies(attachment) { kept -> showAttachmentMenu(attachment, state, kept) }
        }
    }

    private fun showAttachmentMenu(item: Item, state: AttachmentLocalState, kept: List<java.io.File>) {
        if (isFinishing || isDestroyed) return
        val actions = AttachmentMenu.actions(
            state, item.data["linkMode"],
            canUpload = viewModel.canUploadAttachments(), canCheck = viewModel.canEditItems(),
            hasKept = kept.isNotEmpty(),
        )
        try {
            AlertDialog.Builder(this)
                .setTitle(item.data["filename"] ?: item.getTitle())
                .setItems(actions.map { it.label }.toTypedArray()) { _, which ->
                    when (actions[which]) {
                        AttachmentMenu.Action.OPEN -> viewModel.openAttachment(item)
                        AttachmentMenu.Action.SYNC -> viewModel.syncAttachment(item)
                        // each checks Zotero's version first and acts on what it finds
                        AttachmentMenu.Action.DOWNLOAD, AttachmentMenu.Action.CHECK_NEWER,
                        AttachmentMenu.Action.DOWNLOAD_NEWER, AttachmentMenu.Action.DOWNLOAD_ZOTEROS ->
                            viewModel.downloadAttachmentOnly(item)
                        AttachmentMenu.Action.UPLOAD -> viewModel.uploadChanges(item)
                        AttachmentMenu.Action.DELETE -> viewModel.deleteLocalAttachment(item)
                        AttachmentMenu.Action.KEPT -> showKeptCopies(item, kept)
                    }
                }.show()
        } catch (exception: WindowManager.BadTokenException) {
            Log.e("zotero", "cannot show attachment menu")
        }
    }

    /** [item]'s kept copies (KeptCopies) to pick from; one goes straight to its actions. */
    private fun showKeptCopies(item: Item, kept: List<java.io.File>) {
        if (kept.size == 1) return showKeptCopy(item, kept[0])
        AlertDialog.Builder(this)
            .setTitle("Your kept copies")
            .setItems(kept.map { it.name }.toTypedArray()) { _, which -> showKeptCopy(item, kept[which]) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showKeptCopy(item: Item, file: java.io.File) {
        val actions = listOf("Open", "Share", "Delete")
        AlertDialog.Builder(this)
            .setTitle(file.name)
            .setItems(actions.toTypedArray()) { _, which ->
                when (which) {
                    0 -> viewModel.openKeptCopy(item, file)
                    1 -> viewModel.shareKeptCopy(item, file)
                    else -> confirm(
                        "Delete this copy?",
                        "\u201c${file.name}\u201d holds edits made on this device before Zotero's newer " +
                                "version replaced them. Deleted, they are gone.",
                        "Delete",
                    ) { viewModel.deleteKeptCopy(file) }
                }
            }.show()
    }


    /**
     * Snackbars, of two kinds. An answer to what the user just did ([notify]: Undo after a
     * trashed note, a file not found) shows at once, at the foot of the screen (the list or
     * the item screen). A [report] from work in the background (a sync's result, downloads
     * done) only shows over the screen itself: behind a dialog or menu it waits until the
     * screen has the focus again.
     * Anything that waits and has no button goes if it's no longer news by then; the
     * latest waiting message wins, unless it would push out a button. Up to four lines, as
     * some messages say what happened and why; longer when it has a button. Kept clear of
     * the screen's foot (raisedAnchor).
     */
    override fun notify(message: String, action: NoticeAction?) {
        val notice = HeldNotice(message, action, SystemClock.elapsedRealtime())
        if (hasWindowFocus()) show(notice) else hold(notice)
    }

    override fun report(message: String) {
        val notice = HeldNotice(message, null, SystemClock.elapsedRealtime())
        if (hasWindowFocus()) show(notice) else hold(notice)
    }

    private class HeldNotice(val message: String, val action: NoticeAction?, val at: Long)

    private var heldNotice: HeldNotice? = null

    private fun hold(notice: HeldNotice) {
        if (notice.action != null || heldNotice?.action == null) heldNotice = notice
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        val notice = heldNotice ?: return
        heldNotice = null
        // a button (Undo, Download again) still works later; a plain message goes stale
        if (notice.action != null || SystemClock.elapsedRealtime() - notice.at < HELD_PLAIN_MS) show(notice)
    }

    /**
     * snackbar_anchor, moved to 40dp (and the snackbar's own 8dp) above what is visible of
     * the library: its layout can reach under the navigation bar (API 24) or the keyboard.
     */
    private fun raisedAnchor(): View {
        val anchor = findViewById<View>(R.id.snackbar_anchor)
        val parent = anchor.parent as View
        val visible = Rect().also { parent.getWindowVisibleDisplayFrame(it) }
        val at = IntArray(2).also { parent.getLocationOnScreen(it) }
        val hidden = (at[1] + parent.height - visible.bottom).coerceAtLeast(0)
        val margin = hidden + (40 * resources.displayMetrics.density).toInt()
        val params = anchor.layoutParams as ViewGroup.MarginLayoutParams
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin
            anchor.layoutParams = params
        }
        return anchor
    }

    private fun show(notice: HeldNotice) {
        val duration = if (notice.action == null) Snackbar.LENGTH_LONG else ACTION_DURATION
        val bar = Snackbar.make(findViewById(R.id.nav_host_fragment_container), notice.message, duration)
        bar.anchorView = raisedAnchor()
        bar.setTextMaxLines(4)
        notice.action?.let { bar.setAction(it.label) { _ -> it.run() } }
        bar.show()
    }

    override fun onPostResume() {
        super.onPostResume()
        viewModel.onResume()
    }

    override fun trashNote(note: Note) {
        viewModel.trashNote(note)
    }

    override fun editNote(note: Note) {
        editNoteAsText(this, note) { edited -> viewModel.modifyNote(edited) }
    }

    override fun tagColors(): TagColors = viewModel.currentTagColors()

    override fun itemSections(): List<ItemSection> = viewModel.itemSections()

    override fun hasPendingEdits(item: Item): Boolean = viewModel.hasPendingEdits(item)

    // this  lets keyboard close when clicked in backgroud
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            val v = currentFocus
            if (v is EditText) {
                val outRect = Rect()
                v.getGlobalVisibleRect(outRect)
                if (!outRect.contains(event.rawX.toInt(), event.rawY.toInt())) {
                    v.clearFocus()
                    val imm = getSystemService<InputMethodManager>()?.hideSoftInputFromWindow(
                        v.windowToken,
                        0
                    )
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun setupToolbar() {
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        // on the toolbar's title (not a button): a double tap goes back to the list's top; a
        // single tap, if Settings say so, clears the search and filter (confirmed: not the
        // first tap of a double)
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!narrowed || selecting || itemShown || !viewModel.titleTapClears()) return false
                viewModel.clearSearchAndFilter()
                notify(getString(R.string.search_and_filter_cleared))
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (itemShown) {
                    (supportFragmentManager.findFragmentByTag(ITEM_SCREEN) as? ItemFragment)?.scrollToTop()
                } else {
                    (supportFragmentManager.findFragmentByTag(AvailableScreens.LIBRARY_LISTVIEW_SCREEN.name)
                            as? LibraryListFragment)?.scrollToTop()
                }
                return true
            }
        })
        toolbar.setOnTouchListener { _, event -> taps.onTouchEvent(event); false }
    }
}

// the item screen's fragment (showItem)
private const val ITEM_SCREEN = "ItemScreen"

// whether the notification permission was asked for (askForNotifications)
private const val ASKED_NOTIFICATIONS = "asked_post_notifications"

// how long work runs before its wait dialog shows (showLoadingAlertDialog)
private const val LOADING_DELAY_MS = 500L

// a message with a button stays long enough to reach for it
private const val ACTION_DURATION = 6000

// how long a message without a button may wait behind a dialog and still be shown
private const val HELD_PLAIN_MS = 10_000L

// link schemes that reach this device's files rather than a place on the web (openLink)
private val LOCAL_SCHEMES = setOf("file", "content")

enum class AvailableScreens {
    LIBRARY_LOADING_SCREEN,
    LIBRARY_LISTVIEW_SCREEN
}