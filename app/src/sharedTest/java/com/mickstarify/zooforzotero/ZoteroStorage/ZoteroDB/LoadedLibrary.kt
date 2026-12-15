package com.mickstarify.zooforzotero.ZoteroStorage.ZoteroDB

import com.mickstarify.zooforzotero.ZoteroStorage.Database.Collection
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item

/**
 * A library held in memory, as InMemoryItemSource reads it: a fake in the unit tests, the
 * whole library read from the database in ItemSourceEquivalenceTest (StoredLibrary).
 */
interface LoadedLibrary {
    /** Every item, children too; null until loaded. */
    val items: List<Item>?
    val collections: List<Collection>?
    /** Keys of items with an attachment: parents of one, and standalone ones (Item.attachmentOwnerKey). */
    val keysWithAttachment: Set<String>
    /** False while the fields left out at load are still loading. */
    val allFieldsLoaded: Boolean

    /** Top-level items. */
    fun getDisplayableItems(): List<Item>
    fun getItemsFromCollection(collection: String): List<Item>
    fun getItemsWithoutCollection(): List<Item>
    fun getTrashItems(): List<Item>
    fun getMyPublications(): List<Item>
    fun getItemWithKey(itemKey: String): Item?
}
