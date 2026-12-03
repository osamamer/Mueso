package com.akshay.musicplayer.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.akshay.musicplayer.data.db.OnlinePlaylistEntity
import com.akshay.musicplayer.data.db.PlaylistEntity
import com.akshay.musicplayer.data.remote.innertube.InnerTubePlaylist
import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.ui.screens.CreateOnlinePlaylistDialog
import com.akshay.musicplayer.ui.screens.CreatePlaylistDialog
import com.akshay.musicplayer.ui.viewmodel.PlayerViewModel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private val AccentOrange: Color
    @Composable
    get() = com.akshay.musicplayer.ui.theme.LocalAccentColor.current

private val YouTubeRed = Color(0xFFFF0000)
private val LocalGreen = Color(0xFF34C759)
private val PurpleGradient = listOf(Color(0xFF8E2DE2), Color(0xFF4A00E0))

sealed class PlaylistItemWrapper {
    abstract val key: String
    abstract val name: String

    data class YouTube(val playlist: InnerTubePlaylist) : PlaylistItemWrapper() {
        override val key get() = "youtube:${playlist.id}"
        override val name get() = playlist.title
    }
    data class CustomOnline(val playlist: OnlinePlaylistEntity) : PlaylistItemWrapper() {
        override val key get() = "online:${playlist.id}"
        override val name get() = playlist.name
    }
    data class Local(val playlist: PlaylistEntity) : PlaylistItemWrapper() {
        override val key get() = "local:${playlist.id}"
        override val name get() = playlist.name
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistBottomSheet(
    track: TrackEntity? = null,
    tracks: List<TrackEntity> = emptyList(),
    viewModel: PlayerViewModel,
    isDarkMode: Boolean = true,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val effectiveTracks = remember(track, tracks) {
        if (track != null) listOf(track) else tracks
    }

    val isYouTubeLoggedIn by viewModel.isYouTubeLoggedIn.collectAsState()
    val youtubeUserPlaylists by viewModel.youtubeUserPlaylists.collectAsState()
    val onlinePlaylists by viewModel.onlinePlaylists.collectAsState()
    val offlinePlaylists by viewModel.playlists.collectAsState()

    var selectedFilter by remember { mutableStateOf("All") }
    var showCreateDialogType by remember { mutableStateOf<String?>(null) } // "online", "local", "youtube"
    var showCreateChoiceDialog by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    // What the user ticked or unticked; nothing is saved until Done.
    val changes = remember { mutableStateMapOf<String, Boolean>() }
    // Whether the song is in each playlist right now. YouTube playlists are filled in as they are shown.
    val saved = remember { mutableStateMapOf<String, Boolean>() }
    // Playlists listed first: the ones that already had the song, and the ones just created.
    var pinnedKeys by remember { mutableStateOf<Set<String>?>(null) }

    val isPureBlack = com.akshay.musicplayer.ui.theme.LocalIsPureBlack.current
    val sheetBg = if (isDarkMode) (if (isPureBlack) Color(0xFF0D0D0D) else Color(0xFF1A1A2E)) else Color(0xFFFFFFFF)
    val textPrimary = if (isDarkMode) Color.White else Color(0xFF1D1D1F)
    val textSecondary = if (isDarkMode) Color.White.copy(alpha = 0.5f) else Color(0xFF6E6E73)
    val cardBg = if (isDarkMode) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.04f)

    // Dialog for creating YouTube playlist
    if (showCreateDialogType == "youtube") {
        CreateOnlinePlaylistDialog(
            onDismiss = { showCreateDialogType = null },
            onCreate = { name, desc ->
                viewModel.createYouTubePlaylist(name, desc ?: "") { id ->
                    if (id != null) {
                        effectiveTracks.forEach { trk ->
                            viewModel.addTrackToYouTubePlaylist(InnerTubePlaylist(id = id, title = name), trk)
                        }
                        saved["youtube:$id"] = effectiveTracks.size == 1
                        pinnedKeys = pinnedKeys.orEmpty() + "youtube:$id"
                        val msg = if (effectiveTracks.isEmpty()) "Created YouTube Playlist \"$name\""
                        else if (effectiveTracks.size == 1) "Added \"${effectiveTracks.first().title}\" to \"$name\" (YouTube)"
                        else "Added ${effectiveTracks.size} tracks to \"$name\" (YouTube)"
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Failed to create YouTube Playlist", Toast.LENGTH_SHORT).show()
                    }
                }
                showCreateDialogType = null
            },
            isDarkMode = isDarkMode
        )
    }

