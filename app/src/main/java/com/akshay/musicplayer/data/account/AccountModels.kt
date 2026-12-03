package com.akshay.musicplayer.data.account

import com.akshay.musicplayer.data.TrackVersionStore
import com.akshay.musicplayer.domain.models.TrackEntity
import org.json.JSONObject

data class TasteArtist(val name: String, val weight: Float, val plays: Int, val sources: List<String>)

/** [title] is null for artists. */
data class TasteChoice(val id: String, val artist: String, val title: String?, val preference: String) {
    /** Same as [TrackVersionStore.keyOf] for a track, or null for an artist. */
    val songKey: String? = title?.let { TrackVersionStore.keyOf(it, artist) }
}

data class FavoriteTrack(val id: String, val track: TrackEntity, val addedAtIso: String)

data class FavoriteLink(
    val collection: String,
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?
)

data class SuggestedTrack(val track: TrackEntity, val because: List<String>)

data class SuggestedArtist(val name: String, val imageUrl: String?, val because: List<String>)

data class SuggestionShelf(val artist: String, val tracks: List<SuggestedTrack>)

data class Suggestions(
    val generatedAt: Long,
    val madeForYou: List<SuggestedTrack>,
    val becauseYouListen: List<SuggestionShelf>,
    val newArtists: List<SuggestedArtist>,
    val forgotten: List<SuggestedTrack>
) {
    companion object {
        private fun tracks(json: JSONObject, key: String) = json.getJSONArray(key).objects().map {
            SuggestedTrack(it.toTrack(), it.getJSONArray("because").strings())
        }

        fun parse(json: JSONObject) = Suggestions(
            generatedAt = json.getLong("generatedAt"),
            madeForYou = tracks(json, "madeForYou"),
            becauseYouListen = json.getJSONArray("becauseYouListen").objects().map {
                SuggestionShelf(it.getString("artist"), tracks(it, "tracks"))
            },
            newArtists = json.getJSONArray("newArtists").objects().map {
                SuggestedArtist(it.getString("name"), it.text("imageUrl"), it.getJSONArray("because").strings())
            },
            forgotten = tracks(json, "forgotten")
        )
    }
}
