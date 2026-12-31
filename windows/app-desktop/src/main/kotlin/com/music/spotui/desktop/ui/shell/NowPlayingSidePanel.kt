/*
 * Spotishit - an open music player framework.
 * Copyright (C) 2026 Spotishit contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spotishit and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spotishit is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 */

package com.music.spotui.desktop.ui.shell

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.spotify.SpotifyArtistOverview
import com.metrolist.spotify.models.SpotifyAlbum
import com.music.spotui.desktop.audio.karaoke.KaraokeMode
import com.music.spotui.desktop.audio.karaoke.KaraokeState
import com.music.spotui.desktop.domain.model.CoverShape
import com.music.spotui.desktop.domain.model.LookStyle
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.PlaybackSnapshot
import com.music.spotui.desktop.domain.model.QueueState
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.state.MusicVideoState
import com.music.spotui.desktop.state.VideoStatus
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.toDesktopTrack
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.theme.LocalSpotishitStyle
import com.music.spotui.desktop.theme.spotishitCardSurface
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyAddCircleButton
import com.music.spotui.desktop.ui.components.SpotifySlimSlider
import com.music.spotui.desktop.ui.components.formatCompactNumber
import com.music.spotui.desktop.ui.components.onRightClick
import com.music.spotui.desktop.ui.components.rememberArtworkColor
import com.music.spotui.desktop.ui.components.rememberArtworkPalette

enum class RightPanelMode {
    NOW_PLAYING,
    QUEUE,
}

