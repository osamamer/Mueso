package com.akshay.musicplayer.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.akshay.musicplayer.data.TrackVersionStore
import com.akshay.musicplayer.data.account.SuggestedArtist
import com.akshay.musicplayer.data.account.SuggestedTrack
import com.akshay.musicplayer.data.account.Suggestions
import com.akshay.musicplayer.data.account.SyncText
import com.akshay.musicplayer.data.account.TasteChoice
import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.ui.screens.Artwork
import kotlinx.coroutines.launch

/** Hides what was marked "never" or "not interested" right away, before the server has new picks. */
private class TasteFilter(choices: List<TasteChoice>) {
    private val songs = choices.mapNotNull { it.songKey }.toSet()
    private val artists = choices.filter { it.title == null && it.preference == "never" }
        .map { SyncText.normalizeName(it.artist) }.toSet()

    fun allows(artist: String) = artist.split(", ").none { SyncText.normalizeName(it) in artists }

    fun allows(track: TrackEntity) = TrackVersionStore.keyOf(track) !in songs && allows(track.artist)
}

/** "Made for you" and the other suggestions from the Nuclear account, as rows on the home page. */
fun LazyListScope.suggestionShelves(
    suggestions: Suggestions,
    choices: List<TasteChoice>,
    textPrimary: Color,
    textSecondary: Color,
    placeholder: Color,
    onPlay: (List<TrackEntity>, Int) -> Unit,
    onArtistClick: (String) -> Unit,
    onRefresh: suspend () -> Unit
) {
    val filter = TasteFilter(choices)
    val shelves = buildList {
        add("Made for you" to suggestions.madeForYou)
        suggestions.becauseYouListen.forEach { add("More like ${it.artist}" to it.tracks) }
        add("Rediscover" to suggestions.forgotten)
    }
    shelves.forEachIndexed { index, (title, tracks) ->
        val allowed = tracks.filter { filter.allows(it.track) }
        if (allowed.isNotEmpty()) {
            item(key = "suggested_$title") {
                ShelfHeader(title, textPrimary, textSecondary, onRefresh.takeIf { index == 0 })
                TrackRow(allowed, textPrimary, textSecondary, placeholder) { onPlay(allowed.map { it.track }, it) }
            }
        }
    }
    val artists = suggestions.newArtists.filter { filter.allows(it.name) }
    if (artists.isNotEmpty()) {
        item(key = "suggested_artists") {
            ShelfHeader("New artists for you", textPrimary, textSecondary, null)
            ArtistRow(artists, textPrimary, textSecondary, placeholder, onArtistClick)
        }
    }
}

@Composable
private fun ShelfHeader(title: String, textPrimary: Color, textSecondary: Color, onRefresh: (suspend () -> Unit)?) {
    val scope = rememberCoroutineScope()
    var isRefreshing by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = textPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (onRefresh != null) {
            IconButton(
                enabled = !isRefreshing,
                onClick = {
                    isRefreshing = true
                    scope.launch {
                        try {
                            onRefresh()
                        } finally {
                            isRefreshing = false
                        }
                    }
                }
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "New picks", tint = if (isRefreshing) textSecondary.copy(alpha = 0.3f) else textSecondary)
            }
        }
    }
}

@Composable
private fun TrackRow(tracks: List<SuggestedTrack>, textPrimary: Color, textSecondary: Color, placeholder: Color, onClick: (Int) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(tracks) { index, (track, because) ->
            Column(
                modifier = Modifier
                    .width(130.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onClick(index) }
            ) {
                Artwork(track.artworkUrl, placeholder, Modifier.fillMaxWidth().aspectRatio(1f))
                Spacer(Modifier.height(8.dp))
                Text(track.title, color = textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (because.isNotEmpty()) {
                    Text("Like ${because.take(2).joinToString(" & ")}", color = textSecondary.copy(alpha = 0.45f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ArtistRow(artists: List<SuggestedArtist>, textPrimary: Color, textSecondary: Color, placeholder: Color, onClick: (String) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(artists, key = { it.name }) { artist ->
            Column(
                modifier = Modifier
                    .width(92.dp)
                    .clickable { onClick(artist.name) },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Artwork(artist.imageUrl, placeholder, Modifier.size(84.dp).clip(CircleShape))
                Spacer(Modifier.height(6.dp))
                Text(artist.name, color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text("Like ${artist.because.take(2).joinToString(" & ")}", color = textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
