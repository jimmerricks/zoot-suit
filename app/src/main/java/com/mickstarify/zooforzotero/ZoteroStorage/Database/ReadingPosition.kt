package com.mickstarify.zooforzotero.ZoteroStorage.Database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Where an attachment was being read in the built-in reader, on this device and in
 * Zotero (Reader/ReadingPositions has the rules). Positions are JSON text of the form
 * Zotero syncs (readerhost ReadingPosition: a PDF's page index, an EPUB's CFI, a snapshot's
 * scroll percentage). Keyed by library and attachment key, no foreign key to ItemInfo:
 * Zotero's position may come before the item does.
 */
@Entity(tableName = "ReadingPosition", primaryKeys = ["group", "attachmentKey"])
data class ReadingPosition(
    @ColumnInfo(name = "group") val group: Int,
    @ColumnInfo(name = "attachmentKey") val attachmentKey: String,
    /** The reader's last view state here (page, scroll, zoom), as JSON; null if never opened here. */
    @ColumnInfo(name = "viewState") val viewState: String? = null,
    /** This device's position, the part of [viewState] Zotero keeps; null if none. */
    @ColumnInfo(name = "position") val position: String? = null,
    /** When [position] last changed here (ms), 0 never: moving, not just opening or zooming. */
    @ColumnInfo(name = "movedAt") val movedAt: Long = 0,
    /** Zotero's position (its lastPageIndex setting), as last known here; null if none. */
    @ColumnInfo(name = "zotero") val zotero: String? = null,
    /** The setting's version in Zotero, 0 if none known: a write names it, so it can't overwrite one unseen. */
    @ColumnInfo(name = "zoteroVersion") val zoteroVersion: Int = 0,
    /** When this device learned [zotero] (ms), 0 never. */
    @ColumnInfo(name = "zoteroSeenAt") val zoteroSeenAt: Long = 0,
)

/** Blocking; call off the main thread. */
@Dao
interface ReadingPositionDao {
    @Query("SELECT * FROM ReadingPosition WHERE `group` = :group AND attachmentKey = :attachmentKey")
    fun get(group: Int, attachmentKey: String): ReadingPosition?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(position: ReadingPosition)

    /** Those moved here since Zotero's was learned: perhaps to send (ReadingPositions.pending). */
    @Query("SELECT * FROM ReadingPosition WHERE position IS NOT NULL AND movedAt > zoteroSeenAt")
    fun movedSinceZotero(): List<ReadingPosition>

    @Query("DELETE FROM ReadingPosition WHERE `group` = :group")
    fun deleteForGroup(group: Int)

    @Query("DELETE FROM ReadingPosition WHERE attachmentKey IN (:keys)")
    fun delete(keys: List<String>)
}
