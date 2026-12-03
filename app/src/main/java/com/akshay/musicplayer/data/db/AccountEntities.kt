package com.akshay.musicplayer.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One listen to one song, recorded on this phone or received from another device. */
@Entity(tableName = "plays", indices = [Index("startedAt")])
data class PlayEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
    val artworkUrl: String?,
    val provider: String?,
    val providerId: String?,
    val startedAt: Long,
    val msPlayed: Long,
    /** "finished", "skipped", "stopped", or null while it is still going (or was interrupted). */
    val endReason: String?,
    val endPositionMs: Long,
    val isSynced: Boolean = false,
    val isDeleted: Boolean = false
)

/**
 * A favorite, taste choice, blacklist rule or chosen version, stored the way the account stores it.
 * Favorites and taste choices live only here; rules and versions mirror their own stores.
 */
@Entity(tableName = "sync_items", primaryKeys = ["collection", "id"])
data class SyncItemEntity(
    val collection: String,
    val id: String,
    val data: String,
    val rev: Long = 0L,
    val isDirty: Boolean = true,
    val isDeleted: Boolean = false
)

/** Links an online playlist on this phone to its playlist in the account. */
@Entity(tableName = "sync_playlists")
data class SyncPlaylistEntity(
    @PrimaryKey val localId: Long,
    val remoteId: String,
    val rev: Long,
    /** [com.akshay.musicplayer.data.account.PlaylistSync.hashOf] at the last sync; "" = must be sent. */
    val hash: String
)

/** Remembers which account item a playlist row is, so the desktop keeps its full song details. */
@Entity(tableName = "sync_playlist_items", primaryKeys = ["localId", "trackId"])
data class SyncPlaylistItemEntity(
    val localId: Long,
    val trackId: Long,
    val itemId: String
)
