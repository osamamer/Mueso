package com.akshay.musicplayer.data.account

import com.akshay.musicplayer.data.TrackVersionStore
import com.akshay.musicplayer.data.db.AppDatabase
import com.akshay.musicplayer.data.db.OnlinePlaylistEntity
import com.akshay.musicplayer.data.db.OnlinePlaylistTrackEntity
import com.akshay.musicplayer.data.db.SyncPlaylistEntity
import com.akshay.musicplayer.data.db.SyncPlaylistItemEntity
import com.akshay.musicplayer.data.remote.SpotifyImportRepository
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Keeps online playlists equal to the account. Local-file playlists stay on this phone.
 * Songs from the desktop have no YouTube video yet, so they are stored as "online:<title> <artist>"
 * and looked up when played, unless this phone already knows a video for the same song.
 */
class PlaylistSync(private val db: AppDatabase) {
    private val playlists = db.onlinePlaylistDao()
    private val account = db.accountDao()

    class LocalChange(val link: SyncPlaylistEntity, val data: JSONObject?, val hash: String)

    /** Playlists that were created, edited or deleted here since the last sync. */
    fun localChanges(): List<LocalChange> = db.runInTransaction<List<LocalChange>> {
        val local = playlists.getAllOnlinePlaylistsSync()
        relinkRestoredPlaylists(local)
        val links = account.playlistLinks().associateBy { it.localId }
        val localIds = local.map { it.id }.toSet()

        val edited = local.mapNotNull { playlist ->
            val tracks = playlists.getOnlinePlaylistTracksSync(playlist.id)
            val hash = hashOf(playlist, tracks)
            val link = links[playlist.id]
            if (link?.hash == hash) return@mapNotNull null
            val target = link ?: SyncPlaylistEntity(playlist.id, UUID.randomUUID().toString(), 0L, "")
                .also { account.savePlaylistLink(it) }
            LocalChange(target, toJson(playlist, tracks), hash)
        }
        val deleted = links.values.filter { it.localId !in localIds }.map { LocalChange(it, null, "") }
        edited + deleted
    }

    /** Restoring a backup recreates playlists under new ids; keep them tied to the same account playlist. */
    private fun relinkRestoredPlaylists(local: List<OnlinePlaylistEntity>) {
        val links = account.playlistLinks()
        val localIds = local.map { it.id }.toSet()
        val linkedIds = links.map { it.localId }.toSet()
        val orphans = links.filter { it.localId !in localIds }.toMutableList()
        local.filter { it.id !in linkedIds }.forEach { playlist ->
            val nameHash = nameHash(playlist.name)
            val orphan = orphans.firstOrNull { it.hash.startsWith("$nameHash-") } ?: return@forEach
            orphans.remove(orphan)
            account.dropPlaylistLink(orphan.localId)
            account.savePlaylistLink(orphan.copy(localId = playlist.id, hash = ""))
            account.movePlaylistItems(orphan.localId, playlist.id)
        }
    }

    /** Records that the server has the change that was sent. */
    fun markSent(change: LocalChange, rev: Long) = db.runInTransaction {
        if (change.data == null) forget(change.link) else account.savePlaylistLink(change.link.copy(rev = rev, hash = change.hash))
    }

    /** Applies the server's answer to a push, unless the playlist changed again in the meantime. */
    fun applyAnswer(change: LocalChange, rev: Long, data: JSONObject, resolved: Resolved) = db.runInTransaction {
        val playlist = playlists.getOnlinePlaylistById(change.link.localId)
        val currentHash = playlist?.let { hashOf(it, playlists.getOnlinePlaylistTracksSync(it.id)) } ?: ""
        if (currentHash == change.hash) write(change.link, rev, data, resolved)
    }

