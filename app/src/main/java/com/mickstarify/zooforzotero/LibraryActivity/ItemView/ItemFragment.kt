package com.mickstarify.zooforzotero.LibraryActivity.ItemView

import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mickstarify.zooforzotero.LibraryActivity.TagColors
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryListViewModel
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item

/**
 * The item screen: the item the list's tap opened, over the list (LibraryActivity.showItem),
 * with the toolbar's Up and Back to leave it. One list of rows (ItemRows): the title, then
 * the sections in the user's order. Its edits (tags, collections, attachments, a new note)
 * are in the toolbar's menu, the same dialogs as for a selection; a note or attachment row
 * acts on that note or file (tap, long press).
 */
class ItemFragment : Fragment(R.layout.fragment_item) {

    /** What the screen asks of its activity. */
    interface Host : ItemAdapter.Host {
        fun hasPendingEdits(item: Item): Boolean
        fun tagColors(): TagColors
        fun itemSections(): List<ItemSection>
    }

    private lateinit var host: Host
    private lateinit var adapter: ItemAdapter
    private var list: RecyclerView? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        host = context as? Host ?: throw IllegalStateException("$context must implement ItemFragment.Host")
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val library = ViewModelProvider(requireActivity())[LibraryListViewModel::class.java]
        adapter = ItemAdapter(host)
        list = view.findViewById<RecyclerView>(R.id.recyclerView_item).also {
            it.layoutManager = LinearLayoutManager(requireContext())
            it.adapter = adapter
            // the last rows scroll clear of the navigation bar (edge to edge)
            val bottom = it.paddingBottom
            ViewCompat.setOnApplyWindowInsetsListener(it) { v, insets ->
                v.updatePadding(bottom = bottom + insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom)
                insets
            }
        }
        library.getOnItemClicked().observe(viewLifecycleOwner) { render(it) }
        // an edit on this device (a tag, a note): drawn again in place
        library.getOnItemChanged().observe(viewLifecycleOwner) { item ->
            if (item === library.getOnItemClicked().value) render(item)
        }
        // a download, removal or upload while the item is open
        library.getAttachmentStates().observe(viewLifecycleOwner) { adapter.refreshAttachmentStates() }
    }

    override fun onResume() {
        super.onResume()
        // a file opened from here may have been edited meanwhile
        if (::adapter.isInitialized) adapter.refreshAttachmentStates()
    }

    private fun render(item: Item?) {
        // the screen restored after Android ended the app: the library opens on its list
        if (item == null || item.itemType == "attachment" || item.itemType == "note") return
        adapter.show(item, ItemRows.of(item, host.itemSections(), host.hasPendingEdits(item), host.tagColors()))
    }

    fun scrollToTop() {
        list?.scrollToPosition(0)
    }

    override fun onDestroyView() {
        list = null
        super.onDestroyView()
    }
}