@Composable
fun NowPlayingSidePanel(
    mode: RightPanelMode,
    currentTrack: Track?,
    activeSourceLabel: String,
    playbackSnapshot: StateFlow<PlaybackSnapshot>,
    isTrackLiked: Boolean,
    contextTitle: String,
    queue: QueueState,
    lyrics: LyricsDocument?,
    artistOverview: SpotifyArtistOverview?,
    albumDetails: SpotifyAlbum? = null,
    coverShape: CoverShape = CoverShape.ROUNDED,
    isPlaying: Boolean = false,
    karaokeState: KaraokeState = KaraokeState(),
    onToggleKaraoke: () -> Unit = {},
    onSetKaraokeVocalLevel: (Float) -> Unit = {},
    onToggleLike: (Track) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String) -> Unit = {},
    onPlayArtistTrack: (Track) -> Unit = {},
    onStartWaveForTrack: (Track) -> Unit = {},
    onStartWaveForArtist: (String, String) -> Unit = { _, _ -> },
    onShareTrack: (Track) -> Unit = {},
    onOpenMeaning: () -> Unit = {},
    onJumpToBestPart: (() -> Unit)? = null,
    onOpenNerdStats: () -> Unit = {},
    videoState: MusicVideoState = MusicVideoState(),
    videoFrameFlow: StateFlow<ImageBitmap?>? = null,
    onToggleVideo: () -> Unit = {},
    onExpandVideo: () -> Unit = {},
    onOpenCenterLyrics: () -> Unit,
    onJumpToQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onRemoveQueueItem: (Int) -> Unit,
    onRemoveManualQueueItem: (Int) -> Unit,
    onClearManualQueue: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val paneShape = RoundedCornerShape(style.paneRadius)
    val baseSurface = if (style.isGlass) palette.surface.copy(alpha = if (palette.isDark) 0.72f else 0.78f) else palette.surface
    val track = currentTrack
    val artPalette = rememberArtworkPalette(
        artworkPath = track?.artworkPath,
        artworkUrl = track?.artworkUrl,
    )

    Column(
        modifier = modifier
            .width(320.dp)
            .fillMaxHeight()
            .clip(paneShape)
            .background(
                if (mode == RightPanelMode.NOW_PLAYING && track != null) {
                    Brush.verticalGradient(
                        0f to artPalette.primary.copy(alpha = if (style.isGlass) 0.44f else 0.50f),
                        0.45f to baseSurface,
                        1f to baseSurface,
                    )
                } else {
                    Brush.verticalGradient(listOf(baseSurface, baseSurface))
                }
            )
            .then(
                when {
                    style.isGlass -> Modifier.border(
                        width = 1.dp,
                        brush = if (palette.isDark) {
                            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.06f)))
                        } else {
                            Brush.verticalGradient(listOf(palette.outline.copy(alpha = 0.6f), palette.outline.copy(alpha = 0.35f)))
                        },
                        shape = paneShape,
                    )
                    style.lookStyle == LookStyle.SHARP -> Modifier.border(1.dp, palette.outline.copy(alpha = 0.5f), paneShape)
                    else -> Modifier
                },
            ),
    ) {
        when (mode) {
            RightPanelMode.NOW_PLAYING -> {
                val headerText = contextTitle.ifBlank { track?.displayAlbum ?: "Сейчас играет" }
                PanelHeader(
                    title = headerText,
                    onClose = onClose,
                )
                if (track == null) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Включите любой трек, чтобы увидеть обложку, текст и информацию об исполнителе.",
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // Hero artwork or clean borderless 16:9 YouTube video when toggled ON
                        HeroArtworkOrVideo(
                            artworkPath = track.artworkPath,
                            artworkUrl = track.artworkUrl,
                            coverShape = coverShape,
                            isPlaying = isPlaying,
                            videoState = videoState,
                            videoFrameFlow = videoFrameFlow,
                            onToggleVideo = onToggleVideo,
                            onExpandVideo = onExpandVideo,
                        )

                        // Track Title + Artist + Like (+)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = track.displayArtist,
                                    fontSize = 14.sp,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = if (!track.spotifyArtistId.isNullOrBlank()) {
                                        Modifier.clickable { onOpenArtist(track.spotifyArtistId!!) }
                                    } else Modifier,
                                )
                            }
                            SpotifyAddCircleButton(
                                saved = isTrackLiked,
                                onClick = { onToggleLike(track) },
                                size = 24.dp,
                            )
                            IconButton(
                                onClick = { onShareTrack(track) },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    Icons.Default.Share,
                                    contentDescription = "Поделиться ссылкой",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        if (track.sourceType != TrackSourceType.LOCAL) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (videoState.enabled) palette.accent.copy(alpha = 0.18f) else palette.surfaceSoft,
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (videoState.enabled) palette.accent.copy(alpha = 0.55f) else palette.outline.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(50),
                                    )
                                    .clickable(onClick = onToggleVideo)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.OndemandVideo,
                                    contentDescription = null,
                                    tint = if (videoState.enabled) palette.accent else palette.textSecondary,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = when {
                                        videoState.enabled && videoState.status == VideoStatus.LOADING -> "Клип…"
                                        videoState.enabled -> "Скрыть клип"
                                        else -> "Показать клип"
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (videoState.enabled) palette.accent else palette.textSecondary,
                                    maxLines = 1,
                                )
                            }
                        }

                        // Live Lyrics Preview Card («Предпросмотр текста»)
                        if (lyrics != null && lyrics.lines.isNotEmpty()) {
                            val cardColor = rememberArtworkColor(
                                artworkPath = track.artworkPath,
                                artworkUrl = track.artworkUrl,
                                fallback = Color(0xFF5B1B3D),
                            )
                            LyricsPreviewCard(
                                lyrics = lyrics,
                                playbackSnapshot = playbackSnapshot,
                                accentColor = cardColor,
                                onOpenLyrics = onOpenCenterLyrics,
                            )
                        }

                        // «Об исполнителе» card
                        AboutArtistCard(
                            track = track,
                            overview = artistOverview,
                            onOpenArtist = {
                                track.spotifyArtistId?.takeIf { it.isNotBlank() }?.let(onOpenArtist)
                            },
                            onStartWave = {
                                val aid = track.spotifyArtistId.orEmpty()
                                val name = artistOverview?.name?.ifBlank { track.displayArtist } ?: track.displayArtist
                                onStartWaveForArtist(aid, name)
                            },
                            onOpenRelatedArtist = onOpenArtist,
                            onPlayTrack = onPlayArtistTrack,
                        )

                        // «Сведения» card
                        CreditsCard(
                            track = track,
                            sourceLabel = activeSourceLabel,
                            albumDetails = albumDetails,
                            onOpenArtist = {
                                track.spotifyArtistId?.takeIf { it.isNotBlank() }?.let(onOpenArtist)
                            },
                            onOpenAlbum = {
                                val albId = albumDetails?.id?.takeIf { it.isNotBlank() }
                                    ?: track.spotifyAlbumId?.takeIf { it.isNotBlank() }
                                if (albId != null) onOpenAlbum(albId)
                            },
                            onOpenMeaning = onOpenMeaning,
                            onStartWave = { onStartWaveForTrack(track) },
                            onJumpToBestPart = onJumpToBestPart,
                            onOpenNerdStats = onOpenNerdStats,
                            karaokeState = karaokeState,
                            onToggleKaraoke = onToggleKaraoke,
                            onSetKaraokeVocalLevel = onSetKaraokeVocalLevel,
                        )
                    }
                }
            }

            RightPanelMode.QUEUE -> {
                PanelHeader(title = "Очередь", onClose = onClose)
                QueueSidebar(
                    queue = queue,
                    onJumpTo = onJumpToQueueIndex,
                    onMoveItem = onMoveQueueItem,
                    onRemoveItem = onRemoveQueueItem,
                    onRemoveManual = onRemoveManualQueueItem,
                    onClearManual = onClearManualQueue,
                    onShareTrack = onShareTrack,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun HeroArtworkOrVideo(
    artworkPath: String?,
    artworkUrl: String?,
    coverShape: CoverShape,
    isPlaying: Boolean,
    videoState: MusicVideoState,
    videoFrameFlow: StateFlow<ImageBitmap?>?,
    onToggleVideo: () -> Unit,
    onExpandVideo: () -> Unit,
) {
    val style = LocalSpotishitStyle.current
    if (videoState.enabled && videoFrameFlow != null) {
        val frame by videoFrameFlow.collectAsState()
        val bitmap = frame
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()

        if (bitmap != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(style.artworkRadius))
                    .background(Color.Black)
                    .hoverable(hoverInteraction)
                    .clickable(onClick = onExpandVideo),
            ) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "Клип YouTube",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (hovered) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(
                            onClick = onExpandVideo,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.62f)),
                        ) {
                            Icon(Icons.Default.OpenInFull, contentDescription = "На весь экран", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                        IconButton(
                            onClick = onToggleVideo,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.62f)),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Скрыть клип", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        } else {
            // While loading video, keep clean album cover with a tiny spinner in bottom-right corner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
            ) {
                StyledTrackArtwork(
                    artworkPath = artworkPath,
                    artworkUrl = artworkUrl,
                    coverShape = coverShape,
                    isPlaying = isPlaying,
                    roundedCorner = style.artworkRadius,
                    shadowElevation = 14.dp,
                    showRim = true,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.60f))
                        .clickable(onClick = onToggleVideo),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    } else {
        StyledTrackArtwork(
            artworkPath = artworkPath,
            artworkUrl = artworkUrl,
            coverShape = coverShape,
            isPlaying = isPlaying,
            roundedCorner = style.artworkRadius,
            shadowElevation = 14.dp,
            showRim = true,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
        )
    }
}

