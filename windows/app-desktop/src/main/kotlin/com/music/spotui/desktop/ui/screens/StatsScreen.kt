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

package com.music.spotui.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyPillChip

private enum class StatsRange(val label: String, val deltaMs: Long) {
    ALL("Всё время", 0L),
    MONTH("30 дней", 30L * 86_400_000L),
    WEEK("7 дней", 7L * 86_400_000L),
    TODAY("Сегодня", 24L * 3_600_000L),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatsScreen(
    container: AppContainer,
    onOpenArtist: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val stats by container.listeningStats.collectAsState()
    val scrobbleState by container.scrobbler.state.collectAsState()
    var range by remember { mutableStateOf(StatsRange.ALL) }

    LaunchedEffect(range) {
        val since = if (range.deltaMs == 0L) 0L else System.currentTimeMillis() - range.deltaMs
        container.refreshListeningStats(since)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Статистика прослушиваний", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary)
                Text(
                    "Считает все прослушанные треки (Spotify и локальные) по правилам Last.fm / ListenBrainz.",
                    fontSize = 13.sp,
                    color = palette.textSecondary,
                )
            }
            SpotifyOutlinedPillButton(
                text = "Настроить скробблинг",
                icon = Icons.Default.Settings,
                onClick = onOpenSettings,
            )
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatsRange.entries.forEach { item ->
                SpotifyPillChip(
                    label = item.label,
                    selected = range == item,
                    onClick = { range = item },
                )
            }
        }

