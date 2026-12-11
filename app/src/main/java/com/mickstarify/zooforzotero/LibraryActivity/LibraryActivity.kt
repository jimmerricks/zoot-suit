package com.mickstarify.zooforzotero.LibraryActivity

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.os.PersistableBundle
import android.text.format.Formatter
import android.util.Log
import android.view.GestureDetector
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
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
import androidx.appcompat.widget.SearchView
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
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemAttachmentEntry
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemViewFragment
import com.mickstarify.zooforzotero.LibraryActivity.Notes.NoteView
import com.mickstarify.zooforzotero.LibraryActivity.Notes.editNoteAsText
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.AttachmentStates
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryListViewModel
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryLoadingScreenViewModel
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.common.BusyDialog
import com.mickstarify.zooforzotero.common.ConfirmDialog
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
    ItemViewFragment.OnItemFragmentInteractionListener, // and its notes' NoteInteractionListener
    ItemAttachmentEntry.OnAttachmentFragmentInteractionListener,
    LibraryScreen {

    private lateinit var viewModel: LibraryViewModel
    private var itemView: ItemViewFragment? = null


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

        // Back closes the sidebar, else the search field, else ends the selection, else the
        // search, else steps back through the library; at its first place, Android's Back. A callback rather than onBackPressed(): with targetSdk 36,
        // Android 16 no longer calls onBackPressed() and Back would just close the app.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val drawer = findViewById<DrawerLayout>(R.id.drawerlayout_library)
                if (drawer.isDrawerOpen(GravityCompat.START)) {
                    drawer.closeDrawer(GravityCompat.START)
                } else if (searchItem?.isActionViewExpanded == true) {
                    searchItem?.collapseActionView()
                } else if (libraryListViewModel.isSelecting()) {
                    libraryListViewModel.changeSelection { end() }
                } else if (viewModel.currentSearch().isNotEmpty()) {
                    // a search's results are left before the place they're in
                    viewModel.search("")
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
        viewModel.syncStatus.observe(this) { syncButton.showSyncStatus(it) }
        viewModel.downloadProgress.observe(this) {
            syncButton.showDownloads(it)
            if (it != null) askForDownloadNotifications()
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
            findViewById<DrawerLayout>(R.id.drawerlayout_library).setDrawerLockMode(
                if (on) DrawerLayout.LOCK_MODE_LOCKED_CLOSED else DrawerLayout.LOCK_MODE_UNLOCKED
            )
            mDrawerToggle.isDrawerIndicatorEnabled = !on
            // the drawer's button names itself again when it comes back
            if (on) supportActionBar?.setHomeActionContentDescription(R.string.end_selection)
            invalidateOptionsMenu()
        }
        showTitle()
    }

    private fun showTitle() {
        val actionBar = supportActionBar ?: return
        if (selecting) {
            val count = libraryListViewModel.getSelection().value!!.size
            actionBar.title = resources.getQuantityString(R.plurals.selected_items, count, count)
            actionBar.subtitle = null
        } else {
            actionBar.title = viewModel.title.value
            actionBar.subtitle = viewModel.subtitle.value
        }
    }

    private fun libraryLoadingScreenShown() {
        mDrawerToggle.isDrawerIndicatorEnabled = !selecting
        supportActionBar?.setDisplayHomeAsUpEnabled(false)
    }

    private fun libraryListScreenShown() {
        mDrawerToggle.isDrawerIndicatorEnabled = !selecting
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
            R.id.selection_tags -> viewModel.loadSelectedTags { tags ->
                if (isFinishing || isDestroyed) return@loadSelectedTags
                val count = libraryListViewModel.getSelection().value!!.size
                val libraryTags = BulkTagsDialog(this, count, tags, viewModel.currentTagColors()) { add, remove ->
                    viewModel.editSelectedTags(add, remove)
                }.show()
                viewModel.loadTags { all -> libraryTags(all.map { it.first }) }
            }
            R.id.selection_collections -> {
                val collections = viewModel.collectionsForPicker()
                if (collections.isEmpty()) {
                    SelectionDialogs(this).noCollections()
                } else viewModel.loadSelectedCollections { topLevel, counts ->
                    if (isFinishing || isDestroyed) return@loadSelectedCollections
                    if (topLevel == 0) {
                        notify("Attachments and notes can't be in collections: they go with their parent.")
                        return@loadSelectedCollections
                    }
                    BulkCollectionsDialog(this, topLevel, collections, counts, viewModel.currentCollection()?.first) { add, remove ->
                        viewModel.editSelectedCollections(add, remove)
                    }.show()
                }
            }
            R.id.selection_attachments -> viewModel.countSelectedAttachments { counts ->
                showManageAttachments(libraryListViewModel.getSelection().value!!.size, listed = false, counts)
            }
            R.id.manage_attachments -> {
                val count = viewModel.listedKeys().size
                viewModel.countListedAttachments { counts -> showManageAttachments(count, listed = true, counts) }
            }
            R.id.select_all -> libraryListViewModel.changeSelection { selectAll(it) }
            R.id.invert_selection -> libraryListViewModel.changeSelection { invert(it) }
            R.id.end_selection -> afterMenuCloses { libraryListViewModel.changeSelection { end() } }
            R.id.start_selection -> afterMenuCloses { libraryListViewModel.startSelecting() }

            R.id.filter_menu -> {
                showFilterMenu()
            }

            // R.id.search opens its field in the toolbar itself (setUpSearch)
            R.id.search_fields -> SearchFieldsDialog(this) {
                searchView()?.queryHint = searchHint()
            }.show()

            R.id.library_filter -> {
                viewModel.loadTags { tags ->
                    if (isFinishing || isDestroyed) return@loadTags
                    LibraryFilterDialog(this, viewModel.getLibraryFilter(), tags, viewModel.currentTagColors()) {
                        viewModel.setLibraryFilter(it)
                    }.show()
                }
            }

            android.R.id.home -> {
                // ✕ while selecting; Back clears the selection then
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
     * Downloads run under a notification (DownloadNotification); from Android 13 the app
     * must ask to show it. Asked the first time downloads start, once: a refusal stands
     * (it can be changed in Android's settings) and the downloads run all the same.
     */
    private fun askForDownloadNotifications() {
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

    /** "Manage attachments" for [count] items, the selection or ([listed]) the whole list. */
    private fun showManageAttachments(count: Int, listed: Boolean, counts: Map<AttachmentKind, AttachmentCounts>) {
        if (isFinishing || isDestroyed) return
        manageAttachmentsDialog = ManageAttachmentsDialog(this, count, listed, counts,
            onDownload = { viewModel.downloadAttachments(it) },
            onRemove = { files -> confirmRemoveFiles(files) },
        ).apply { show() }
    }

    /** Removes [files] from this device after asking, saying which have edits not uploaded. */
    private fun confirmRemoveFiles(files: List<Item>) {
        viewModel.findEditedFiles(files) { edited ->
            if (isFinishing || isDestroyed) return@findEditedFiles
            SelectionDialogs(this).confirmDelete(files, edited, viewModel.chosenAttachmentFolder()) { viewModel.deleteLocalFiles(it) }
        }
    }

    override fun onDestroy() {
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
     * library loads, the selection's while selecting, else the library's. Rebuilt
     * (invalidateOptionsMenu) when the screen or the mode changes.
     */
    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        super.onCreateOptionsMenu(menu)
        when {
            !::viewModel.isInitialized || viewModel.screen.value != AvailableScreens.LIBRARY_LISTVIEW_SCREEN -> {}
            selecting -> menuInflater.inflate(R.menu.library_selection, menu)
            else -> {
                menuInflater.inflate(R.menu.activity_library_actionbar, menu)
                menu.findItem(R.id.search)?.let { setUpSearch(it, menu.findItem(R.id.search_fields)) }
            }
        }
        return true
    }

    private var searchItem: MenuItem? = null

    private fun searchView() = searchItem?.actionView as? SearchView

    /** "Search title, creators, year": the field's hint, from the fields chosen (SearchFieldsDialog). */
    private fun searchHint() = getString(R.string.search_hint, SearchFieldsDialog.describe(viewModel.searchFields()))

    /**
     * The toolbar's search: Android's search field, opened by the search button, with the
     * search on now (if any) selected, to replace or change. The keyboard's search key runs it (each search scans
     * the library, so not as it's typed) and closes the field; the search then narrows
     * whatever list is shown, as the subtitle says, until Back or a search for something
     * else (Settings → Library also keeps it across collections). Back or ← while the field
     * is open closes it, the search left as it was. "Search in…" shows meanwhile.
     */
    private fun setUpSearch(item: MenuItem, fields: MenuItem?) {
        searchItem = item
        val view = item.actionView as SearchView
        view.queryHint = searchHint()
        view.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String): Boolean {
                if (query.isBlank()) return true
                viewModel.search(query.trim())
                item.collapseActionView()
                return true
            }

            override fun onQueryTextChange(newText: String) = false
        })
        item.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
            override fun onMenuItemActionExpand(item: MenuItem): Boolean {
                viewModel.warmSearchIndex()
                fields?.isVisible = true
                // after the field is laid out, or the text isn't shown; selected, so that
                // typing replaces it (a new search) and the arrows still edit it
                view.post {
                    view.setQuery(viewModel.currentSearch(), false)
                    view.findViewById<EditText>(androidx.appcompat.R.id.search_src_text)?.selectAll()
                }
                return true
            }

            override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
                fields?.isVisible = false
                return true
            }
        })
    }

    // what shows depends on the state now; onCreateOptionsMenu only picks the menu
    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        // the actions need something selected; choosing (select all, invert) stays
        menu.setGroupVisible(R.id.selection_edits, viewModel.canEditItems() && !selectedNone)
        menu.setGroupVisible(R.id.selection_files, !selectedNone)
        // the sync button, at any width and always first, so it never moves
        menu.findItem(R.id.sync)?.let { syncButton.prepare(it) }
        // Android caps the toolbar's buttons by its width, and the sync icon takes a place:
        // search (and filter, from 600dp wide) keep theirs beside it rather than move to the
        // menu. Narrower, filter and sort are in the menu always, so they don't move.
        // (and opens its field in the toolbar: collapsible, setUpSearch)
        menu.findItem(R.id.search)?.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW)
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

    override fun showItemDialog(
    ) {
        itemView = ItemViewFragment()
        val fm = supportFragmentManager
        itemView?.show(fm, "ItemDialog")

    }

    override fun showNote(note: Note) {
        val noteView = NoteView(this, note, this)
        noteView.show()
    }

    override fun closeItemView() {
        itemView?.dismiss()
        itemView = null
    }

    // Three kinds of waiting, each its own dialog (BusyDialog), so one ending never closes another

    /** A bulk edit or a count the screen waits for ("Looking at the attachments…"). */
    private var loadingDialog: BusyDialog? = null

    override fun showLoadingAlertDialog(message: String) {
        (loadingDialog ?: BusyDialog(this, null).also { loadingDialog = it }).show(message)
    }

    override fun hideLoadingAlertDialog() {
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

    /** Edited files uploading; not cancellable (a half-sent file is Zotero's problem). */
    private var uploadDialog: BusyDialog? = null

    override fun showAttachmentUploadProgress(attachment: Item, position: Int, total: Int) {
        val dialog = uploadDialog ?: BusyDialog(this, null).also { uploadDialog = it }
        dialog.show(
            (if (total == 1) "Uploading" else "Uploading $position of $total") + ": " +
                    (attachment.data["filename"] ?: attachment.getTitle()),
            progressText = "Keep the app open until it finishes.",
        )
    }

    override fun hideAttachmentUploadProgress() {
        uploadDialog?.dismiss()
        uploadDialog = null
    }

    override fun confirm(title: String, message: String, action: String, onConfirm: () -> Unit) {
        if (isFinishing || isDestroyed) {
            Log.e("zotero", "cannot ask \"$title\": the screen is gone")
            return
        }
        ConfirmDialog.show(this, title, message, action to onConfirm)
    }

    /* Is called by the fragment when an attachment is openned by the user. */
    override fun openAttachmentFileListener(item: Item) {
        viewModel.openAttachment(item)
    }


    override fun describeAttachment(item: Item, onState: (AttachmentLocalState) -> Unit) {
        viewModel.describeAttachment(item, onState)
    }

    /**
     * Long-press menu for an attachment, from the library list's attachment icon and from the
     * item view. A plain tap opens it (fetching Zotero's latest version first).
     */
    /** The actions that apply to [item]'s file as it stands (AttachmentMenu), worked out first. */
    override fun showAttachmentMenu(item: Item) {
        viewModel.describeAttachment(item) { state ->
            viewModel.keptCopies(item) { kept -> showAttachmentMenu(item, state, kept) }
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
     * A snackbar: over the item dialog while it's open (behind its dim it couldn't be
     * seen, or its button tapped), above its Close so that stays in reach; else at the
     * foot of the library. Up to four lines, as some messages say what happened and why;
     * longer when it has a button.
     */
    override fun notify(message: String, action: NoticeAction?) {
        val dialog = itemView?.dialog?.takeIf { it.isShowing }
        val host = dialog?.findViewById<View>(android.R.id.content) ?: findViewById(R.id.nav_host_fragment_container)
        val bar = Snackbar.make(host, message, if (action == null) Snackbar.LENGTH_LONG else ACTION_DURATION)
        dialog?.findViewById<View>(R.id.dialog_actions)?.let { bar.anchorView = it }
        bar.setTextMaxLines(4)
        action?.let { bar.setAction(it.label) { _ -> it.run() } }
        bar.show()
    }

    override fun onPostResume() {
        super.onPostResume()
        viewModel.onResume()
    }

    override fun onNoteAdd(item: Item, text: String) = viewModel.addNote(item, text)

    override fun trashNote(note: Note) {
        viewModel.trashNote(note)
    }

    override fun editNote(note: Note) {
        editNoteAsText(this, note) { edited -> viewModel.modifyNote(edited) }
    }

    override fun onTagAdd(item: Item, tag: String) = viewModel.editTag(item, tag, add = true)

    override fun onTagRemove(item: Item, tag: String) = viewModel.editTag(item, tag, add = false)

    override fun canEditItems(): Boolean = viewModel.canEditItems()

    override fun libraryTags(onResult: (List<String>) -> Unit) =
        viewModel.loadTags { tags -> onResult(tags.map { it.first }) }

    override fun tagColors(): TagColors = viewModel.currentTagColors()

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
                if (!narrowed || selecting || !viewModel.titleTapClears()) return false
                viewModel.clearSearchAndFilter()
                notify(getString(R.string.search_and_filter_cleared))
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                (supportFragmentManager.findFragmentByTag(AvailableScreens.LIBRARY_LISTVIEW_SCREEN.name)
                        as? LibraryListFragment)?.scrollToTop()
                return true
            }
        })
        toolbar.setOnTouchListener { _, event -> taps.onTouchEvent(event); false }
    }
}

// whether the notification permission was asked for (askForDownloadNotifications)
private const val ASKED_NOTIFICATIONS = "asked_post_notifications"

// a message with a button stays long enough to reach for it
private const val ACTION_DURATION = 6000

enum class AvailableScreens {
    LIBRARY_LOADING_SCREEN,
    LIBRARY_LISTVIEW_SCREEN
}