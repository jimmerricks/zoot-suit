package com.mickstarify.zooforzotero.ZoteroStorage.Database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * A PDF, EPUB or snapshot annotation (Zotero's item type "annotation", a child of the
 * attachment [parentKey]), kept apart from ItemInfo: a library can hold tens of thousands,
 * and nothing but the reader (Zoot Suit Riot, through AnnotationProvider) shows them.
 *
 * [data] is the annotation as Zotero's "data" object, with this device's changes in it;
 * [base] is that object as Zotero last sent it (null for one made here), so an upload
 * sends only what changed here and a sync can tell this device's changes from Zotero's.
 * Keyed by item key alone (keys are unique across libraries), no foreign key to ItemInfo,
 * for the reason AttachmentBase gives.
 */
@Entity(
    tableName = "Annotation",
    indices = [Index(value = ["group", "parentKey"]), Index(value = ["state"])]
)
data class Annotation(
    @PrimaryKey @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "group") val group: Int,
    @ColumnInfo(name = "parentKey") val parentKey: String,
    /** Zotero's version of it; 0 for one made here and not uploaded yet. */
    @ColumnInfo(name = "version") val version: Int,
    @ColumnInfo(name = "data") val data: String,
    @ColumnInfo(name = "base") val base: String?,
    /** [SYNCED], [CHANGED] (made or edited here) or [DELETED] (removed here, not in Zotero yet). */
    @ColumnInfo(name = "state") val state: Int,
) {
    companion object {
        const val SYNCED = 0
        const val CHANGED = 1
        const val DELETED = 2
    }
}

/** Blocking; call off the main thread. */
@Dao
interface AnnotationDao {
    /** An attachment's annotations as shown: those removed here left out. */
    @Query("SELECT * FROM Annotation WHERE `group` = :group AND parentKey = :parentKey AND state != ${Annotation.DELETED}")
    fun forAttachment(group: Int, parentKey: String): List<Annotation>

    /** An attachment's annotations, those removed here too. */
    @Query("SELECT * FROM Annotation WHERE `group` = :group AND parentKey = :parentKey")
    fun allForAttachment(group: Int, parentKey: String): List<Annotation>

    @Query("SELECT * FROM Annotation WHERE `key` IN (:keys)")
    fun byKeys(keys: List<String>): List<Annotation>

    /** Those waiting to go up: made, edited or removed here. */
    @Query("SELECT * FROM Annotation WHERE `group` = :group AND state != ${Annotation.SYNCED}")
    fun pending(group: Int): List<Annotation>

    @Query("SELECT COUNT(*) FROM Annotation WHERE `group` = :group AND state != ${Annotation.SYNCED}")
    fun countPending(group: Int): Int

    /** The attachments with annotations waiting to go up. */
    @Query("SELECT DISTINCT parentKey FROM Annotation WHERE `group` = :group AND state != ${Annotation.SYNCED}")
    fun pendingParents(group: Int): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(annotations: List<Annotation>)

    @Query("DELETE FROM Annotation WHERE `key` IN (:keys)")
    fun delete(keys: List<String>)

    @Query("DELETE FROM Annotation WHERE `group` = :group")
    fun deleteForGroup(group: Int)
}
