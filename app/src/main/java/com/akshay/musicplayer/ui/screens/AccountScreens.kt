package com.akshay.musicplayer.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.akshay.musicplayer.data.account.AccountRepository
import com.akshay.musicplayer.data.account.SyncException
import com.akshay.musicplayer.data.account.SyncStatus
import com.akshay.musicplayer.data.account.SyncText
import com.akshay.musicplayer.data.account.TasteArtist
import com.akshay.musicplayer.data.account.objects
import com.akshay.musicplayer.data.account.strings
import com.akshay.musicplayer.data.account.toTrack
import com.akshay.musicplayer.data.account.trackJson
import com.akshay.musicplayer.data.db.PlayEntity
import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.ui.theme.LocalAccentColor
import com.akshay.musicplayer.ui.theme.LocalIsPureBlack
import com.akshay.musicplayer.ui.viewmodel.PlayerViewModel
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class AccountPage { ACCOUNT, TASTE, HISTORY, FAVORITES }

private class AccountColors(val background: Color, val card: Color, val text: Color, val subtle: Color, val accent: Color)

@Composable
private fun accountColors(viewModel: PlayerViewModel): AccountColors {
    val isDark by viewModel.isDarkMode.collectAsState()
    return AccountColors(
        background = when {
            LocalIsPureBlack.current -> Color.Black
            isDark -> MaterialTheme.colorScheme.background
            else -> Color.White
        },
        card = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f),
        text = if (isDark) Color.White else Color(0xFF111115),
        subtle = if (isDark) Color.White.copy(alpha = 0.6f) else Color(0xFF6E6E73),
        accent = LocalAccentColor.current
    )
}

private fun describe(error: Exception): String = describe((error as? SyncException)?.code, error.message)

private fun describe(code: String?, message: String?): String = when (code) {
    "unreachable" -> "Can't reach the sync server. Check the address, and that the phone is on the same network."
    "not_sync_server" -> "This address isn't a Nuclear sync server."
    "invalid_credentials" -> "Wrong username or password."
    "invalid_invite" -> "This invite code is not valid or has expired."
    "username_taken" -> "This username is taken."
    "too_many_attempts" -> "Too many attempts. Try again in 15 minutes."
    "signed_out" -> "This phone was signed out."
    "invalid_request" -> "Check what you entered. Usernames can't contain spaces, and passwords need at least 8 characters."
    else -> "Something went wrong: ${message.orEmpty()}"
}

private fun timeAgo(millis: Long): String =
    DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
fun AccountScreens(
    page: AccountPage,
    viewModel: PlayerViewModel,
    onOpenPage: (AccountPage) -> Unit,
    onOpenArtist: (String) -> Unit,
    onBack: () -> Unit
) {
    val repository = AccountRepository.get(LocalContext.current)
    val colors = accountColors(viewModel)
    val session by repository.session.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .clickable(enabled = false) {}
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.text)
            }
            Text(
                text = when (page) {
                    AccountPage.ACCOUNT -> session?.username ?: "Nuclear account"
                    AccountPage.TASTE -> "Your taste"
                    AccountPage.HISTORY -> "History"
                    AccountPage.FAVORITES -> "Favorites"
                },
                color = colors.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }
        when (page) {
            AccountPage.ACCOUNT -> if (session == null) SignInPage(repository, colors) else AccountOverview(repository, colors, onOpenPage)
            AccountPage.TASTE -> TastePage(repository, colors)
            AccountPage.HISTORY -> HistoryPage(repository, viewModel, colors)
            AccountPage.FAVORITES -> FavoritesPage(repository, viewModel, colors, onOpenArtist)
        }
    }
}

@Composable
private fun AccountField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    hint: String? = null,
    isPassword: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        singleLine = true,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = if (isPassword) KeyboardType.Password else keyboardType
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun AccountChip(label: String, selected: Boolean, colors: AccountColors, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            labelColor = colors.text,
            selectedContainerColor = colors.accent,
            selectedLabelColor = Color.White
        )
    )
}