@Composable
internal fun StyledTrackArtwork(
    artworkPath: String?,
    artworkUrl: String?,
    coverShape: CoverShape,
    isPlaying: Boolean,
    roundedCorner: Dp = 8.dp,
    shadowElevation: Dp = 0.dp,
    glowColor: Color? = null,
    showRim: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shape = when (coverShape) {
        CoverShape.ROUNDED -> RoundedCornerShape(roundedCorner)
        CoverShape.SQUARE -> RoundedCornerShape(0.dp)
        CoverShape.CIRCLE, CoverShape.VINYL -> CircleShape
    }
    Box(
        modifier = modifier
            .then(
                if (glowColor != null) {
                    Modifier.drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                0.0f to glowColor.copy(alpha = 0.34f),
                                0.50f to glowColor.copy(alpha = 0.13f),
                                1.0f to Color.Transparent,
                                center = Offset(size.width / 2f, size.height * 0.54f),
                                radius = size.maxDimension * 0.78f,
                            ),
                            radius = size.maxDimension * 0.78f,
                            center = Offset(size.width / 2f, size.height * 0.54f),
                        )
                    }
                } else Modifier,
            )
            .then(
                if (shadowElevation > 0.dp) {
                    Modifier.shadow(
                        elevation = shadowElevation,
                        shape = shape,
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = 0.85f),
                        spotColor = Color.Black.copy(alpha = 0.90f),
                    )
                } else Modifier,
            ),
    ) {
        when (coverShape) {
            CoverShape.ROUNDED, CoverShape.SQUARE, CoverShape.CIRCLE -> ArtworkThumbnail(
                artworkPath = artworkPath,
                artworkUrl = artworkUrl,
                shape = shape,
                modifier = Modifier.fillMaxSize(),
            )
            CoverShape.VINYL -> {
                val rotation = if (isPlaying) {
                    val infinite = rememberInfiniteTransition()
                    val angle by infinite.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 12_000, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                    )
                    angle
                } else 0f
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(Color(0xFF0E0E11))
                        .rotate(rotation),
                    contentAlignment = Alignment.Center,
                ) {
                    // Concentric vinyl grooves
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val maxR = size.minDimension / 2f
                        drawCircle(color = Color(0xFF1A1A20), radius = maxR)
                        val grooveRadii = listOf(0.94f, 0.87f, 0.80f, 0.73f)
                        grooveRadii.forEach { frac ->
                            drawCircle(
                                color = Color.White.copy(alpha = 0.06f),
                                radius = maxR * frac,
                                style = Stroke(width = 1.2f),
                            )
                        }
                        drawCircle(
                            color = Color.White.copy(alpha = 0.12f),
                            radius = maxR * 0.99f,
                            style = Stroke(width = 2f),
                        )
                    }
                    // Album label covering the inner 62% of the vinyl disc
                    ArtworkThumbnail(
                        artworkPath = artworkPath,
                        artworkUrl = artworkUrl,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxSize(0.62f)
                            .border(2.dp, Color(0xFF09090C), CircleShape),
                    )
                    // Center spindle hole
                    Box(
                        modifier = Modifier
                            .fillMaxSize(0.11f)
                            .clip(CircleShape)
                            .background(Color(0xFF101014))
                            .border(2.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                    )
                }
            }
        }
        if (showRim && coverShape != CoverShape.VINYL) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(1.dp, Color.White.copy(alpha = 0.14f), shape),
            )
        }
    }
}

