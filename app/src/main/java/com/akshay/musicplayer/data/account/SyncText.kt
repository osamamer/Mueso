package com.akshay.musicplayer.data.account

import com.akshay.musicplayer.data.remote.OnlineMusicRepository
import com.akshay.musicplayer.domain.models.BlacklistRule
import java.util.Locale

/** Builds the same record ids as Nuclear on the desktop, so both apps mean the same song. */
object SyncText {
    private val SPACES = Regex("[\\s\\p{Z}]+")
    private val PLACEHOLDER_ALBUMS = setOf(
        "", "<unknown>", "Online Playlist Track", "YouTube Music", "Music Video", "Curated Playlist", "Last Played"
    )

    fun normalizeName(value: String): String =
        value.lowercase(Locale.ROOT).replace(SPACES, " ").trim()

    fun songId(vararg parts: String): String = parts.joinToString("::") { normalizeName(it) }

    fun favoriteTrackId(title: String, artist: String): String =
        songId(OnlineMusicRepository.getPrimaryArtist(artist).ifBlank { artist }, title)

    fun blockId(rule: BlacklistRule): String = songId(
        rule.targetType.name,
        rule.value,
        rule.artistFilter,
        "${if (rule.endMinute != null) rule.startMinute ?: "" else ""}-${if (rule.startMinute != null) rule.endMinute ?: "" else ""}"
    )

    fun realAlbum(album: String?): String? = album?.takeIf { it.trim() !in PLACEHOLDER_ALBUMS }

    /** The YouTube video a track plays, or null while it still has to be looked up. */
    fun videoId(filePath: String): String? = filePath.takeIf { it.startsWith("online:") }
        ?.removePrefix("online:")
        ?.takeIf { it.length == 11 && it.none { char -> char == ' ' || char == '/' } }

    /** A stable positive track id, using the same hash as YouTube search results. */
    fun trackId(key: String): Long {
        var hash = -3750763034362895579L
        for (char in key) {
            hash = (hash xor char.code.toLong()) * 1099511628211L
        }
        return (hash and 0x7FFFFFFFFFFFFFFFL).coerceAtLeast(1L)
    }
}