@Composable
private fun SignInPage(repository: AccountRepository, colors: AccountColors) {
    val scope = rememberCoroutineScope()
    var isNew by rememberSaveable { mutableStateOf(false) }
    var server by rememberSaveable { mutableStateOf(repository.savedServerUrl) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var inviteCode by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Keep your history, playlists, favorites and taste the same on this phone and on your computer.",
            color = colors.subtle,
            fontSize = 14.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AccountChip("Sign in", !isNew, colors) { isNew = false; error = null }
            AccountChip("Create account", isNew, colors) { isNew = true; error = null }
        }
        AccountField(
            "Sync server",
            server,
            { server = it },
            hint = "On your computer, Nuclear shows this address under Account, like http://192.168.1.10:4780",
            keyboardType = KeyboardType.Uri
        )
        AccountField("Username", username, { username = it })
        AccountField("Password", password, { password = it }, hint = if (isNew) "At least 8 characters" else null, isPassword = true)
        if (isNew) AccountField("Invite code", inviteCode, { inviteCode = it })
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 14.sp) }
        Button(
            enabled = !isWorking && server.isNotBlank() && username.isNotBlank() && password.isNotBlank() && (!isNew || inviteCode.isNotBlank()),
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = Color.White),
            onClick = {
                isWorking = true
                error = null
                scope.launch {
                    try {
                        repository.signIn(server, username, password, inviteCode.takeIf { isNew })
                    } catch (e: Exception) {
                        error = describe(e)
                    } finally {
                        isWorking = false
                    }
                }
            }
        ) {
            Text(if (isWorking) "One moment…" else if (isNew) "Create account" else "Sign in")
        }
    }
}

@Composable
private fun AccountOverview(repository: AccountRepository, colors: AccountColors, onOpenPage: (AccountPage) -> Unit) {
    val scope = rememberCoroutineScope()
    val session by repository.session.collectAsState()
    val lastSyncedAt by repository.lastSyncedAt.collectAsState()
    var details by remember { mutableStateOf<JSONObject?>(null) }
    var reload by remember { mutableStateOf(0) }
    var server by remember(session?.serverUrl) { mutableStateOf(session?.serverUrl.orEmpty()) }
    var serverError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(lastSyncedAt, reload, session) {
        details = runCatching { repository.accountDetails() }.getOrNull() ?: details
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { SyncCard(repository, colors, lastSyncedAt) }
        item {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.card)
            ) {
                LinkRow("Your taste", "See what it's based on and adjust it", colors) { onOpenPage(AccountPage.TASTE) }
                LinkRow("History", "Everything you played, on every device", colors) { onOpenPage(AccountPage.HISTORY) }
                LinkRow("Favorites", "Songs, albums and artists", colors) { onOpenPage(AccountPage.FAVORITES) }
            }
        }
        details?.let { account ->
            item { SectionTitle("Devices", colors) }
            items(account.getJSONArray("devices").objects(), key = { it.getString("id") }) { device ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (device.getString("platform") == "mobile") Icons.Default.PhoneAndroid else Icons.Default.Computer,
                        contentDescription = null,
                        tint = colors.subtle
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(device.getString("name"), color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (device.getBoolean("isCurrent")) "This phone" else "Last seen ${timeAgo(device.getLong("lastSeenAt"))}",
                            color = colors.subtle,
                            fontSize = 12.sp
                        )
                    }
                    if (!device.getBoolean("isCurrent")) {
                        TextButton(onClick = {
                            scope.launch {
                                runCatching { repository.removeDevice(device.getString("id")) }
                                reload++
                            }
                        }) { Text("Sign out", color = colors.accent) }
                    }
                }
            }
        }
        item { SectionTitle("Sync server", colors) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AccountField("Address", server, { server = it }, hint = "Change this if your computer gets a new address", keyboardType = KeyboardType.Uri)
                serverError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                if (server.isNotBlank() && server != session?.serverUrl) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            serverError = try {
                                repository.changeServer(server)
                                null
                            } catch (e: Exception) {
                                describe(e)
                            }
                        }
                    }) { Text("Save address") }
                }
            }
        }
        item {
            Column {
                OutlinedButton(onClick = { scope.launch { repository.signOut() } }) { Text("Sign out") }
                Text("Your music and history stay on this phone.", color = colors.subtle, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SyncCard(repository: AccountRepository, colors: AccountColors, lastSyncedAt: Long) {
    val scope = rememberCoroutineScope()
    val status by repository.status.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        when (val current = status) {
            is SyncStatus.NeedsConfirmation -> {
                Text("Sync is paused", color = colors.text, fontWeight = FontWeight.Bold)
                Text(
                    "${current.count} ${collectionLabel(current.collection)} that are in your account are missing on this phone. Did you delete them?",
                    color = colors.subtle,
                    fontSize = 14.sp
                )
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = Color.White),
                    onClick = { scope.launch { repository.restoreMissing() } }
                ) { Text("No, bring them back") }
                TextButton(onClick = { scope.launch { repository.sync(confirmMassDelete = true) } }) {
                    Text("Yes, delete everywhere", color = MaterialTheme.colorScheme.error)
                }
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            current is SyncStatus.Syncing -> "Syncing…"
                            current is SyncStatus.Failed -> "Last sync failed"
                            lastSyncedAt > 0L -> "Synced ${timeAgo(lastSyncedAt)}"
                            else -> "Not synced yet"
                        },
                        color = colors.text,
                        fontWeight = FontWeight.Bold
                    )
                    if (current is SyncStatus.Failed) {
                        Text(describe(current.code, current.message), color = colors.subtle, fontSize = 13.sp)
                    }
                }
                TextButton(
                    enabled = current !is SyncStatus.Syncing,
                    onClick = { scope.launch { repository.sync() } }
                ) { Text("Sync now", color = colors.accent) }
            }
        }
    }
}

