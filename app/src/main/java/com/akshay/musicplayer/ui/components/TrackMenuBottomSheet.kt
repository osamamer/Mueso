package com.akshay.musicplayer.ui.components

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.akshay.musicplayer.data.TrackVersionStore
import com.akshay.musicplayer.data.account.AccountRepository
import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.ui.theme.LocalAccentColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackMenuBottomSheet(
    track: TrackEntity,
    isDarkMode: Boolean = true,
    activePlaylistInfo: com.akshay.musicplayer.ui.screens.SelectedOnlinePlaylist? = null,
    isPlaylistContext: Boolean = false,
    onGoToArtist: () -> Unit = {},
    onGoToAlbum: () -> Unit = {},
    onShowSignalPath: () -> Unit = {},
    onShowEqualizer: () -> Unit = {},
    onAddToPlaylist: () -> Unit = {},
    onChooseVersion: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val account = AccountRepository.get(context)
    // Outlives the sheet, which closes as soon as an item is tapped
    val accountScope = remember { CoroutineScope(Dispatchers.IO) }
    val favoriteKeys by account.favoriteSongKeys.collectAsState(initial = emptySet())
    val tasteChoices by account.preferences.collectAsState(initial = emptyList())
    val songKey = remember(track.title, track.artist) { TrackVersionStore.keyOf(track) }
    val isFavorite = songKey in favoriteKeys
    val isRejected = tasteChoices.any { it.songKey == songKey }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val accent = LocalAccentColor.current
    val sheetBg = if (isDarkMode) Color(0xFF14141E) else Color(0xFFF9F9FB)
    val textPrimary = if (isDarkMode) Color.White else Color(0xFF111115)
    val textSecondary = if (isDarkMode) Color.White.copy(alpha = 0.6f) else Color(0xFF707078)
    val dividerColor = if (isDarkMode) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Track Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val menuArtUri = remember(track.id, track.artworkUrl, track.albumId, track.filePath) {
                    when {
                        !track.artworkUrl.isNullOrBlank() -> track.artworkUrl
                        track.id > 0L && !track.filePath.startsWith("online:") && !track.filePath.startsWith("http") ->
                            "content://media/external/audio/media/${track.id}"
                        track.filePath.isNotBlank() && !track.filePath.startsWith("online:") -> track.filePath
                        track.albumId > 0L -> "content://media/external/audio/albumart/${track.albumId}"
                        else -> null
                    }
                }
                SmartArtworkImage(
                    artworkUrl = menuArtUri,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    thumbnailQuality = "Medium (480p)",
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isDarkMode) Color.DarkGray else Color.LightGray)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = track.artist,
                        color = textSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(color = dividerColor, thickness = 1.dp)
            Spacer(modifier = Modifier.height(4.dp))

            // Action Items
            TrackMenuItem(
                icon = Icons.Default.Person,
                title = "Go to Artist",
                subtitle = track.artist,
                tint = accent,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onClick = {
                    onDismiss()
                    onGoToArtist()
                }
            )

            val hasValidAlbum = !track.album.isNullOrBlank() &&
                    track.album != "<unknown>" &&
                    track.album != "YouTube Music" &&
                    track.album != "Music Video" &&
                    track.album != "Curated Playlist"
            val hasDirectAlbum = !track.albumBrowseId.isNullOrBlank()
            val isPlayingFromAlbumOrPlaylist = activePlaylistInfo != null || isPlaylistContext
            val showGoToAlbum = hasDirectAlbum || isPlayingFromAlbumOrPlaylist || hasValidAlbum

            if (showGoToAlbum) {
                val albumTitle = when {
                    hasValidAlbum -> track.album
                    activePlaylistInfo != null -> activePlaylistInfo.title
                    else -> "Current Album"
                }
                TrackMenuItem(
                    icon = Icons.Default.Album,
                    title = "Go to Album",
                    subtitle = albumTitle,
                    tint = accent,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = {
                        onDismiss()
                        onGoToAlbum()
                    }
                )
            }

            TrackMenuItem(
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                title = "Add to Playlist",
                subtitle = "Save to user or offline playlist",
                tint = accent,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onClick = {
                    onDismiss()
                    onAddToPlaylist()
                }
            )

            TrackMenuItem(
                icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                title = if (isFavorite) "Remove from favorites" else "Add to favorites",
                subtitle = "Also counts towards your taste",
                tint = accent,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onClick = {
                    accountScope.launch { account.toggleFavorite(track) }
                    onDismiss()
                }
            )

            TrackMenuItem(
                icon = Icons.Default.ThumbDown,
                title = if (isRejected) "Allow suggestions" else "Not interested",
                subtitle = if (isRejected) "This song can be suggested again" else "Don't suggest this song",
                tint = accent,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onClick = {
                    accountScope.launch { account.toggleNotInterested(track) }
                    onDismiss()
                }
            )

            if (onChooseVersion != null) {
                TrackMenuItem(
                    icon = Icons.Default.LibraryMusic,
                    title = "Choose version…",
                    subtitle = "Live, acoustic, remix, cover & more",
                    tint = accent,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = {
                        onDismiss()
                        onChooseVersion()
                    }
                )
            }

            TrackMenuItem(
                icon = Icons.Default.GraphicEq,
                title = "Equalizer & DSP",
                subtitle = "Bass boost, frequency bands & studio clarity",
                tint = accent,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onClick = {
                    onDismiss()
                    onShowEqualizer()
                }
            )

            TrackMenuItem(
                icon = Icons.Default.Info,
                title = "Audio Signal Path",
                subtitle = "Format, sample rate, bit depth & DAC routing",
                tint = accent,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onClick = {
                    onDismiss()
                    onShowSignalPath()
                }
            )
        }
    }
}

@Composable
private fun TrackMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tint: Color,
    textPrimary: Color,
    textSecondary: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
