package com.mickstarify.zooforzotero.ZoteroStorage.Database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.mickstarify.zooforzotero.ZoteroAPI.Model.CollectionPOJO
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Maybe

@Entity(tableName = "Collections")
class Collection(
    @PrimaryKey val key: String,
    @ColumnInfo(name = "version") val version: Int,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "parentCollection") val parentCollection: String,
    @ColumnInfo(name = "group") val groupParent: Int = NO_GROUP_ID
) {

    constructor(collectionPOJO: CollectionPOJO, groupID: Int) : this(
        collectionPOJO.key,
        collectionPOJO.version,
        collectionPOJO.getName(),
        collectionPOJO.getParent(),
        groupID
    )

    fun hasParent(): Boolean {
        return parentCollection != "false"
    }

    fun getParent(): String {
        return parentCollection
    }

    companion object {
        const val NO_GROUP_ID = -1
    }
}

@Dao
interface CollectionDao {
    @Query("SELECT * FROM Collections")
    fun getAll(): Maybe<List<Collection>>

    @Query("SELECT COUNT(*) FROM Collections")
    fun getNumber(): Int


    @Query("SELECT * FROM Collections WHERE `group`=:groupID ORDER BY name")
    fun getCollectionsForGroup(groupID: Int): Maybe<List<Collection>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAllCollections(collections: List<Collection>): Completable

    @Update
    fun updateCollections(vararg collection: Collection)

    @Delete
    fun delete(collection: Collection)

    @Query("DELETE FROM Collections WHERE `group`=:groupID")
    fun deleteForGroup(groupID: Int)

    @Query("DELETE FROM Collections where `key` IN (:collectionKeys)")
    fun deleteUsingKeys(collectionKeys: List<String>)
}