private fun collectionLabel(collection: String): String = when (collection) {
    "playlist" -> "playlists"
    "favoriteTrack" -> "favorite songs"
    "favoriteAlbum" -> "favorite albums"
    "favoriteArtist" -> "favorite artists"
    "block" -> "blacklist rules"
    "version" -> "chosen versions"
    else -> "taste choices"
}

@Composable
private fun SectionTitle(text: String, colors: AccountColors) {
    Text(text, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun LinkRow(title: String, subtitle: String, colors: AccountColors, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = colors.subtle, fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.subtle)
    }
}

@Composable
private fun TastePage(repository: AccountRepository, colors: AccountColors) {
    val scope = rememberCoroutineScope()
    val choices by repository.preferences.collectAsState(initial = emptyList())
    val lastSyncedAt by repository.lastSyncedAt.collectAsState()
    var artists by remember { mutableStateOf<List<TasteArtist>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showAll by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(lastSyncedAt) {
        try {
            artists = repository.taste()
            error = null
        } catch (e: Exception) {
            error = describe(e)
        }
    }
    val byArtist = choices.filter { it.title == null }.associate { SyncText.normalizeName(it.artist) to it.preference }
    val rejected = choices.filter { it.title != null }
    val shown = artists.orEmpty().filterIndexed { index, artist ->
        showAll || index < 25 || SyncText.normalizeName(artist.name) in byArtist
    }

    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text(
                "Learned from your plays, skips, playlists and favorites on every device. Adjust it to change your suggestions.",
                color = colors.subtle,
                fontSize = 14.sp
            )
        }
        error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 14.sp) } }
        if (artists?.isEmpty() == true) item { Text("Nothing here yet. Play a few songs and sync.", color = colors.text) }
        items(shown, key = { it.name }) { artist ->
            val selected = byArtist[SyncText.normalizeName(artist.name)]
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(artist.name, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(
                    progress = { artist.weight },
                    color = colors.accent,
                    trackColor = colors.card,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("more" to "More", "less" to "Less", "never" to "Never").forEach { (value, label) ->
                        AccountChip(label, selected == value, colors) {
                            scope.launch { repository.preferArtist(artist.name, value.takeIf { it != selected }) }
                        }
                    }
                }
            }
        }
        if (shown.size < artists.orEmpty().size) {
            item { OutlinedButton(onClick = { showAll = true }) { Text("Show all") } }
        }
        if (rejected.isNotEmpty()) {
            item { SectionTitle("Not interested", colors) }
            items(rejected, key = { it.id }) { choice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(choice.title.orEmpty(), color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(choice.artist, color = colors.subtle, fontSize = 12.sp)
                    }
                    TextButton(onClick = { scope.launch { repository.removePreference(choice.id) } }) { Text("Undo", color = colors.accent) }
                }
            }
        }
    }
}

