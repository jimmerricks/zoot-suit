package com.mickstarify.zooforzotero.LibraryActivity

import com.mickstarify.zooforzotero.ZoteroStorage.Database.Collection
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ZoteroDatabase
import com.mickstarify.zooforzotero.ZoteroStorage.ZoteroDB.LoadedLibrary

/**
 * Library [group] read whole from [database] into memory, with every field, for
 * InMemoryItemSource: children attached to their parents, items by collection, the trash
 * and My Publications. What the app's ZoteroDB used to hold before the list read the
 * database (RoomItemSource); now only ItemSourceEquivalenceTest needs it.
 */
class StoredLibrary(database: ZoteroDatabase, group: Int) : LoadedLibrary {
    override val items: List<Item> = database.loadItems(group)
    override val collections: List<Collection> = database.getCollections(group).blockingGet() ?: emptyList()
    override val allFieldsLoaded = true

    private val byKey = items.associateBy { it.itemKey }
    private val byCollection = HashMap<String, MutableList<Item>>()
    private val trash = database.getTrashedItemsForGroup(group).blockingGet() ?: emptyList()

    override val keysWithAttachment: Set<String>

    init {
        val withAttachment = HashSet<String>()
        for (item in items) {
            item.data["parentItem"]?.let { byKey[it]?.adoptChild(item) }
            item.attachmentOwnerKey()?.let { withAttachment += it }
            for (collection in item.collections) byCollection.getOrPut(collection) { ArrayList() } += item
        }
        keysWithAttachment = withAttachment
    }

    override fun getDisplayableItems() = items.filter { !it.hasParent() }
    override fun getItemsFromCollection(collection: String): List<Item> = byCollection[collection] ?: emptyList()
    override fun getItemsWithoutCollection() = getDisplayableItems().filter { it.collections.isEmpty() }
    override fun getTrashItems() = trash
    override fun getMyPublications() = items.filter { it.data["inPublications"] == "true" }
    override fun getItemWithKey(itemKey: String) = byKey[itemKey]
}
