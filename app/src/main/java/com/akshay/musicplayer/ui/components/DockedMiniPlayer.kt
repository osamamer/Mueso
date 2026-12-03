@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.akshay.musicplayer.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.akshay.musicplayer.domain.models.ActiveAudioFormat
import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.ui.state.PlaybackState
import com.akshay.musicplayer.ui.theme.LocalAccentColor
import com.akshay.musicplayer.ui.theme.LocalIsPureBlack

@Composable
fun DockedMiniPlayer(
    track: TrackEntity?,
    playbackState: PlaybackState,
    audioFormat: ActiveAudioFormat? = null,
    isDarkMode: Boolean = true,
    onExpandClick: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit = {},
    onNextClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (track == null) return

    val configuration = LocalConfiguration.current
    val isWide = configuration.screenWidthDp >= 360 &&
        configuration.screenWidthDp > configuration.screenHeightDp
    val skipButtonSize = if (isWide) 48.dp else 34.dp
    val playButtonSize = if (isWide) 52.dp else 38.dp
    val context = LocalContext.current
    val accent = LocalAccentColor.current
    val isPureBlack = LocalIsPureBlack.current
    val bgColor = if (isPureBlack) Color(0xFF101012) else if (isDarkMode) Color(0xFF1E1E24) else Color(0xFFFFFFFF)
    val textPrimary = if (isDarkMode) Color.White else Color(0xFF111115)
    val textSecondary = if (isDarkMode) Color.White.copy(alpha = 0.6f) else Color(0xFF707078)
    val borderColor = if (isDarkMode) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)
    val shadowColor = if (isDarkMode) Color.Black.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.12f)

    val progress = if (playbackState.durationMs > 0) {
        (playbackState.currentPositionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val miniPlayerShape = RoundedCornerShape(22.dp)
    val swipeOffset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val latestExpand by rememberUpdatedState(onExpandClick)
    val latestNext by rememberUpdatedState(onNextClick)
    val latestPrevious by rememberUpdatedState(onPreviousClick)
    val boxModifier = modifier
        .widthIn(max = 760.dp)
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 4.dp)
        .shadow(
            elevation = 10.dp,
            shape = miniPlayerShape,
            ambientColor = shadowColor,
            spotColor = shadowColor
        )
        .border(1.dp, borderColor, miniPlayerShape)
        .clip(miniPlayerShape)
        .background(bgColor)
        // Spotify-style: swipe up to open the player, swipe sideways to change track
        .pointerInput(Unit) {
            var expanded = false
            detectVerticalDragGestures(
                onDragStart = { expanded = false },
                onVerticalDrag = { change, dy ->
                    if (dy < -10f && !expanded) {
                        expanded = true
                        change.consume()
                        latestExpand()
                    }
                }
            )
        }
        .swipeToSkip(
            offsetX = swipeOffset,
            onNext = { latestNext() },
            onPrevious = { latestPrevious() },
            thresholdFraction = 0.22f,
            scope = scope
        )
        .clickable(onClick = onExpandClick)

    Box(
        modifier = boxModifier
    ) {
        Column(
            modifier = Modifier.graphicsLayer {
                translationX = swipeOffset.value
                alpha = 1f - (kotlin.math.abs(swipeOffset.value) / size.width.coerceAtLeast(1f)).coerceIn(0f, 0.8f)
            }
        ) {
            // Tiny progress indicator line on top
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp),
                color = accent,
                trackColor = accent.copy(alpha = 0.12f),
                strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Artwork thumbnail
                val miniArtUri = remember(track.id, track.artworkUrl, track.albumId, track.filePath) {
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
                    artworkUrl = miniArtUri,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    thumbnailQuality = "Medium (480p)",
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isDarkMode) Color.DarkGray else Color.LightGray)
                )

                Spacer(modifier = Modifier.width(12.dp))

                // Track Title, Artist, and Mini Quality Badge
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = track.title,
                        color = textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee()
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = track.artist,
                            color = textSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false)
                        )

                        // Quality badge
                        if (audioFormat != null) {
                            val badgeColor = when {
                                audioFormat.isHiRes -> Color(0xFFFFB300)
                                audioFormat.isLossless -> Color(0xFF00E5FF)
                                else -> accent
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(badgeColor.copy(alpha = 0.15f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = if (audioFormat.isLossless) "FLAC" else "HQ",
                                    color = badgeColor,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Playback Control Buttons (Previous, Play/Pause, Next)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    IconButton(
                        onClick = onPreviousClick,
                        modifier = Modifier.size(skipButtonSize)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = "Restart or previous song",
                            tint = textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = onPlayPauseClick,
                        modifier = Modifier
                            .size(playButtonSize)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.15f))
                    ) {
                        if (playbackState.isBuffering && playbackState.isPlaying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = accent,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                tint = accent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onNextClick,
                        modifier = Modifier.size(skipButtonSize)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = "Next",
                            tint = textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}