    // Dialog for creating Custom Online Playlist
    if (showCreateDialogType == "online") {
        CreateOnlinePlaylistDialog(
            onDismiss = { showCreateDialogType = null },
            onCreate = { name, desc ->
                viewModel.createOnlinePlaylist(name, desc) { newId ->
                    changes["online:$newId"] = true
                    pinnedKeys = pinnedKeys.orEmpty() + "online:$newId"
                }
                searchText = ""
                showCreateDialogType = null
            },
            isDarkMode = isDarkMode
        )
    }

    // Dialog for creating Local Playlist
    if (showCreateDialogType == "local") {
        CreatePlaylistDialog(
            isDarkMode = isDarkMode,
            onConfirm = { name ->
                viewModel.createPlaylist(name) { newId ->
                    changes["local:$newId"] = true
                    pinnedKeys = pinnedKeys.orEmpty() + "local:$newId"
                }
                searchText = ""
                showCreateDialogType = null
            },
            onDismiss = { showCreateDialogType = null }
        )
    }

    // Choice Dialog to pick playlist type if clicking "Create New"
    if (showCreateChoiceDialog) {
        CreatePlaylistChoiceDialog(
            isYouTubeLoggedIn = isYouTubeLoggedIn,
            isDarkMode = isDarkMode,
            onSelectType = { type ->
                showCreateChoiceDialog = false
                showCreateDialogType = type
            },
            onDismiss = { showCreateChoiceDialog = false }
        )
    }

    val everyItem = remember(youtubeUserPlaylists, onlinePlaylists, offlinePlaylists, isYouTubeLoggedIn) {
        val youtube = if (isYouTubeLoggedIn) youtubeUserPlaylists.distinctBy { it.id } else emptyList()
        youtube.map { PlaylistItemWrapper.YouTube(it) } +
            onlinePlaylists.map { PlaylistItemWrapper.CustomOnline(it) } +
            offlinePlaylists.map { PlaylistItemWrapper.Local(it) }
    }

    suspend fun loadSaved(item: PlaylistItemWrapper) {
        if (item.key in saved) return
        val single = effectiveTracks.singleOrNull()
        saved[item.key] = single != null && viewModel.tracksOf(item).matching(single).isNotEmpty()
    }

    LaunchedEffect(Unit) {
        val onDevice = everyItem.filter { it !is PlaylistItemWrapper.YouTube }
        onDevice.forEach { loadSaved(it) }
        pinnedKeys = pinnedKeys.orEmpty() + onDevice.map { it.key }.filter { saved[it] == true }
    }

    val allItems = remember(everyItem, selectedFilter, searchText, pinnedKeys) {
        val query = searchText.trim()
        everyItem
            .filter {
                when (selectedFilter) {
                    "YouTube" -> it is PlaylistItemWrapper.YouTube
                    "Online" -> it is PlaylistItemWrapper.CustomOnline
                    "Local" -> it is PlaylistItemWrapper.Local
                    else -> true
                }
            }
            .filter { it.name.contains(query, ignoreCase = true) }
            .sortedByDescending { it.key in pinnedKeys.orEmpty() }
    }

