package com.akshay.musicplayer.data.account

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.akshay.musicplayer.BuildConfig
import com.akshay.musicplayer.data.db.AppDatabase
import com.akshay.musicplayer.data.db.PlayEntity
import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.media.player.MediaPlayerController
import com.akshay.musicplayer.media.player.PlayerEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Saves what is played to the phone's listening history. Light profile apps record nothing. */
class ListeningRecorder(private val context: Context, private val controller: MediaPlayerController) {
    private val tracker = PlayTracker { UUID.randomUUID().toString() }
    private var lastTrack: TrackEntity? = null

    fun start(scope: CoroutineScope) {
        if (BuildConfig.LIGHT_PROFILE.isNotBlank()) return
        scope.launch {
            controller.playbackState().collect { state ->
                val previous = lastTrack
                val listens = tracker.onState(state, System.currentTimeMillis(), SystemClock.elapsedRealtime())
                if (state.currentTrackId != previous?.id) {
                    lastTrack = controller.getCurrentQueue().firstOrNull { it.id == state.currentTrackId }
                }
                listens.forEach { save(it, listOfNotNull(previous, lastTrack)) }
            }
        }
        scope.launch {
            controller.mediaEvents().collect { event ->
                if (event is PlayerEvent.TrackEnded) {
                    tracker.onTrackEnded()?.let { save(it, listOfNotNull(lastTrack)) }
                }
            }
        }
    }

    private suspend fun save(listen: PlayTracker.Listen, candidates: List<TrackEntity>) {
        val track = candidates.firstOrNull { it.id == listen.trackId }
            ?: controller.getCurrentQueue().firstOrNull { it.id == listen.trackId }
            ?: return
        val videoId = SyncText.videoId(track.filePath)
        val play = PlayEntity(
            id = listen.id,
            title = track.title,
            artist = track.artist,
            album = SyncText.realAlbum(track.album),
            durationMs = listen.durationMs.takeIf { it > 0L } ?: track.duration,
            artworkUrl = track.artworkUrl?.takeIf { it.startsWith("http") },
            provider = if (videoId != null) "youtube" else "mobile",
            providerId = videoId ?: SyncText.favoriteTrackId(track.title, track.artist),
            startedAt = listen.startedAt,
            msPlayed = listen.msPlayed,
            endReason = listen.endReason,
            endPositionMs = listen.positionMs
        )
        withContext(Dispatchers.IO) {
            runCatching { AppDatabase.getDatabase(context).accountDao().savePlays(listOf(play)) }
                .onFailure { Log.e("MUESO_HISTORY", "Could not save a play", it) }
        }
        if (listen.endReason != null) AccountRepository.get(context).syncSoon()
    }
}