@Composable
private fun PanelHeader(
    title: String,
    onClose: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalSpotishitPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
        IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Default.Close, contentDescription = "Закрыть", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun LyricsPreviewCard(
    lyrics: LyricsDocument,
    playbackSnapshot: StateFlow<PlaybackSnapshot>,
    accentColor: Color,
    onOpenLyrics: () -> Unit,
) {
    val snapshot by playbackSnapshot.collectAsState()
    val positionMs = snapshot.positionMs
    val activeIdx = remember(lyrics, positionMs) {
        lyrics.activeLineIndexAt(positionMs).coerceAtLeast(0)
    }
    val snippet = remember(lyrics, activeIdx) {
        lyrics.lines.drop(activeIdx).filterNot { it.isGap }.take(4)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.verticalGradient(
                    listOf(accentColor, accentColor.copy(alpha = 0.72f))
                )
            )
            .clickable(onClick = onOpenLyrics)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Предпросмотр текста",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
            Text(
                text = "Показать",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.28f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        snippet.forEachIndexed { idx, line ->
            Text(
                text = line.text.ifBlank { "♪" },
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                color = when (idx) {
                    0 -> Color.White
                    1 -> Color.White.copy(alpha = 0.85f)
                    2 -> Color.White.copy(alpha = 0.55f)
                    else -> Color.White.copy(alpha = 0.35f)
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val MONTHS_GENITIVE_RU = arrayOf(
    "января", "февраля", "марта", "апреля", "мая", "июня",
    "июля", "августа", "сентября", "октября", "ноября", "декабря",
)

private val MONTHS_NOMINATIVE_RU = arrayOf(
    "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
    "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь",
)

internal fun formatReleaseDateRu(raw: String?, fallbackYear: Int = 0): String? {
    val clean = raw?.substringBefore('T')?.trim().orEmpty()
    val parts = clean.split('-')
    if (clean.isNotEmpty() && parts.isNotEmpty()) {
        val year = parts[0].toIntOrNull()
        if (year != null && year in 1900..2100) {
            val month = parts.getOrNull(1)?.toIntOrNull()
            val day = parts.getOrNull(2)?.toIntOrNull()
            if (month != null && month in 1..12) {
                if (day != null && day in 1..31) {
                    return "$day ${MONTHS_GENITIVE_RU[month - 1]} $year"
                }
                return "${MONTHS_NOMINATIVE_RU[month - 1]} $year"
            }
            return year.toString()
        }
    }
    return fallbackYear.takeIf { it > 0 }?.toString()
}

private fun pluralizeTracksRu(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val word = when {
        mod100 in 11..14 -> "треков"
        mod10 == 1 -> "трек"
        mod10 in 2..4 -> "трека"
        else -> "треков"
    }
    return "$count $word"
}

private fun albumTypeLabelRu(raw: String?): String = when (raw?.lowercase()) {
    "single" -> "Сингл"
    "compilation" -> "Сборник"
    "ep" -> "EP"
    else -> "Альбом"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutArtistCard(
    track: Track,
    overview: SpotifyArtistOverview?,
    onOpenArtist: () -> Unit,
    onStartWave: () -> Unit = {},
    onOpenRelatedArtist: (String) -> Unit,
    onPlayTrack: (Track) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val avatarUrl = overview?.avatarImages?.bestUrl() ?: track.artworkUrl
    val bannerUrl = overview?.galleryImages?.bestUrl() ?: overview?.headerImages?.bestUrl()
    val hasArtistPage = !track.spotifyArtistId.isNullOrBlank()
    val bio = remember(overview?.biography) {
        overview?.biography?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()
    }
    var bioExpanded by remember(overview?.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .spotishitCardSurface(palette, style),
    ) {
        if (!bannerUrl.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(136.dp)
                    .clickable(enabled = hasArtistPage, onClick = onOpenArtist),
            ) {
                ArtworkThumbnail(
                    artworkUrl = bannerUrl,
                    shape = RoundedCornerShape(topStart = style.cardRadius, topEnd = style.cardRadius),
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.45f),
                                0.55f to Color.Transparent,
                                1f to palette.surfaceRaised.copy(alpha = 0.88f),
                            ),
                        ),
                )
                Text(
                    text = "Об исполнителе",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.TopStart).padding(14.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (bannerUrl.isNullOrBlank()) 16.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (bannerUrl.isNullOrBlank()) {
                Text(
                    text = "Об исполнителе",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                )
                ArtworkThumbnail(
                    artworkPath = if (avatarUrl == null) track.artworkPath else null,
                    artworkUrl = avatarUrl,
                    size = 64.dp,
                    shape = CircleShape,
                    modifier = Modifier.clickable(enabled = hasArtistPage, onClick = onOpenArtist),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.clickable(enabled = hasArtistPage, onClick = onOpenArtist),
                    ) {
                        Text(
                            text = overview?.name?.ifBlank { track.displayArtist } ?: track.displayArtist,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (overview?.verified == true) {
                            Icon(
                                Icons.Default.Verified,
                                contentDescription = "Подтверждён",
                                tint = Color(0xFF3D91F4),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    overview?.monthlyListeners?.let { listeners ->
                        Text(
                            text = "${formatCompactNumber(listeners)} слушателей за месяц",
                            fontSize = 12.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                        )
                    }
                }
                if (hasArtistPage) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(palette.surfaceSoft)
                                .clickable(onClick = onStartWave)
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Default.AutoFixHigh, contentDescription = null, tint = palette.accent, modifier = Modifier.size(13.dp))
                                Text("Волна", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .border(1.dp, palette.outline, RoundedCornerShape(50))
                                .clickable(onClick = onOpenArtist)
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = "Открыть",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                            )
                        }
                    }
                }
            }

            if (overview != null && (overview.popularReleases.isNotEmpty() || overview.appearsOn.isNotEmpty())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (overview.popularReleases.isNotEmpty()) {
                        Text(
                            text = "Релизов: ${overview.popularReleases.size}",
                            fontSize = 11.sp,
                            color = palette.textSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(palette.surfaceSoft)
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                    if (overview.appearsOn.isNotEmpty()) {
                        Text(
                            text = "На фитах: ${overview.appearsOn.size}",
                            fontSize = 11.sp,
                            color = palette.textSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(palette.surfaceSoft)
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            if (bio.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = bio,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = palette.textSecondary,
                        maxLines = if (bioExpanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (bio.length > 150) {
                        Text(
                            text = if (bioExpanded) "Свернуть" else "Показать полностью",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            modifier = Modifier.clickable { bioExpanded = !bioExpanded },
                        )
                    }
                }
            }

            val topTracks = overview?.topTracks.orEmpty().take(3)
            if (topTracks.isNotEmpty()) {
                HorizontalDivider(color = palette.outline.copy(alpha = 0.45f))
                Text(
                    text = "Популярные треки",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    topTracks.forEach { entry ->
                        val dt = entry.track.toDesktopTrack()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onPlayTrack(dt) }
                                .padding(vertical = 3.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            ArtworkThumbnail(
                                artworkUrl = dt.artworkUrl,
                                size = 34.dp,
                                shape = RoundedCornerShape(4.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = dt.title,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                entry.playcount?.let { plays ->
                                    Text(
                                        text = "${formatCompactNumber(plays)} прослушиваний",
                                        fontSize = 11.sp,
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val related = overview?.relatedArtists.orEmpty().filter { it.id.isNotBlank() }.take(4)
            if (related.isNotEmpty()) {
                HorizontalDivider(color = palette.outline.copy(alpha = 0.45f))
                Text(
                    text = "Похожие исполнители",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    related.forEach { rel ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(palette.surfaceSoft)
                                .clickable { onOpenRelatedArtist(rel.id) }
                                .padding(start = 3.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ArtworkThumbnail(
                                artworkUrl = rel.images.bestUrl(),
                                size = 20.dp,
                                shape = CircleShape,
                            )
                            Text(
                                text = rel.name,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreditsCard(
    track: Track,
    sourceLabel: String,
    albumDetails: SpotifyAlbum?,
    onOpenArtist: () -> Unit,
    onOpenAlbum: () -> Unit,
    onOpenMeaning: () -> Unit = {},
    onStartWave: () -> Unit = {},
    onJumpToBestPart: (() -> Unit)? = null,
    onOpenNerdStats: () -> Unit = {},
    karaokeState: KaraokeState = KaraokeState(),
    onToggleKaraoke: () -> Unit = {},
    onSetKaraokeVocalLevel: (Float) -> Unit = {},
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val hasArtistPage = !track.spotifyArtistId.isNullOrBlank()
    val hasAlbumPage = !albumDetails?.id.isNullOrBlank() || !track.spotifyAlbumId.isNullOrBlank()
    val releaseFormatted = formatReleaseDateRu(albumDetails?.releaseDate ?: track.releaseDate, fallbackYear = track.year)
    val formatText = albumDetails?.let { alb ->
        val kind = albumTypeLabelRu(alb.albumType)
        if (alb.totalTracks > 0) "$kind · ${pluralizeTracksRu(alb.totalTracks)}" else kind
    }
    val copyright = albumDetails?.copyrights?.firstOrNull()?.text?.trim()?.takeIf { it.isNotEmpty() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .spotishitCardSurface(palette, style)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Сведения",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
        )
        CreditRow(
            label = "Исполнитель",
            value = track.displayArtist,
            onClick = if (hasArtistPage) onOpenArtist else null,
        )
        CreditRow(
            label = "Альбом",
            value = track.displayAlbum,
            onClick = if (hasAlbumPage) onOpenAlbum else null,
        )
        if (!releaseFormatted.isNullOrBlank()) {
            CreditRow("Дата релиза", releaseFormatted)
        }
        if (!formatText.isNullOrBlank()) {
            CreditRow("Формат релиза", formatText)
        }
        albumDetails?.label?.takeIf { it.isNotBlank() }?.let { label ->
            CreditRow("Лейбл", label)
        }
        val quality = track.qualityBadge.ifBlank { sourceLabel }
        if (quality.isNotBlank()) {
            CreditRow("Источник / Качество", quality)
        }
        if (copyright != null) {
            HorizontalDivider(color = palette.outline.copy(alpha = 0.4f))
            Text(
                text = copyright,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = palette.textSecondary.copy(alpha = 0.8f),
            )
        }
        HorizontalDivider(color = palette.outline.copy(alpha = 0.4f))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(palette.surfaceSoft)
                    .clickable(onClick = onStartWave)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Default.AutoFixHigh, null, tint = palette.accent, modifier = Modifier.size(14.dp))
                Text("Моя волна", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(palette.surfaceSoft)
                    .clickable(onClick = onOpenMeaning)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Default.AutoAwesome, null, tint = palette.accent, modifier = Modifier.size(14.dp))
                Text("Genius", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            }
            if (onJumpToBestPart != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(palette.surfaceSoft)
                        .clickable(onClick = onJumpToBestPart)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Default.LocalFireDepartment, null, tint = Color(0xFFFF8C42), modifier = Modifier.size(14.dp))
                    Text("Лучший момент", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                }
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(palette.surfaceSoft)
                    .clickable(onClick = onOpenNerdStats)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Default.GraphicEq, null, tint = palette.textSecondary, modifier = Modifier.size(14.dp))
                Text("Телеметрия", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (karaokeState.isOn) palette.accent.copy(alpha = 0.22f) else palette.surfaceSoft)
                    .clickable(onClick = onToggleKaraoke)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    Icons.Default.Mic,
                    null,
                    tint = if (karaokeState.isOn) palette.accent else palette.textSecondary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    "Караоке",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (karaokeState.isOn) palette.accent else palette.textPrimary,
                )
                if (karaokeState.mode == KaraokeMode.AI) {
                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(palette.accent))
                }
            }
        }
        if (karaokeState.isOn) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surfaceSoft.copy(alpha = 0.65f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val pct = (karaokeState.vocalLevel * 100f).toInt()
                val statusLabel = when (karaokeState.mode) {
                    KaraokeMode.AI -> "AI MDX-Net"
                    KaraokeMode.PREPARING -> karaokeState.detail ?: "Подготовка…"
                    KaraokeMode.SIMPLE -> karaokeState.detail ?: "Базовый режим"
                    KaraokeMode.OFF -> ""
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Вокал: $pct%", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    Text(
                        statusLabel,
                        fontSize = 10.sp,
                        color = if (karaokeState.mode == KaraokeMode.AI) palette.accent else Color(0xFFF5A623),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SpotifySlimSlider(
                    value = karaokeState.vocalLevel.coerceIn(0f, 1f),
                    onValueChange = onSetKaraokeVocalLevel,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun CreditRow(
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    val palette = LocalSpotishitPalette.current
    Column(
        verticalArrangement = Arrangement.spacedBy(1.dp),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    ) {
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, fontSize = 12.sp, color = palette.textSecondary, maxLines = 1)
    }
}

@Composable
internal fun QueueSidebar(
    queue: QueueState,
    onJumpTo: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onRemoveManual: (Int) -> Unit,
    onClearManual: () -> Unit,
    onShareTrack: (Track) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        queue.currentTrack?.let { cur ->
            item {
                Text(
                    "Сейчас играет",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                )
            }
            item { QueueTrackCard(cur, active = true, onClick = {}, onShare = { onShareTrack(cur) }) }
        }
        if (queue.manualUpNext.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp, start = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Далее в очереди", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                    TextButton(onClick = onClearManual) { Text("Очистить", color = palette.textSecondary, fontSize = 12.sp) }
                }
            }
            itemsIndexed(queue.manualUpNext, key = { _, e -> "m-${e.uid}" }) { mIdx, entry ->
                QueueTrackCard(
                    track = entry.track,
                    active = false,
                    onClick = {},
                    onRemove = { onRemoveManual(mIdx) },
                    onShare = { onShareTrack(entry.track) },
                )
            }
        }
        val upcomingContext = if (queue.currentIndex in queue.items.indices && queue.currentIndex + 1 < queue.items.size) {
            queue.items.subList(queue.currentIndex + 1, queue.items.size)
        } else emptyList()
        if (queue.currentTrack == null && queue.manualUpNext.isEmpty() && upcomingContext.isEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Очередь пуста. Включите любой трек или добавьте его в очередь.",
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                    )
                }
            }
        }
        if (upcomingContext.isNotEmpty()) {
            item {
                Text(
                    "Далее",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    modifier = Modifier.padding(top = 12.dp, start = 6.dp, bottom = 4.dp),
                )
            }
            itemsIndexed(upcomingContext, key = { _, e -> "c-${e.uid}" }) { offset, entry ->
                val absIdx = queue.currentIndex + 1 + offset
                QueueTrackCard(
                    track = entry.track,
                    active = false,
                    onClick = { onJumpTo(absIdx) },
                    onMoveUp = if (offset > 0) ({ onMoveItem(absIdx, absIdx - 1) }) else null,
                    onMoveDown = if (offset < upcomingContext.lastIndex) ({ onMoveItem(absIdx, absIdx + 1) }) else null,
                    onRemove = { onRemoveItem(absIdx) },
                    onShare = { onShareTrack(entry.track) },
                )
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun QueueTrackCard(
    track: Track,
    active: Boolean,
    onClick: () -> Unit,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var menuOpen by remember { mutableStateOf(false) }

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(if (hovered) palette.surfaceRaised else Color.Transparent)
                .hoverable(interactionSource)
                .onRightClick { menuOpen = true }
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ArtworkThumbnail(
                artworkPath = track.artworkPath,
                artworkUrl = track.artworkUrl,
                size = 44.dp,
                shape = RoundedCornerShape(4.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    track.title,
                    fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) palette.accent else palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    track.displayArtist,
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hovered) {
                if (onMoveUp != null) {
                    IconButton(onClick = onMoveUp, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Вверх", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
                if (onMoveDown != null) {
                    IconButton(onClick = onMoveDown, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Вниз", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
                if (onRemove != null) {
                    IconButton(onClick = onRemove, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Убрать", tint = palette.textSecondary, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            containerColor = palette.surfaceRaised,
        ) {
            if (!active) {
                DropdownMenuItem(
                    text = { Text("Воспроизвести", color = palette.textPrimary, fontSize = 13.sp) },
                    onClick = { menuOpen = false; onClick() },
                )
            }
            if (onMoveUp != null) {
                DropdownMenuItem(
                    text = { Text("Переместить вверх", color = palette.textPrimary, fontSize = 13.sp) },
                    onClick = { menuOpen = false; onMoveUp() },
                )
            }
            if (onMoveDown != null) {
                DropdownMenuItem(
                    text = { Text("Переместить вниз", color = palette.textPrimary, fontSize = 13.sp) },
                    onClick = { menuOpen = false; onMoveDown() },
                )
            }
            if (onRemove != null) {
                DropdownMenuItem(
                    text = { Text("Убрать из очереди", color = palette.textPrimary, fontSize = 13.sp) },
                    onClick = { menuOpen = false; onRemove() },
                )
            }
            if (onShare != null) {
                DropdownMenuItem(
                    text = { Text("Поделиться ссылкой", color = palette.textPrimary, fontSize = 13.sp) },
                    onClick = { menuOpen = false; onShare() },
                )
            }
        }
    }
}