    fun saveChanges() {
        val wanted = everyItem.mapNotNull { item ->
            changes[item.key]?.takeIf { it != (saved[item.key] ?: false) }?.let { item to it }
        }
        onDismiss()
        if (wanted.isEmpty()) return
        val appContext = context.applicationContext
        viewModel.viewModelScope.launch {
            val failed = wanted.filterNot { (item, included) -> viewModel.setInPlaylist(item, effectiveTracks, included) }
            val done = wanted - failed.toSet()
            fun describe(verb: String, items: List<PlaylistItemWrapper>): String? = when (items.size) {
                0 -> null
                1 -> "$verb \"${items.single().name}\""
                else -> "$verb ${items.size} playlists"
            }
            val message = listOfNotNull(
                describe("Added to", done.filter { it.second }.map { it.first }),
                describe("Removed from", done.filterNot { it.second }.map { it.first }),
                describe("Couldn't update", failed.map { it.first })
            ).joinToString(". ")
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (isDarkMode) Color.White.copy(alpha = 0.3f) else Color.Black.copy(alpha = 0.2f))
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Add to Playlist",
                    color = textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                if (track != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${track.title} • ${track.artist}",
                        color = AccentOrange,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                } else if (effectiveTracks.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${effectiveTracks.size} tracks selected",
                        color = AccentOrange,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                singleLine = true,
                placeholder = { Text("Find a playlist", color = textSecondary) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = textSecondary) },
                trailingIcon = {
                    if (searchText.isNotEmpty()) {
                        IconButton(onClick = { searchText = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search", tint = textSecondary)
                        }
                    }
                },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentOrange,
                    unfocusedBorderColor = textSecondary.copy(alpha = 0.3f),
                    cursorColor = AccentOrange,
                    focusedTextColor = textPrimary,
                    unfocusedTextColor = textPrimary
                ),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            )

