package com.akshay.musicplayer.data.account

import com.akshay.musicplayer.domain.models.TrackEntity
import org.json.JSONArray
import org.json.JSONObject

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

fun JSONArray.strings(): List<String> = (0 until length()).map { optString(it) }

/** A non-blank string, or null (JSONObject.optString turns JSON null into "null"). */
fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

fun JSONObject.number(key: String): Long? = if (isNull(key)) null else optLong(key)

fun trackJson(
    title: String,
    artist: String,
    album: String?,
    durationMs: Long,
    artworkUrl: String?,
    filePath: String
): JSONObject {
    val videoId = SyncText.videoId(filePath)
    return JSONObject()
        .put("title", title)
        .put("artists", JSONArray().put(artist))
        .put("albumTitle", album ?: JSONObject.NULL)
        .put("durationMs", durationMs.takeIf { it > 0L } ?: JSONObject.NULL)
        .put("artworkUrl", artworkUrl?.takeIf { it.startsWith("http") } ?: JSONObject.NULL)
        .put("provider", if (videoId != null) "youtube" else JSONObject.NULL)
        .put("providerId", videoId ?: JSONObject.NULL)
}

fun TrackEntity.toAccountJson(): JSONObject =
    trackJson(title, artist, SyncText.realAlbum(album), duration, artworkUrl, filePath)

/** Makes a playable track from account data. Songs without a known video are looked up when played. */
fun JSONObject.toTrack(resolved: PlaylistSync.Resolved? = null): TrackEntity {
    val title = optString("title")
    val artist = optJSONArray("artists")?.strings()?.filter { it.isNotBlank() }?.joinToString(", ")
        .orEmpty().ifBlank { "Unknown Artist" }
    val knownVideo = text("providerId")?.takeIf { text("provider") == "youtube" && it.length == 11 }
    val known = if (knownVideo == null) resolved?.find(title, artist) else null
    return TrackEntity(
        id = known?.trackId ?: SyncText.trackId(knownVideo ?: SyncText.songId(artist, title)),
        title = title,
        artist = artist,
        album = text("albumTitle") ?: "YouTube Music",
        duration = number("durationMs") ?: known?.duration ?: 0L,
        albumId = 0L,
        filePath = known?.filePath ?: "online:${knownVideo ?: "$title $artist"}",
        artworkUrl = text("artworkUrl") ?: known?.artworkUrl
    )
}
