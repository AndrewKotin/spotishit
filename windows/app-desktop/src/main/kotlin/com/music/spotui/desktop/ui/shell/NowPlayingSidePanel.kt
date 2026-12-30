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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Verified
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.spotify.SpotifyArtistOverview
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.PlaybackSnapshot
import com.music.spotui.desktop.domain.model.QueueState
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyAddCircleButton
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
    onToggleLike: (Track) -> Unit,
    onOpenArtist: (String) -> Unit,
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
    val track = currentTrack
    val artPalette = rememberArtworkPalette(
        artworkPath = track?.artworkPath,
        artworkUrl = track?.artworkUrl,
    )

    Column(
        modifier = modifier
            .width(320.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (mode == RightPanelMode.NOW_PLAYING && track != null) {
                    Brush.verticalGradient(
                        0f to artPalette.primary.copy(alpha = 0.50f),
                        0.45f to palette.surface,
                        1f to palette.surface,
                    )
                } else {
                    Brush.verticalGradient(listOf(palette.surface, palette.surface))
                }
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
                        // Hero square artwork
                        ArtworkThumbnail(
                            artworkPath = track.artworkPath,
                            artworkUrl = track.artworkUrl,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f),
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
                        )

                        // «Сведения» card
                        CreditsCard(
                            track = track,
                            sourceLabel = activeSourceLabel,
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
                    modifier = Modifier.weight(1f),
                )
            }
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

@Composable
private fun AboutArtistCard(
    track: Track,
    overview: SpotifyArtistOverview?,
    onOpenArtist: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val avatarUrl = overview?.avatarImages?.bestUrl() ?: track.artworkUrl
    val hasArtistPage = !track.spotifyArtistId.isNullOrBlank()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surfaceRaised)
            .clickable(enabled = hasArtistPage, onClick = onOpenArtist)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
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
        overview?.biography?.takeIf { it.isNotBlank() }?.let { bio ->
            Text(
                text = bio.replace(Regex("<[^>]+>"), "").trim(),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = palette.textSecondary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CreditsCard(
    track: Track,
    sourceLabel: String,
) {
    val palette = LocalSpotishitPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surfaceRaised)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Сведения",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
        )
        CreditRow("Исполнитель", track.displayArtist)
        CreditRow("Альбом", track.displayAlbum)
        val quality = track.qualityBadge.ifBlank { sourceLabel }
        if (quality.isNotBlank()) {
            CreditRow("Источник / Качество", quality)
        }
    }
}

@Composable
private fun CreditRow(label: String, value: String) {
    val palette = LocalSpotishitPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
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
            item { QueueTrackCard(cur, active = true, onClick = {}) }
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
                )
            }
        }
        val upcomingContext = if (queue.currentIndex in queue.items.indices && queue.currentIndex + 1 < queue.items.size) {
            queue.items.subList(queue.currentIndex + 1, queue.items.size)
        } else emptyList()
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
        }
    }
}