            // Filter Categories
            val filterOptions = mutableListOf("All")
            if (isYouTubeLoggedIn) filterOptions.add("YouTube")
            filterOptions.add("Online")
            filterOptions.add("Local")

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                items(filterOptions) { filter ->
                    val isSelected = selectedFilter == filter
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                if (isSelected) AccentOrange
                                else if (isDarkMode) Color.White.copy(alpha = 0.08f)
                                else Color.Black.copy(alpha = 0.05f)
                            )
                            .clickable { selectedFilter = filter }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when (filter) {
                                "All" -> "All (${everyItem.size})"
                                "YouTube" -> "YouTube Music (${youtubeUserPlaylists.size})"
                                "Online" -> "Online Playlists (${onlinePlaylists.size})"
                                "Local" -> "Local Playlists (${offlinePlaylists.size})"
                                else -> filter
                            },
                            color = if (isSelected) Color.White else textPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            // Create New Playlist Option Card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(AccentOrange.copy(alpha = 0.15f))
                    .clickable {
                        when (selectedFilter) {
                            "YouTube" -> showCreateDialogType = "youtube"
                            "Online" -> showCreateDialogType = "online"
                            "Local" -> showCreateDialogType = "local"
                            else -> showCreateChoiceDialog = true
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(AccentOrange),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Create New Playlist",
                        color = textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when (selectedFilter) {
                            "YouTube" -> "Create on YouTube Music"
                            "Online" -> "Create Online Playlist"
                            "Local" -> "Create Local Device Playlist"
                            else -> "YouTube, Online, or Device playlist"
                        },
                        color = textSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (pinnedKeys == null) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = AccentOrange)
                }
            } else if (allItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = null,
                            tint = textSecondary,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (selectedFilter == "YouTube" && !isYouTubeLoggedIn) "Sign in to YouTube Music to view your playlists"
                            else if (searchText.isNotBlank()) "No playlists match your search"
                            else "No playlists found in this category",
                            color = textSecondary,
                            fontSize = 14.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(allItems, key = { it.key }) { item ->
                        LaunchedEffect(item.key) { loadSaved(item) }
                        PlaylistChoiceRow(
                            item = item,
                            checked = changes[item.key] ?: saved[item.key] ?: false,
                            enabled = item.key in saved || item.key in changes,
                            onCheckedChange = { changes[item.key] = it },
                            viewModel = viewModel,
                            cardBg = cardBg,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = { saveChanges() },
                enabled = pinnedKeys != null,
                colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.White),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text("Done", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PlaylistChoiceRow(
    item: PlaylistItemWrapper,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    viewModel: PlayerViewModel,
    cardBg: Color,
    textPrimary: Color,
    textSecondary: Color
) {
    val tracksFlow = remember(item.key) {
        when (item) {
            is PlaylistItemWrapper.YouTube -> flowOf(emptyList())
            is PlaylistItemWrapper.CustomOnline -> viewModel.getOnlinePlaylistTracks(item.playlist.id)
            is PlaylistItemWrapper.Local -> viewModel.getPlaylistTracks(item.playlist.id)
        }
    }
    val tracks by tracksFlow.collectAsState(initial = emptyList())
    val songCount = if (tracks.size == 1) "1 song" else "${tracks.size} songs"
    val (badge, badgeColor, subtitle) = when (item) {
        is PlaylistItemWrapper.YouTube ->
            Triple("YouTube", YouTubeRed, item.playlist.subtitle.ifBlank { "YouTube Music Playlist" })
        is PlaylistItemWrapper.CustomOnline ->
            Triple("Online", PurpleGradient.first(), item.playlist.description?.takeIf { it.isNotBlank() } ?: songCount)
        is PlaylistItemWrapper.Local -> Triple("Local", LocalGreen, songCount)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cardBg)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (item is PlaylistItemWrapper.YouTube && !item.playlist.artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = item.playlist.artworkUrl,
                contentDescription = null,
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
            )
        } else {
            PlaylistCollageArt(
                tracks = tracks,
                modifier = Modifier.size(44.dp),
                cornerRadius = 10.dp,
                fallbackGradient = when (item) {
                    is PlaylistItemWrapper.YouTube -> listOf(YouTubeRed, Color(0xFFCC0000))
                    is PlaylistItemWrapper.CustomOnline -> PurpleGradient
                    is PlaylistItemWrapper.Local -> listOf(LocalGreen, Color(0xFF1B8A38))
                }
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = item.name,
                    color = textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = badge,
                    color = badgeColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(badgeColor.copy(alpha = 0.15f))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            Text(
                text = subtitle,
                color = textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = CheckboxDefaults.colors(
                checkedColor = AccentOrange,
                uncheckedColor = textSecondary,
                checkmarkColor = Color.White
            )
        )
    }
}

@Composable
fun CreatePlaylistChoiceDialog(
    isYouTubeLoggedIn: Boolean,
    isDarkMode: Boolean = true,
    onSelectType: (type: String) -> Unit, // "youtube", "online", "local"
    onDismiss: () -> Unit
) {
    val isPureBlack = com.akshay.musicplayer.ui.theme.LocalIsPureBlack.current
    val sheetBg = if (isDarkMode) (if (isPureBlack) Color(0xFF0D0D0D) else Color(0xFF1A1A2E)) else Color(0xFFFFFFFF)
    val textPrimary = if (isDarkMode) Color.White else Color(0xFF1D1D1F)
    val textSecondary = if (isDarkMode) Color.White.copy(alpha = 0.5f) else Color(0xFF6E6E73)
    val cardBg = if (isDarkMode) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.04f)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = sheetBg,
        title = {
            Text(
                text = "Create New Playlist",
                color = textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isYouTubeLoggedIn) {
                    Surface(
                        onClick = { onSelectType("youtube") },
                        shape = RoundedCornerShape(12.dp),
                        color = cardBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.CloudQueue, contentDescription = null, tint = YouTubeRed)
                            Column {
                                Text("YouTube Music Playlist", color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("Syncs with your YouTube account", color = textSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                }

                Surface(
                    onClick = { onSelectType("online") },
                    shape = RoundedCornerShape(12.dp),
                    color = cardBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.Stream, contentDescription = null, tint = AccentOrange)
                        Column {
                            Text("Custom Online Playlist", color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("Online streaming playlist with cloud backup", color = textSecondary, fontSize = 11.sp)
                        }
                    }
                }

                Surface(
                    onClick = { onSelectType("local") },
                    shape = RoundedCornerShape(12.dp),
                    color = cardBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.LibraryMusic, contentDescription = null, tint = Color(0xFF34C759))
                        Column {
                            Text("Device Local Playlist", color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("Stored locally on your phone", color = textSecondary, fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = textSecondary)
            }
        }
    )
}

