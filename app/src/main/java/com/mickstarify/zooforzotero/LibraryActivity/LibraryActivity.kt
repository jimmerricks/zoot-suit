package com.mickstarify.zooforzotero.LibraryActivity

import android.app.ProgressDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.os.PersistableBundle
import android.util.Log
import android.view.GestureDetector
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.Animation
import android.view.animation.LinearInterpolator
import android.view.animation.RotateAnimation
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import com.mickstarify.zooforzotero.SyncSetup.domain.AuthenticationStorageImpl
import com.mickstarify.zooforzotero.SyncSetup.SyncSetupActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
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
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemAttachmentEntry
import com.mickstarify.zooforzotero.LibraryActivity.ItemView.ItemViewFragment
import com.mickstarify.zooforzotero.LibraryActivity.Notes.NoteInteractionListener
import com.mickstarify.zooforzotero.LibraryActivity.Notes.NoteView
import com.mickstarify.zooforzotero.LibraryActivity.Notes.editNoteAsText
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.AttachmentStates
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryListViewModel
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryLoadingScreenViewModel
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.ZoteroAPI.Syncing.SyncStatus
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
    ItemViewFragment.OnItemFragmentInteractionListener,
    ItemAttachmentEntry.OnAttachmentFragmentInteractionListener,
    NoteInteractionListener,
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

        // Back closes the sidebar, else steps back through the library (Back twice at
        // the top exits). A callback rather than onBackPressed(): with targetSdk 36,
        // Android 16 no longer calls onBackPressed() and Back would just close the app.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val drawer = findViewById<DrawerLayout>(R.id.drawerlayout_library)
                if (drawer.isDrawerOpen(GravityCompat.START)) {
                    drawer.closeDrawer(GravityCompat.START)
                } else if (libraryListViewModel.isSelecting()) {
                    libraryListViewModel.changeSelection { end() }
                } else {
                    viewModel.backButtonPressed()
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
        viewModel.pendingEdits.observe(this) { showPendingEdits(it) }
        viewModel.syncStatus.observe(this) { showSyncStatus(it) }
        viewModel.downloadProgress.observe(this) { showDownloads(it) }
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
                        makeToastAlert("Attachments and notes can't be in collections: they go with their parent.")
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

    private var pendingEdits = 0

    /** Edits waiting to go up: the toolbar's sync icon has a dot; its dialog lists them. */
    fun showPendingEdits(count: Int) {
        if (count == pendingEdits) return
        pendingEdits = count
        invalidateOptionsMenu()
    }

    // "Syncing n%" while a sync runs (the turning icon's tooltip), else null; in place of the edit count
    private var syncLabel: String? = null
    // "Downloading 3 of 12" while bulk downloads work, else null: the icon turns for them too
    private var downloadLabel: String? = null
    private val busyLabel get() = syncLabel ?: downloadLabel

    private fun showSyncStatus(status: SyncStatus?) {
        val label = status?.takeIf { it.running }?.let { running ->
            running.percent()?.let { getString(R.string.syncing_progress, it) }
                ?: getString(R.string.syncing)
        }
        if ((label == null) != (syncLabel == null)) {
            // The display stays on while a sync runs: once it sleeps, Doze cuts the
            // network off within minutes and a first sync of a large library stops.
            if (label != null) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            val wasTurning = busyLabel != null
            syncLabel = label
            // the sync a pull asked for has started: its own icon takes over
            if (label != null) stopPullTurning()
            if (wasTurning != (busyLabel != null)) invalidateOptionsMenu() else relabelSyncIcon()
        } else if (label != syncLabel) {
            // only the count: rebuilding the menu for each page would close it while open
            syncLabel = label
            relabelSyncIcon()
        }
        if (status != null) syncDialog?.update(status)
    }

    /**
     * The bulk downloads' progress, or null when none are at work: the sync icon turns
     * while they work, their progress its tooltip unless a sync runs; the sync dialog
     * shows it with Stop downloads.
     */
    private fun showDownloads(status: String?) {
        syncDialog?.showDownloads(status)
        if (status == downloadLabel) return
        val wasTurning = busyLabel != null
        downloadLabel = status
        if (wasTurning != (busyLabel != null)) invalidateOptionsMenu() else relabelSyncIcon()
    }

    // the turning icon's words changed, not whether it turns
    private fun relabelSyncIcon() {
        val label = busyLabel ?: return
        syncIcon?.let { labelSyncIcon(it, label) }
    }

    private var syncIcon: View? = null

    // How far the list is pulled down to sync (1 = far enough), null when it isn't: the
    // sync icon shows the pull, so one icon shows it from the pull to the sync's end.
    private var pull: Float? = null
    // let go far enough: the icon turns until the sync's status arrives, else not for long
    private var pullTurning = false
    private val pullTurningTimeout = Runnable { pullTurning = false; invalidateOptionsMenu() }

    /** The list is pulled [fraction] of the way to a sync (PullToSyncLayout). */
    fun showPull(fraction: Float) {
        if (busyLabel != null || pullTurning || fraction <= 0f) return // already turning
        val starting = pull == null
        pull = fraction
        if (starting) invalidateOptionsMenu() else syncIcon?.let { turnWithPull(it, fraction) }
    }

    /** The pull ended; [sync]: far enough, a sync was asked for. */
    fun endPull(sync: Boolean) {
        if (pull == null) return
        pull = null
        if (sync && busyLabel == null) {
            pullTurning = true
            window.decorView.postDelayed(pullTurningTimeout, 5000)
        }
        invalidateOptionsMenu()
    }

    private fun stopPullTurning() {
        pullTurning = false
        window.decorView.removeCallbacks(pullTurningTimeout)
    }

    /** The still sync icon, turned and faded in as far as the list is pulled. */
    private fun pullSyncIcon(fraction: Float): View =
        layoutInflater.inflate(R.layout.sync_status_action, null).apply {
            labelSyncIcon(this, getString(R.string.pull_to_sync))
            turnWithPull(this, fraction)
        }

    /** The sync button while nothing runs: the sync icon, still, with a dot while edits wait. */
    private fun stillSyncIcon(): View =
        layoutInflater.inflate(R.layout.sync_status_action, null).apply {
            this as ImageView
            if (pendingEdits > 0) setImageResource(R.drawable.sync_with_edits_24)
            labelSyncIcon(this, if (pendingEdits > 0)
                resources.getQuantityString(R.plurals.pending_edits, pendingEdits, pendingEdits)
            else getString(R.string.sync))
        }

    // anticlockwise like the turning icon, three quarters of a turn on the way; far enough
    // it snaps to a whole turn, the angle the turning icon then starts from
    private fun turnWithPull(icon: View, fraction: Float) {
        icon.rotation = if (fraction >= 1f) -360f else -270f * fraction
        icon.alpha = 0.4f + 0.6f * fraction.coerceAtMost(1f)
    }

    /** The sync button while a sync or bulk downloads run: the sync icon turning. */
    private fun turningSyncIcon(): View =
        layoutInflater.inflate(R.layout.sync_status_action, null).apply {
            labelSyncIcon(this, busyLabel ?: getString(R.string.syncing))
            // anticlockwise, the way the icon's arrows point
            startAnimation(RotateAnimation(
                0f, -360f, Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f
            ).apply {
                duration = 1200
                repeatCount = Animation.INFINITE
                interpolator = LinearInterpolator()
            })
        }

    // an action view shows no title: the label goes to TalkBack. A tap opens the sync
    // dialog (edits waiting, last sync, what runs, Sync now) in every state; a pull of the
    // list syncs at once.
    private fun labelSyncIcon(icon: View, label: String?) {
        icon.contentDescription = label
        icon.setOnClickListener { showSyncDialog() }
    }

    // open while the user reads it; redrawn as the sync goes on
    private var syncDialog: SyncDialog? = null

    /** The sync dialog (SyncDialog): the sync button tapped. */
    private fun showSyncDialog() {
        syncDialog?.dismiss()
        syncDialog = SyncDialog(
            this,
            details = viewModel::syncDetails,
            planned = viewModel::plannedSyncStatus,
            editCount = { pendingEdits },
            describeEdits = { onResult ->
                viewModel.describePendingEdits { if (!isFinishing && !isDestroyed) onResult(it) }
            },
            syncNow = viewModel::requestLibraryRefresh,
            stopDownloads = viewModel::stopDownloads,
        ).apply { show(viewModel.syncStatus.value, viewModel.downloadProgress.value) }
    }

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
        window.decorView.removeCallbacks(pullTurningTimeout)
        syncDialog?.dismiss() // its window would leak with the activity (rotation)
        manageAttachmentsDialog?.dismiss()
        super.onDestroy()
    }

    /** Attachment keys whose file is on this device / has edits to sync, for the list's attachment icons. */
    override fun showAttachmentStates(onDevice: Set<String>, edited: Set<String>) {
        libraryListViewModel.setAttachmentStates(AttachmentStates(onDevice, edited))
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        super.onCreateOptionsMenu(menu)
        menuInflater.inflate(
            if (selecting) R.menu.library_selection else R.menu.activity_library_actionbar, menu
        )
        return true
    }

    // here rather than in onCreateOptionsMenu: LibraryListFragment re-inflates the menu after it
    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        // the actions need something selected; choosing (select all, invert) stays
        menu.setGroupVisible(R.id.selection_edits, viewModel.canEditItems() && !selectedNone)
        menu.setGroupVisible(R.id.selection_files, !selectedNone)
        // the sync button, at any width and always first, so it never moves: turning while a
        // sync or bulk downloads run, following the list while it's pulled down to sync, else
        // still (with a dot while edits wait)
        val turning = busyLabel != null || pullTurning
        val pulled = pull?.takeIf { !turning }
        menu.findItem(R.id.sync)?.apply {
            title = busyLabel ?: getString(R.string.sync)
            // A view removed mid-animation is drawn by its parent until the animation ends,
            // which this one never does: stop the old icon before the menu drops it.
            syncIcon?.clearAnimation()
            syncIcon = when {
                turning -> turningSyncIcon()
                pulled != null -> pullSyncIcon(pulled)
                else -> stillSyncIcon()
            }
            actionView = syncIcon
        }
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
        val alert = AlertDialog.Builder(this)
        alert.setIcon(R.drawable.ic_error_black_24dp)
        alert.setTitle(title)
        alert.setMessage(message)
        alert.setPositiveButton("OK") { _, _ -> onClick() }
        try {
            alert.show()
        } catch (exception: WindowManager.BadTokenException) {
            Log.e("zotero", "error cannot show error dialog. ${message}")
        }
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

    override fun showLoadingAlertDialog(message: String) {
        if (progressDialog == null) {
            progressDialog = ProgressDialog(this)
        }
        progressDialog?.isIndeterminate = true
        progressDialog?.setMessage(message)
        progressDialog?.show()

    }

    override fun hideLoadingAlertDialog() {
        // dismiss, not hide: a hidden dialog stays attached and showed again, stale, when
        // the screen came back from another app (the file just opened, a share)
        progressDialog?.dismiss()
        progressDialog = null
    }

    @Suppress("DEPRECATION")
    var progressDialog: ProgressDialog? = null

    @Suppress("DEPRECATION")
    override fun updateAttachmentDownloadProgress(progress: Int, total: Int) {
        if (progressDialog == null) {
            progressDialog = ProgressDialog(this)
            progressDialog?.setTitle("Downloading")
            progressDialog?.setButton("Cancel") { dialogInterface, _ ->
                viewModel.cancelAttachmentDownload()
            }
        }
        if (true) { // if (total == 0) {
            progressDialog?.isIndeterminate = true
            val progressString = if (progress == 0) {
                ""
            } else {
                if (total > 0) {
                    "$progress/${total}KB"
                } else {
                    "${progress}KB"
                }
            }

            progressDialog?.setMessage(progressString.ifEmpty { "Starting…" })
        }
        progressDialog?.show()
    }

    override fun hideAttachmentDownloadProgress() {
        progressDialog?.dismiss() // see hideLoadingAlertDialog
        progressDialog = null
    }

    var uploadProgressDialog: ProgressDialog? = null
    override fun showAttachmentUploadProgress(attachment: Item, position: Int, total: Int) {
        if (uploadProgressDialog == null) {
            uploadProgressDialog = ProgressDialog(this)
            uploadProgressDialog?.isIndeterminate = true
            uploadProgressDialog?.setCancelable(false)
        }
        uploadProgressDialog?.setTitle(
            if (total == 1) "Uploading" else "Uploading $position of $total"
        )
        uploadProgressDialog?.setMessage(
            "${attachment.data["filename"] ?: attachment.getTitle()}\n\nKeep the app open until it finishes."
        )
        uploadProgressDialog?.show()
    }

    override fun hideAttachmentUploadProgress() {
        uploadProgressDialog?.dismiss()
        uploadProgressDialog = null
    }

    override fun createYesNoPrompt(
        title: String,
        message: String, yesText: String, noText: String,
        onYesClick: () -> Unit,
        onNoClick: () -> Unit
    ) {
        val alert = AlertDialog.Builder(this)
        alert.setTitle(title)
        alert.setMessage(message)
        alert.setPositiveButton(yesText) { _, _ -> onYesClick() }
        alert.setNegativeButton(noText) { _, _ -> onNoClick() }
        try {
            alert.show()
        } catch (exception: WindowManager.BadTokenException) {
            Log.e("zotero", "error creating window bro")
        }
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
                    else -> createYesNoPrompt(
                        "Delete this copy?",
                        "\"${file.name}\" holds edits made on this device before Zotero's newer " +
                                "version replaced them. Deleted, they are gone.",
                        "Delete", "Cancel", { viewModel.deleteKeptCopy(file) }, {}
                    )
                }
            }.show()
    }

    override fun openLinkedAttachmentListener(item: Item) {
        viewModel.openAttachment(item)
    }


    override fun onListFragmentInteraction(item: Item?) {
        Log.d("zotero", "got onListFragmentInteraction from item ${item?.itemKey}")
    }

    override fun makeToastAlert(message: String) {
        val toast = Toast.makeText(this, message, Toast.LENGTH_LONG)
        toast.show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Log.d(packageName, "got intent ${intent.action} $intent")
    }

    override fun onPause() {
        Log.e("zotero", "paused")
        super.onPause()
    }

    override fun onPostResume() {
        super.onPostResume()
        viewModel.onResume()
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        Log.e("zotero", "restored!")
    }

    override fun onResume() {
        super.onResume()
        Log.d("zotero", "onResume called.")
    }

    override fun onNoteAdd(item: Item, text: String) = viewModel.addNote(item, text)

    override fun onNoteEdit(note: Note) {
        viewModel.modifyNote(note)
    }

    override fun onNoteDelete(note: Note) {
        viewModel.deleteNote(note)
    }

    override fun deleteNote(note: Note) {
        viewModel.deleteNote(note)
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
                makeToastAlert(getString(R.string.search_and_filter_cleared))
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

enum class AvailableScreens {
    LIBRARY_LOADING_SCREEN,
    LIBRARY_LISTVIEW_SCREEN
}