    /** Applies a change from another device, unless there are unsent edits here (those get merged). */
    fun applyRemote(remoteId: String, rev: Long, data: JSONObject?, resolved: Resolved) = db.runInTransaction {
        val link = account.playlistLinks().firstOrNull { it.remoteId == remoteId }
        if (link == null) {
            if (data != null) write(SyncPlaylistEntity(0L, remoteId, rev, ""), rev, data, resolved)
            return@runInTransaction
        }
        if (link.rev == rev) return@runInTransaction
        val playlist = playlists.getOnlinePlaylistById(link.localId) ?: return@runInTransaction
        val hash = hashOf(playlist, playlists.getOnlinePlaylistTracksSync(playlist.id))
        if (hash != link.hash) return@runInTransaction
        if (data == null) {
            playlists.deleteOnlinePlaylist(link.localId)
            playlists.clearOnlinePlaylistTracks(link.localId)
            forget(link)
        } else {
            write(link, rev, data, resolved)
        }
    }

    /**
     * First sync only: ties a same-named playlist on this phone to the account's. The desktop's
     * version wins; a version from another phone is merged with this one instead.
     */
    fun linkByName(remoteId: String, rev: Long, data: JSONObject, isFromDesktop: Boolean, resolved: Resolved): Boolean =
        db.runInTransaction<Boolean> {
            val links = account.playlistLinks()
            if (links.any { it.remoteId == remoteId }) return@runInTransaction false
            val linkedIds = links.map { it.localId }.toSet()
            val match = playlists.getAllOnlinePlaylistsSync().firstOrNull {
                it.id !in linkedIds && nameHash(it.name) == nameHash(data.optString("name"))
            } ?: return@runInTransaction false
            val link = SyncPlaylistEntity(match.id, remoteId, 0L, "")
            if (isFromDesktop) write(link, rev, data, resolved) else account.savePlaylistLink(link)
            true
        }

    /** Brings back playlists that are in the account but missing here. */
    fun forgetMissing() = db.runInTransaction {
        val localIds = playlists.getAllOnlinePlaylistsSync().map { it.id }.toSet()
        account.playlistLinks().filter { it.localId !in localIds }.forEach(::forget)
    }

    private fun forget(link: SyncPlaylistEntity) {
        account.dropPlaylistLink(link.localId)
        account.dropPlaylistItems(link.localId)
    }

    private fun write(link: SyncPlaylistEntity, rev: Long, data: JSONObject, resolved: Resolved) {
        val existing = playlists.getOnlinePlaylistById(link.localId)
        val description = data.text("description")
        val cover = data.text("artworkUrl")
        val localId = if (existing == null) {
            playlists.insertOnlinePlaylist(
                OnlinePlaylistEntity(
                    name = data.optString("name"),
                    description = description,
                    artworkUrl = cover,
                    dateCreated = parseIso(data.optString("createdAtIso")),
                    spotifyUrl = data.text("spotifyUrl")
                )
            )
        } else {
            playlists.renameOnlinePlaylist(existing.id, data.optString("name"))
            playlists.updateOnlinePlaylistDescription(existing.id, description)
            if (cover != null) playlists.updateOnlinePlaylistArtwork(existing.id, cover)
            if (existing.spotifyUrl.isNullOrBlank()) {
                data.text("spotifyUrl")?.let { playlists.updateOnlinePlaylistSpotifyUrl(existing.id, it) }
            }
            existing.id
        }

        val rowsByTrackId = playlists.getOnlinePlaylistTracksSync(localId).associateBy { it.trackId }
        val rowsByItem = account.playlistItems(localId)
            .mapNotNull { item -> rowsByTrackId[item.trackId]?.let { item.itemId to it } }
            .toMap()
        val usedTrackIds = mutableSetOf<Long>()
        val items = mutableListOf<SyncPlaylistItemEntity>()
        val rows = data.getJSONArray("items").objects().mapIndexed { index, item ->
            val itemId = item.getString("id")
            val row = (rowsByItem[itemId] ?: newRow(item, resolved))
                .copy(onlinePlaylistId = localId, orderIndex = index)
            val unique = if (usedTrackIds.add(row.trackId)) row else row.copy(trackId = SyncText.trackId(itemId))
            usedTrackIds.add(unique.trackId)
            items += SyncPlaylistItemEntity(localId, unique.trackId, itemId)
            unique
        }
        playlists.clearOnlinePlaylistTracks(localId)
        account.savePlaylistTracks(rows)
        account.dropPlaylistItems(localId)
        account.savePlaylistItems(items)
        if (cover == null && !SpotifyImportRepository.isSpotifyCoverUrl(existing?.artworkUrl)) {
            playlists.updateOnlinePlaylistArtwork(localId, rows.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl)
        }

        val saved = playlists.getOnlinePlaylistById(localId) ?: return
        account.savePlaylistLink(
            link.copy(localId = localId, rev = rev, hash = hashOf(saved, playlists.getOnlinePlaylistTracksSync(localId)))
        )
    }