        // KPI Row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KpiStatCard("Прослушиваний", stats.totalPlays.toString(), Modifier.weight(1f))
            KpiStatCard("Время музыки", formatListeningTime(stats.totalListeningMs), Modifier.weight(1f))
            KpiStatCard("Уникальных треков", stats.uniqueTracks.toString(), Modifier.weight(1f))
            KpiStatCard("Исполнителей", stats.uniqueArtists.toString(), Modifier.weight(1f))
        }

        // Scrobbling Status Card
        StudioCard(title = "Скробблинг (Last.fm / ListenBrainz)") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val lastFmTxt = if (scrobbleState.lastFmConnected) "Last.fm: @${scrobbleState.lastFmUser}" else "Last.fm: не подключён"
                    val lbTxt = if (scrobbleState.listenBrainzConnected) "ListenBrainz: @${scrobbleState.listenBrainzUser}" else "ListenBrainz: не подключён"
                    Text("$lastFmTxt  ·  $lbTxt", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                    Text(
                        "Отправлено всего: ${scrobbleState.totalScrobbled}  ·  В офлайн-очереди: ${scrobbleState.pendingCount}",
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                    )
                }
                if (scrobbleState.lastFmConnected || scrobbleState.listenBrainzConnected) {
                    Text(
                        "Активен",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.accent.copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }

        if (stats.totalPlays == 0) {
            StudioCard(title = "Пока нет данных за выбранный период") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.Insights, contentDescription = null, tint = palette.accent, modifier = Modifier.size(32.dp))
                    Text(
                        "Трек засчитывается после половины длительности или 4 минут непрерывного прослушивания (перемотка и пауза не учитываются).",
                        fontSize = 13.sp,
                        color = palette.textSecondary,
                    )
                }
            }
        } else {
            // Top Artists
            StudioCard(title = "Топ исполнителей") {
                val maxPlays = (stats.topArtists.maxOfOrNull { it.playCount } ?: 1).coerceAtLeast(1)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    stats.topArtists.take(10).forEachIndexed { idx, artist ->
                        val ratio = (artist.playCount.toFloat() / maxPlays.toFloat()).coerceIn(0.06f, 1f)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !artist.spotifyArtistId.isNullOrBlank()) {
                                    artist.spotifyArtistId?.let(onOpenArtist)
                                }
                                .padding(vertical = 4.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                "${idx + 1}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textSecondary,
                                modifier = Modifier.width(22.dp),
                            )
                            ArtworkThumbnail(artworkUrl = artist.artworkUrl, size = 38.dp, shape = CircleShape)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(artist.artist, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${artist.playCount}× · ${formatListeningTime(artist.totalPlayedMs)}", fontSize = 12.sp, color = palette.textSecondary)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(palette.surfaceSoft),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(ratio)
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(palette.accent),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Top Tracks
            StudioCard(title = "Топ треков") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    stats.topTracks.take(15).forEachIndexed { idx, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    val t = Track(
                                        id = item.trackId,
                                        title = item.title,
                                        artist = item.artist,
                                        album = item.album,
                                        sourceUri = if (!item.spotifyTrackId.isNullOrBlank()) "spotify:track:${item.spotifyTrackId}" else item.trackId,
                                        sourceType = if (!item.spotifyTrackId.isNullOrBlank()) TrackSourceType.STREAM else TrackSourceType.LOCAL,
                                        artworkPath = item.artworkPath,
                                        artworkUrl = item.artworkUrl,
                                        spotifyTrackId = item.spotifyTrackId,
                                        spotifyArtistId = item.spotifyArtistId,
                                    )
                                    container.playFromList(listOf(t), 0, contextTitle = "Топ треков")
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("${idx + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.textSecondary, modifier = Modifier.width(22.dp))
                            ArtworkThumbnail(artworkPath = item.artworkPath, artworkUrl = item.artworkUrl, size = 42.dp, shape = RoundedCornerShape(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${item.artist}${if (item.album.isNotBlank()) " · ${item.album}" else ""}", fontSize = 12.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text("${item.playCount}×", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                            Text(formatListeningTime(item.totalPlayedMs), fontSize = 12.sp, color = palette.textSecondary, modifier = Modifier.width(64.dp))
                            Icon(Icons.Default.PlayArrow, contentDescription = "Слушать", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Recent Plays
            StudioCard(title = "Недавняя история") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    stats.recentPlays.take(20).forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    val t = Track(
                                        id = entry.trackId,
                                        title = entry.title,
                                        artist = entry.artist,
                                        album = entry.album,
                                        sourceUri = if (!entry.spotifyTrackId.isNullOrBlank()) "spotify:track:${entry.spotifyTrackId}" else entry.trackId,
                                        sourceType = if (!entry.spotifyTrackId.isNullOrBlank()) TrackSourceType.STREAM else TrackSourceType.LOCAL,
                                        artworkPath = entry.artworkPath,
                                        artworkUrl = entry.artworkUrl,
                                        spotifyTrackId = entry.spotifyTrackId,
                                        spotifyArtistId = entry.spotifyArtistId,
                                    )
                                    container.playFromList(listOf(t), 0, contextTitle = "История")
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Default.History, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                            ArtworkThumbnail(artworkPath = entry.artworkPath, artworkUrl = entry.artworkUrl, size = 38.dp, shape = RoundedCornerShape(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entry.artist, fontSize = 12.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(formatRelativeTime(entry.playedAtMs), fontSize = 12.sp, color = palette.textSecondary)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun KpiStatCard(label: String, value: String, modifier: Modifier = Modifier) {
    val palette = LocalSpotishitPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(palette.surfaceRaised)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, fontSize = 12.sp, color = palette.textSecondary)
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary)
    }
}

private fun formatListeningTime(ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(0L)
    val hours = totalMin / 60L
    val mins = totalMin % 60L
    return when {
        hours > 0L -> "${hours} ч ${mins} м"
        totalMin > 0L -> "$totalMin мин"
        else -> "${(ms / 1000L).coerceAtLeast(0L)} сек"
    }
}

private fun formatRelativeTime(timestampMs: Long): String {
    val deltaSec = ((System.currentTimeMillis() - timestampMs) / 1000L).coerceAtLeast(0L)
    return when {
        deltaSec < 60L -> "только что"
        deltaSec < 3600L -> "${deltaSec / 60L} мин назад"
        deltaSec < 86_400L -> "${deltaSec / 3600L} ч назад"
        else -> "${deltaSec / 86_400L} дн назад"
    }
}
