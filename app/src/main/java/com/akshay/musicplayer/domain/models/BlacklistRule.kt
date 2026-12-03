package com.akshay.musicplayer.domain.models

import java.util.Locale
import java.util.UUID

enum class BlacklistTargetType(val label: String) {
    TRACK("Song"),
    ARTIST("Artist"),
    ALBUM("Album"),
    KEYWORD("Keyword")
}

data class BlacklistRule(
    val id: String = UUID.randomUUID().toString(),
    val targetType: BlacklistTargetType,
    val value: String,
    val artistFilter: String = "",
    val trackId: Long? = null,
    val trackDurationMs: Long? = null,
    val startMinute: Int? = null,
    val endMinute: Int? = null
) {
    fun matches(track: TrackEntity, minuteOfDay: Int): Boolean {
        if (!isActiveAt(minuteOfDay)) return false

        return when (targetType) {
            BlacklistTargetType.TRACK -> {
                if (trackId != null && track.filePath.startsWith("online:")) {
                    track.id == trackId
                } else {
                    val durationMatches = trackDurationMs == null || track.duration <= 0L ||
                        kotlin.math.abs(track.duration - trackDurationMs) <= 2_500L
                    normalized(track.title) == normalized(value) &&
                        (artistFilter.isBlank() || isByArtist(track, artistFilter)) &&
                        durationMatches
                }
            }
            BlacklistTargetType.ARTIST -> isByArtist(track, value)
            BlacklistTargetType.ALBUM -> normalized(track.album) == normalized(value) &&
                (artistFilter.isBlank() || isByArtist(track, artistFilter))
            BlacklistTargetType.KEYWORD -> listOf(track.title, track.artist, track.album)
                .any { normalized(it).contains(normalized(value)) }
        }
    }

    fun isActiveAt(minuteOfDay: Int): Boolean {
        val start = startMinute ?: return true
        val end = endMinute ?: return true
        if (start == end) return true
        return if (start < end) {
            minuteOfDay in start until end
        } else {
            minuteOfDay >= start || minuteOfDay < end
        }
    }

    companion object {
        private val ARTIST_SEPARATOR = Regex("(?i)\\s*[,&]\\s*|\\s+(?:feat\\.?|ft\\.?|featuring)\\s+")

        /** True for the whole credit ("A, B") and for each artist in it. */
        private fun isByArtist(track: TrackEntity, artist: String): Boolean {
            val wanted = normalized(artist)
            return normalized(track.artist) == wanted ||
                track.artist.split(ARTIST_SEPARATOR).any { normalized(it) == wanted }
        }

        private fun normalized(value: String): String = value
            .trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
    }
}