private fun PlayEntity.toTrackEntity(): TrackEntity {
    val path = if (provider == "youtube" && providerId != null) "online:$providerId" else "online:$title $artist"
    return trackJson(title, artist, album, durationMs, artworkUrl, path).toTrack()
}

@Composable
private fun HistoryPage(repository: AccountRepository, viewModel: PlayerViewModel, colors: AccountColors) {
    val scope = rememberCoroutineScope()
    val plays by remember { repository.recentPlays() }.collectAsState(initial = null)
    val days = remember(plays) {
        plays.orEmpty().groupBy {
            DateUtils.formatDateTime(null, it.startedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY)
        }
    }
    if (plays?.isEmpty() == true) {
        EmptyPage("Nothing played yet", "Songs you play show up here.", colors)
        return
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 40.dp)) {
        days.forEach { (day, entries) ->
            item(key = day) {
                Text(
                    day,
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp)
                )
            }
            items(entries, key = { it.id }) { play ->
                SongRow(
                    title = play.title,
                    subtitle = "${play.artist} · ${DateUtils.formatDateTime(LocalContext.current, play.startedAt, DateUtils.FORMAT_SHOW_TIME)}" +
                        if (play.endReason == "skipped") " · Skipped" else "",
                    artworkUrl = play.artworkUrl,
                    colors = colors,
                    removeLabel = "Remove from history",
                    onRemove = { scope.launch { repository.deletePlay(play) } },
                    onClick = { viewModel.playOnlinePlaylist(listOf(play.toTrackEntity()), 0) }
                )
            }
        }
    }
}

@Composable
private fun FavoritesPage(
    repository: AccountRepository,
    viewModel: PlayerViewModel,
    colors: AccountColors,
    onOpenArtist: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val tracks by repository.favoriteTracks.collectAsState(initial = null)
    val albums by repository.favoriteAlbums.collectAsState(initial = emptyList())
    val artists by repository.favoriteArtists.collectAsState(initial = emptyList())

    if (tracks?.isEmpty() == true && albums.isEmpty() && artists.isEmpty()) {
        EmptyPage("No favorites yet", "Open a song's menu in the player and tap \"Add to favorites\".", colors)
        return
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 40.dp)) {
        val favorites = tracks.orEmpty()
        val songs = favorites.map { it.track }
        if (songs.isNotEmpty()) header("Songs", colors)
        itemsIndexed(favorites, key = { _, favorite -> "song-${favorite.id}" }) { index, favorite ->
            val track = favorite.track
            SongRow(
                title = track.title,
                subtitle = track.artist,
                artworkUrl = track.artworkUrl,
                colors = colors,
                removeLabel = "Remove from favorites",
                onRemove = { scope.launch { repository.removeFavorite(favorite) } },
                onClick = { viewModel.playOnlinePlaylist(songs, index) }
            )
        }
        if (artists.isNotEmpty()) header("Artists", colors)
        items(artists, key = { "artist-${it.id}" }) { artist ->
            SongRow(artist.title, "Artist", artist.artworkUrl, colors, "Remove from favorites", { scope.launch { repository.removeFavorite(artist) } }) {
                onOpenArtist(artist.title)
            }
        }
        if (albums.isNotEmpty()) header("Albums", colors)
        items(albums, key = { "album-${it.id}" }) { album ->
            SongRow(album.title, album.artist.ifBlank { "Album" }, album.artworkUrl, colors, "Remove from favorites", { scope.launch { repository.removeFavorite(album) } }) {
                onOpenArtist(album.artist.ifBlank { album.title })
            }
        }
    }
}

private fun LazyListScope.header(text: String, colors: AccountColors) {
    item(key = "header-$text") {
        Text(
            text,
            color = colors.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp)
        )
    }
}

@Composable
private fun EmptyPage(title: String, description: String, colors: AccountColors) {
    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(description, color = colors.subtle, fontSize = 14.sp)
    }
}

@Composable
private fun SongRow(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    colors: AccountColors,
    removeLabel: String,
    onRemove: () -> Unit,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Artwork(artworkUrl, colors.card, Modifier.size(46.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = colors.subtle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Close, contentDescription = removeLabel, tint = colors.subtle, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun Artwork(url: String?, placeholder: Color, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(placeholder)) {
        AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}
