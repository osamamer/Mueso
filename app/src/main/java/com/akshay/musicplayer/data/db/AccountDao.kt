package com.akshay.musicplayer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun savePlays(plays: List<PlayEntity>)

    @Query("SELECT * FROM plays WHERE isDeleted = 0 ORDER BY startedAt DESC LIMIT :limit")
    fun recentPlays(limit: Int): Flow<List<PlayEntity>>

    @Query("SELECT * FROM plays WHERE isSynced = 0 ORDER BY startedAt LIMIT :limit")
    fun unsyncedPlays(limit: Int): List<PlayEntity>

    /** Skips plays that changed while they were being sent, so the newer version is sent next. */
    @Query("UPDATE plays SET isSynced = 1 WHERE id = :id AND msPlayed = :msPlayed AND endReason IS :endReason AND isDeleted = :isDeleted")
    fun markPlaySynced(id: String, msPlayed: Long, endReason: String?, isDeleted: Boolean)

    @Query("DELETE FROM plays WHERE id IN (:ids)")
    fun dropPlays(ids: List<String>)

    @Query("UPDATE plays SET isDeleted = 1, isSynced = 0 WHERE id = :id")
    fun deletePlay(id: String)

    @Query("UPDATE plays SET isSynced = 0")
    fun markAllPlaysUnsynced()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun saveItems(items: List<SyncItemEntity>)

    @Query("SELECT * FROM sync_items WHERE collection = :collection AND id = :id")
    fun item(collection: String, id: String): SyncItemEntity?

    @Query("SELECT * FROM sync_items WHERE collection = :collection AND isDeleted = 0")
    fun items(collection: String): List<SyncItemEntity>

    @Query("SELECT * FROM sync_items WHERE collection = :collection AND isDeleted = 0")
    fun itemsFlow(collection: String): Flow<List<SyncItemEntity>>

    @Query("SELECT * FROM sync_items WHERE isDirty = 1")
    fun dirtyItems(): List<SyncItemEntity>

    @Query("DELETE FROM sync_items WHERE collection = :collection AND id = :id")
    fun dropItem(collection: String, id: String)

    @Query("DELETE FROM sync_items WHERE isDeleted = 1")
    fun dropDeletedItems()

    @Query("UPDATE sync_items SET rev = 0, isDirty = 1")
    fun markAllItemsDirty()

    @Query("SELECT * FROM sync_playlists")
    fun playlistLinks(): List<SyncPlaylistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun savePlaylistLink(link: SyncPlaylistEntity)

    @Query("DELETE FROM sync_playlists WHERE localId = :localId")
    fun dropPlaylistLink(localId: Long)

    @Query("DELETE FROM sync_playlists")
    fun dropAllPlaylistLinks()

    @Query("SELECT * FROM sync_playlist_items WHERE localId = :localId")
    fun playlistItems(localId: Long): List<SyncPlaylistItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun savePlaylistItems(items: List<SyncPlaylistItemEntity>)

    @Query("DELETE FROM sync_playlist_items WHERE localId = :localId")
    fun dropPlaylistItems(localId: Long)

    @Query("UPDATE sync_playlist_items SET localId = :newLocalId WHERE localId = :oldLocalId")
    fun movePlaylistItems(oldLocalId: Long, newLocalId: Long)

    @Query("DELETE FROM sync_playlist_items")
    fun dropAllPlaylistItems()

    @Query("SELECT * FROM online_playlist_tracks WHERE filePath LIKE 'online:%'")
    fun allOnlineTracks(): List<OnlinePlaylistTrackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun savePlaylistTracks(tracks: List<OnlinePlaylistTrackEntity>)
}
