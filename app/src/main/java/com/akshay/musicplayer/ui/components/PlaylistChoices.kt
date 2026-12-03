package com.akshay.musicplayer.ui.components

import com.akshay.musicplayer.data.remote.innertube.InnerTubePlaylist
import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.ui.viewmodel.PlayerViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** The rows of a playlist that are [track]: same id, same stream, or same title and artist. */
internal fun List<TrackEntity>.matching(track: TrackEntity): List<TrackEntity> = filter {
    it.id == track.id ||
        (track.filePath.isNotBlank() && it.filePath == track.filePath) ||
        (it.title.equals(track.title, ignoreCase = true) && it.artist.equals(track.artist, ignoreCase = true))
}

internal suspend fun PlayerViewModel.tracksOf(item: PlaylistItemWrapper): List<TrackEntity> = when (item) {
    is PlaylistItemWrapper.YouTube -> getCuratedPlaylistTracks("browse:${item.playlist.id}")
    is PlaylistItemWrapper.CustomOnline -> getOnlinePlaylistTracks(item.playlist.id).first()
    is PlaylistItemWrapper.Local -> getPlaylistTracks(item.playlist.id).first()
}

/**
 * Makes [item] contain [tracks], or not. Songs already in the right state are left alone.
 * Returns false if YouTube refused a change.
 */
internal suspend fun PlayerViewModel.setInPlaylist(
    item: PlaylistItemWrapper,
    tracks: List<TrackEntity>,
    included: Boolean
): Boolean {
    val existing = tracksOf(item)
    val missing = if (included) tracks.filter { existing.matching(it).isEmpty() } else emptyList()
    val unwanted = if (included) emptyList() else tracks.flatMap { existing.matching(it) }.distinctBy { it.id }
    when (item) {
        is PlaylistItemWrapper.CustomOnline -> {
            if (missing.isNotEmpty()) addTracksToOnlinePlaylist(item.playlist.id, missing)
            unwanted.forEach { removeTrackFromOnlinePlaylist(item.playlist.id, it.id) }
        }
        is PlaylistItemWrapper.Local -> {
            if (missing.isNotEmpty()) addTracksToPlaylist(item.playlist.id, missing.map { it.id })
            unwanted.forEach { removeTrackFromPlaylist(item.playlist.id, it.id) }
        }
        is PlaylistItemWrapper.YouTube -> {
            val added = missing.map { addToYouTube(item.playlist, it) }
            val removed = unwanted.map { removeFromYouTube(item.playlist.id, it) }
            forgetYouTubePlaylistTracks(item.playlist.id)
            return (added + removed).all { it }
        }
    }
    return true
}

internal suspend fun PlayerViewModel.addToYouTube(playlist: InnerTubePlaylist, track: TrackEntity): Boolean =
    suspendCancellableCoroutine { continuation ->
        addTrackToYouTubePlaylist(playlist, track) { continuation.resume(it) }
    }

private suspend fun PlayerViewModel.removeFromYouTube(playlistId: String, track: TrackEntity): Boolean =
    suspendCancellableCoroutine { continuation ->
        removeTrackFromYouTubePlaylist(playlistId, track.filePath.removePrefix("online:")) { continuation.resume(it) }
    }
