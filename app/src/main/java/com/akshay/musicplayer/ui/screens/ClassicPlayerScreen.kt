@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.akshay.musicplayer.ui.screens

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import com.akshay.musicplayer.ui.components.PlayerLyricsCard
import com.akshay.musicplayer.ui.components.UpNextCard
import com.akshay.musicplayer.ui.components.swipeToSkip
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.AvTimer
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.ui.components.AddToPlaylistBottomSheet
import com.akshay.musicplayer.ui.components.AudioQualityCapsule
import com.akshay.musicplayer.ui.components.ClassicFullScreenLyricsView
import com.akshay.musicplayer.ui.components.EqualizerBottomSheet
import com.akshay.musicplayer.ui.components.QueueBottomSheet
import com.akshay.musicplayer.ui.components.SignalPathDialog
import com.akshay.musicplayer.ui.components.SleepTimerBottomSheet
import com.akshay.musicplayer.ui.components.SmartArtworkImage
import com.akshay.musicplayer.ui.components.TrackMenuBottomSheet
import com.akshay.musicplayer.ui.state.PlaybackState
import com.akshay.musicplayer.ui.theme.LocalAccentColor
import com.akshay.musicplayer.ui.theme.LocalAccentGradient
import com.akshay.musicplayer.ui.theme.LocalIsPureBlack
import com.akshay.musicplayer.ui.viewmodel.PlayerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClassicPlayerScreen(
    track: TrackEntity,
    viewModel: PlayerViewModel,
    onCollapseClick: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateAway: () -> Unit = onCollapseClick
) {
    var isLyricsVisible by remember { mutableStateOf(false) }

    BackHandler(enabled = isLyricsVisible) {
        isLyricsVisible = false
    }
    BackHandler(enabled = !isLyricsVisible, onBack = onCollapseClick)

    val context = LocalContext.current
    val accent = LocalAccentColor.current
    val accentGradient = LocalAccentGradient.current
    val isDarkMode by viewModel.isDarkMode.collectAsState()
    val isPureBlack = LocalIsPureBlack.current
    val bgColor = if (isPureBlack) Color(0xFF000000) else if (isDarkMode) Color(0xFF101018) else Color(0xFFF7F7FA)
    val textPrimary = if (isDarkMode) Color.White else Color(0xFF111115)
    val textSecondary = if (isDarkMode) Color.White.copy(alpha = 0.6f) else Color(0xFF707078)

    val playbackState by viewModel.playbackState.collectAsState()
    val activeAudioFormat by viewModel.activeAudioFormat.collectAsState()
    val isClarityActive by viewModel.isStudioMasterClarityEnabled.collectAsState()
    val isBitPerfectActive by viewModel.isBitPerfectEnabled.collectAsState()
    val isEqActive by viewModel.audioEffectsController.isEnabled.collectAsState()

    val isShuffleEnabled by viewModel.isShuffleModeEnabled.collectAsState()
    val repeatMode by viewModel.repeatMode.collectAsState()
    val enableLyrics by viewModel.enableLyrics.collectAsState()
    val lyricsFetchStatusMap by viewModel.lyricsFetchStatus.collectAsState()
    val trackLyricsStatus = lyricsFetchStatusMap[track.id] ?: com.akshay.musicplayer.ui.viewmodel.LyricsFetchStatus.IDLE
    val lyricsOffsetMs by viewModel.lyricsOffsetMs.collectAsState()

    val downloadStates by viewModel.downloadStates.collectAsState()
    val trackDlState = downloadStates[track.id]
    val isDownloading = trackDlState?.isDownloading == true
    val isDownloaded = trackDlState?.isDownloaded == true
    val downloadProgress = trackDlState?.progress ?: 0f

    val activeQueue by viewModel.activeQueue.collectAsState()
    val isPlaylistContext by viewModel.isPlaylistContext.collectAsState()
    val playlistTrackCount by viewModel.playlistTrackCount.collectAsState()
    val activePlaylistInfo by viewModel.currentPlayingPlaylist.collectAsState()

    var showTrackMenuSheet by remember { mutableStateOf(false) }
    var showSignalPathDialog by remember { mutableStateOf(false) }
    var showEqualizerSheet by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showAddToPlaylistSheet by remember { mutableStateOf(false) }

    // Seekbar state
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragSliderValue by remember { mutableFloatStateOf(0f) }

    val currentPosMs = if (isDraggingSlider) dragSliderValue.toLong() else playbackState.currentPositionMs
    val durationMs = playbackState.durationMs.coerceAtLeast(1L)

    // Scrollable page: player on top, lyrics + queue below (Spotify style).
    val pageScrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val collapseThresholdPx = with(density) { 90.dp.toPx() }
    val latestCollapse by rememberUpdatedState(onCollapseClick)
    val pullDownToCollapse = remember(collapseThresholdPx) {
        object : NestedScrollConnection {
            var pulled = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    // Already at the top and still dragging down → collapse the player
                    pulled += available.y
                    if (pulled > collapseThresholdPx) {
                        pulled = 0f
                        latestCollapse()
                    }
                    return Offset(0f, available.y)
                }
                if (consumed.y != 0f || available.y < 0f) pulled = 0f
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                pulled = 0f
                return Velocity.Zero
            }
        }
    }
    val artSwipeOffset = remember { Animatable(0f) }

    // Upcoming tracks for the "Next in queue" card
    val currentQueueIndex = activeQueue.indexOfFirst { it.id == playbackState.currentTrackId }
    val upcomingTracks = remember(activeQueue, currentQueueIndex) {
        if (currentQueueIndex < 0) emptyList()
        else activeQueue.withIndex()
            .drop(currentQueueIndex + 1)
            .take(4)
            .map { it.index to it.value }
    }

    val albumArtUri = remember(track.id, track.artworkUrl, track.albumId, track.filePath) {
        when {
            !track.artworkUrl.isNullOrBlank() -> track.artworkUrl
            track.id > 0L && !track.filePath.startsWith("online:") && !track.filePath.startsWith("http") ->
                "content://media/external/audio/media/${track.id}"
            track.filePath.isNotBlank() && !track.filePath.startsWith("online:") -> track.filePath
            track.albumId > 0L -> "content://media/external/audio/albumart/${track.albumId}"
            else -> null
        }
    }

    val quickActions: @Composable (Boolean) -> Unit = { includeQueue ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { isLyricsVisible = !isLyricsVisible }
            ) {
                Icon(
                    imageVector = Icons.Default.Lyrics,
                    contentDescription = "Lyrics",
                    tint = if (isLyricsVisible) accent else textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(onClick = { showSleepTimerSheet = true }) {
                Icon(
                    imageVector = Icons.Default.AvTimer,
                    contentDescription = "Sleep Timer",
                    tint = textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }

            if (includeQueue) {
                IconButton(onClick = { showQueueSheet = true }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = "Queue",
                        tint = textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            IconButton(
                onClick = {
                    if (isDownloading) {
                        viewModel.cancelDownload(track.id)
                    } else if (!isDownloaded) {
                        viewModel.downloadOnlineTrack(context, track)
                    }
                }
            ) {
                when {
                    isDownloading -> {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(22.dp)
                        ) {
                            CircularProgressIndicator(
                                progress = { if (downloadProgress > 0f) downloadProgress else 0.5f },
                                modifier = Modifier.size(20.dp),
                                color = accent,
                                strokeWidth = 2.dp
                            )
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Cancel Download",
                                tint = accent,
                                modifier = Modifier.size(10.dp)
                            )
                        }
                    }
                    isDownloaded -> {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Downloaded",
                            tint = Color(0xFF4CAF50),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Download Song",
                            tint = textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            IconButton(onClick = { showAddToPlaylistSheet = true }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                    contentDescription = "Add to Playlist",
                    tint = textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { /* Intercept and consume unhandled taps so they never leak through */ }
            )
    ) {
      BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (maxWidth >= 360.dp && maxWidth > maxHeight) {
            WidePlayerContent(
                track = track,
                artworkUri = albumArtUri,
                playbackState = playbackState,
                viewModel = viewModel,
                onCollapse = onCollapseClick,
                onOpenQueue = { showQueueSheet = true },
                onOpenMenu = { showTrackMenuSheet = true },
                quickActions = { quickActions(false) },
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            )
        } else {
        val viewportHeight = maxHeight
        val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // How much of the lyrics card peeks above the bottom edge, hinting "scroll for more"
        val peekHeight = if (enableLyrics) 46.dp else 0.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(pullDownToCollapse)
                .verticalScroll(pageScrollState)
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height((viewportHeight - peekHeight - navBarBottom).coerceAtLeast(360.dp))
                .statusBarsPadding()
                .padding(horizontal = 24.dp)
        ) {
            // ─── 1. Top Navigation Bar ───
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCollapseClick) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Collapse",
                        tint = textPrimary,
                        modifier = Modifier.size(30.dp)
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "NOW PLAYING",
                        color = textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp
                    )
                    Text(
                        text = track.album.ifBlank { "Nuclear Master" },
                        color = textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = { showTrackMenuSheet = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Track Menu",
                        tint = textPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // ─── 2. Center: Square Album Artwork ───
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                val artCorner = 20.dp
                SmartArtworkImage(
                    artworkUrl = albumArtUri,
                    contentDescription = "Album Artwork",
                    contentScale = ContentScale.Crop,
                    thumbnailQuality = "Highest (1080p Maxres)",
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            translationX = artSwipeOffset.value
                            alpha = 1f - (kotlin.math.abs(artSwipeOffset.value) / (size.width.coerceAtLeast(1f) * 1.4f)).coerceIn(0f, 0.7f)
                        }
                        .swipeToSkip(
                            offsetX = artSwipeOffset,
                            onNext = { viewModel.playNextTrack() },
                            onPrevious = { viewModel.playPreviousTrack() },
                            scope = coroutineScope
                        )
                        .shadow(20.dp, RoundedCornerShape(artCorner), ambientColor = accent.copy(alpha = 0.25f), spotColor = accent.copy(alpha = 0.35f))
                        .clip(RoundedCornerShape(artCorner))
                        .background(if (isDarkMode) Color(0xFF1E1E28) else Color.LightGray)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { isLyricsVisible = !isLyricsVisible }
                        )
                )
            }

            // ─── 3. Bottom Controls Container ───
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Song Info Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee()
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = track.artist,
                            color = textSecondary,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    viewModel.openArtistByName(track.artist)
                                    onCollapseClick()
                                }
                                .padding(vertical = 2.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    AudioQualityCapsule(
                        audioFormat = activeAudioFormat,
                        onClick = { showSignalPathDialog = true }
                    )
                }

                // Seekbar & Timestamps
                Column {
                    val sliderColors = SliderDefaults.colors(
                        thumbColor = accent,
                        activeTrackColor = accent,
                        inactiveTrackColor = if (isDarkMode) Color.White.copy(alpha = 0.15f) else Color.Black.copy(alpha = 0.12f)
                    )
                    Slider(
                        value = currentPosMs.toFloat(),
                        onValueChange = {
                            isDraggingSlider = true
                            dragSliderValue = it
                        },
                        onValueChangeFinished = {
                            isDraggingSlider = false
                            viewModel.seekTo(dragSliderValue.toLong())
                        },
                        valueRange = 0f..durationMs.toFloat(),
                        colors = sliderColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatTime(currentPosMs),
                            color = textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = formatTime(durationMs),
                            color = textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Main Playback Controls: Shuffle, Prev, Play/Pause, Next, Repeat
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    com.akshay.musicplayer.ui.components.PlayerModeToggle(
                        icon = Icons.Default.Shuffle,
                        label = if (isShuffleEnabled) "Shuffle on" else "Shuffle off",
                        active = isShuffleEnabled,
                        activeTint = accent,
                        inactiveTint = textSecondary,
                        onClick = { viewModel.toggleShuffleMode() }
                    )

                    IconButton(onClick = { viewModel.playPreviousTrack() }) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = "Restart or previous song",
                            tint = textPrimary,
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    // Large Hero Play/Pause Button
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .shadow(8.dp, CircleShape, spotColor = accent.copy(alpha = 0.55f))
                            .clip(CircleShape)
                            .background(accentGradient),
                        contentAlignment = Alignment.Center
                    ) {
                        IconButton(
                            onClick = { viewModel.togglePlayPause() },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (playbackState.isBuffering && playbackState.isPlaying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(32.dp),
                                    color = Color.White,
                                    strokeWidth = 3.dp
                                )
                            } else {
                                Icon(
                                    imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                    tint = Color.White,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                    }

                    IconButton(onClick = { viewModel.playNextTrack() }) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = "Next",
                            tint = textPrimary,
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    val isRepeatOne = repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE
                    val isRepeatAll = repeatMode == androidx.media3.common.Player.REPEAT_MODE_ALL
                    com.akshay.musicplayer.ui.components.PlayerModeToggle(
                        icon = if (isRepeatOne) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        label = when {
                            isRepeatOne -> "Repeat one"
                            isRepeatAll -> "Repeat all"
                            else -> "Repeat off"
                        },
                        active = isRepeatOne || isRepeatAll,
                        activeTint = accent,
                        inactiveTint = textSecondary,
                        onClick = { viewModel.cycleRepeatMode(context) }
                    )
                }

                quickActions(true)
            }
        }

        // ─── Below the fold: Lyrics card + Next in queue (scroll down to reveal) ───
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (enableLyrics) {
                PlayerLyricsCard(
                    track = track,
                    positionMs = playbackState.currentPositionMs,
                    lyricsOffsetMs = lyricsOffsetMs,
                    status = trackLyricsStatus,
                    accent = accent,
                    isDarkMode = isDarkMode,
                    onExpand = { isLyricsVisible = true }
                )
            }

            UpNextCard(
                upcoming = upcomingTracks,
                isDarkMode = isDarkMode,
                onTrackClick = { index -> viewModel.requestPlayTrackAtIndex(index) },
                onOpenQueue = { showQueueSheet = true }
            )

            Spacer(modifier = Modifier.height(navBarBottom + 24.dp))
        }
        }

        // Back to the top whenever the song changes, like Spotify
        LaunchedEffect(track.id) {
            if (pageScrollState.value > 0) pageScrollState.animateScrollTo(0)
        }
        }
      }

        // ─── Full-Screen Synced Lyrics Overlay ───
        androidx.compose.animation.AnimatedVisibility(
            visible = isLyricsVisible,
            enter = androidx.compose.animation.slideInVertically(
                initialOffsetY = { it },
                animationSpec = androidx.compose.animation.core.tween(300)
            ) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(250)),
            exit = androidx.compose.animation.slideOutVertically(
                targetOffsetY = { it },
                animationSpec = androidx.compose.animation.core.tween(250)
            ) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)),
            modifier = Modifier.fillMaxSize()
        ) {
            ClassicFullScreenLyricsView(
                track = track,
                playbackState = playbackState,
                viewModel = viewModel,
                onClose = { isLyricsVisible = false }
            )
        }
    }

    // Sheets & Dialogs
    if (showTrackMenuSheet) {
        TrackMenuBottomSheet(
            track = track,
            isDarkMode = isDarkMode,
            activePlaylistInfo = activePlaylistInfo,
            isPlaylistContext = isPlaylistContext,
            onGoToArtist = {
                viewModel.openArtistByName(track.artist)
                onNavigateAway()
            },
            onGoToAlbum = {
                viewModel.openAlbumForCurrentTrack(track, onNavigateAway)
            },
            onShowSignalPath = { showSignalPathDialog = true },
            onShowEqualizer = { showEqualizerSheet = true },
            onAddToPlaylist = { showAddToPlaylistSheet = true },
            onChooseVersion = { viewModel.openVersionPicker(track) },
            onDismiss = { showTrackMenuSheet = false }
        )
    }

    if (showEqualizerSheet) {
        EqualizerBottomSheet(
            effectsController = viewModel.audioEffectsController,
            isDarkMode = isDarkMode,
            onDismiss = { showEqualizerSheet = false }
        )
    }

    if (showSignalPathDialog) {
        SignalPathDialog(
            audioFormat = activeAudioFormat,
            track = track,
            playbackState = playbackState,
            isEqualizerActive = isEqActive && !isBitPerfectActive,
            isClarityActive = isClarityActive,
            isBitPerfectActive = isBitPerfectActive,
            onOpenEqualizer = { showEqualizerSheet = true },
            onDismiss = { showSignalPathDialog = false }
        )
    }

    if (showQueueSheet) {
        QueueBottomSheet(
            tracks = activeQueue,
            currentTrackId = playbackState.currentTrackId,
            isPlaylistContext = isPlaylistContext,
            playlistTrackCount = playlistTrackCount,
            isDarkMode = isDarkMode,
            onTrackClick = { index ->
                viewModel.requestPlayTrackAtIndex(index)
                showQueueSheet = false
            },
            onMove = { from, to -> viewModel.moveInQueue(from, to) },
            onRemove = { globalIndex, track -> viewModel.removeFromQueue(track.id, globalIndex) },
            onClearQueue = { viewModel.clearUpcomingQueue() },
            onDismiss = { showQueueSheet = false }
        )
    }

    if (showSleepTimerSheet) {
        val activeSleepMode by viewModel.activeSleepMode.collectAsState()
        val sleepTimerMinutesLeft by viewModel.sleepTimerMinutesLeft.collectAsState()
        val sleepAfterSongId by viewModel.sleepAfterSongId.collectAsState()
        SleepTimerBottomSheet(
            tracks = activeQueue,
            currentTrackId = playbackState.currentTrackId,
            isPlaylistContext = isPlaylistContext,
            activeSleepMode = activeSleepMode,
            activeTimerMinutes = sleepTimerMinutesLeft,
            activeSleepSongId = sleepAfterSongId,
            isDarkMode = isDarkMode,
            onSetTimer = {
                viewModel.setSleepTimer(it)
                showSleepTimerSheet = false
            },
            onSetAfterSong = {
                viewModel.setSleepAfterSong(it)
                showSleepTimerSheet = false
            },
            onSetEndOfPlaylist = {
                viewModel.setSleepEndOfPlaylist()
                showSleepTimerSheet = false
            },
            onCancelTimer = {
                viewModel.clearSleepTimer()
                showSleepTimerSheet = false
            },
            onDismiss = { showSleepTimerSheet = false }
        )
    }

    if (showAddToPlaylistSheet) {
        AddToPlaylistBottomSheet(
            track = track,
            viewModel = viewModel,
            isDarkMode = isDarkMode,
            onDismiss = { showAddToPlaylistSheet = false }
        )
    }
}

internal fun formatTime(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(java.util.Locale.US, "%d:%02d", minutes, seconds)
}