    private fun newRow(item: JSONObject, resolved: Resolved): OnlinePlaylistTrackEntity {
        val track = item.toTrack(resolved)
        return OnlinePlaylistTrackEntity(
            onlinePlaylistId = 0L,
            trackId = track.id,
            title = track.title,
            artist = track.artist,
            artworkUrl = track.artworkUrl,
            filePath = track.filePath,
            duration = track.duration,
            dateAdded = parseIso(item.optString("addedAtIso"))
        )
    }

    private fun toJson(playlist: OnlinePlaylistEntity, tracks: List<OnlinePlaylistTrackEntity>): JSONObject {
        val known = account.playlistItems(playlist.id).associate { it.trackId to it.itemId }
        val items = tracks.map { SyncPlaylistItemEntity(playlist.id, it.trackId, known[it.trackId] ?: UUID.randomUUID().toString()) }
        account.savePlaylistItems(items)
        val itemIds = items.associate { it.trackId to it.itemId }
        val array = JSONArray()
        tracks.forEach { track ->
            array.put(
                trackJson(track.title, track.artist, null, track.duration, track.artworkUrl, track.filePath)
                    .put("id", itemIds.getValue(track.trackId))
                    .put("addedAtIso", toIso(track.dateAdded.takeIf { it > 0L } ?: playlist.dateCreated))
            )
        }
        return JSONObject()
            .put("name", playlist.name)
            .put("description", playlist.description ?: JSONObject.NULL)
            .put("artworkUrl", playlist.artworkUrl?.takeIf { SpotifyImportRepository.isSpotifyCoverUrl(it) } ?: JSONObject.NULL)
            .put("spotifyUrl", playlist.spotifyUrl ?: JSONObject.NULL)
            .put("createdAtIso", toIso(playlist.dateCreated))
            .put("items", array)
    }

    /** Known YouTube videos by song, so synced songs don't have to be looked up again. */
    class Resolved(tracks: List<OnlinePlaylistTrackEntity>) {
        private val bySong = tracks
            .filter { SyncText.videoId(it.filePath) != null }
            .associateBy { TrackVersionStore.keyOf(it.title, it.artist) }

        fun find(title: String, artist: String): OnlinePlaylistTrackEntity? = bySong[TrackVersionStore.keyOf(title, artist)]
    }

    fun resolved() = Resolved(account.allOnlineTracks())

    companion object {
        private fun nameHash(name: String): String = SyncText.trackId(SyncText.normalizeName(name)).toString(36)

        /** Starts with the hash of the name, see [relinkRestoredPlaylists]. */
        fun hashOf(playlist: OnlinePlaylistEntity, tracks: List<OnlinePlaylistTrackEntity>): String {
            val content = buildString {
                append(playlist.name).append('\n').append(playlist.description.orEmpty())
                tracks.forEach { append('\n').append(it.trackId) }
            }
            return "${nameHash(playlist.name)}-${SyncText.trackId(content).toString(36)}"
        }

        private fun isoFormat(pattern: String) = SimpleDateFormat(pattern, Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        fun toIso(millis: Long): String = isoFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").format(Date(millis))

        fun parseIso(value: String): Long = listOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")
            .firstNotNullOfOrNull { pattern -> runCatching { isoFormat(pattern).parse(value)?.time }.getOrNull() }
            ?: System.currentTimeMillis()
    }
}
