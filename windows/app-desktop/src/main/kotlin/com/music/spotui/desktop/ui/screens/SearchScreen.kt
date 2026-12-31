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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.spotify.models.SpotifySearchResult
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.toDesktopTrack
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyCard
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.components.SpotifyPlayFab
import kotlinx.coroutines.delay

enum class SearchTab(val label: String) {
    ALL("Все"),
    TRACKS("Треки"),
    ARTISTS("Исполнители"),
    ALBUMS("Альбомы"),
    PLAYLISTS("Плейлисты"),
    LOCAL("Локальные"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    container: AppContainer,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenPlaylist: (String) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val localTracks by container.libraryRepository.tracks.collectAsState()
    val localPlaylists by container.libraryRepository.playlists.collectAsState()

    var tab by remember { mutableStateOf(SearchTab.ALL) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<SpotifySearchResult?>(null) }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            result = null
            errorMsg = null
            loading = false
            return@LaunchedEffect
        }
        delay(320)
        loading = true
        errorMsg = null
        val res = container.spotifyCatalog.search(trimmed, limit = 25)
        res.onSuccess { result = it }
            .onFailure { errorMsg = it.message ?: "Ошибка поиска" }
        loading = false
    }

    val spotifyTracks = remember(result) {
        result?.tracks?.items.orEmpty().filter { it.id.isNotBlank() }.map { it.toDesktopTrack() }
    }
    val matchingLocal = remember(localTracks, query) {
        val q = query.trim()
        if (q.isEmpty()) emptyList()
        else localTracks.filter {
            it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Spotify Filter Pill Chips
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchTab.entries.forEach { t ->
                SpotifyPillChip(
                    label = t.label,
                    selected = tab == t,
                    onClick = { tab = t },
                )
            }
        }

        if (loading) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), color = palette.accent, strokeWidth = 3.dp)
            }
        }

        errorMsg?.let { err ->
            Text("Ошибка поиска Spotify: $err", color = palette.highlight, fontSize = 13.sp)
        }

        if (query.trim().length < 2) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 8.dp)) {
                Text("Популярные запросы", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                val browseCards = listOf(
                    "Поп-хиты" to Color(0xFFDC148C),
                    "Daft Punk" to Color(0xFF006450),
                    "Synthwave" to Color(0xFF8400E7),
                    "Lo-Fi Beats" to Color(0xFF1E3264),
                    "Рок-классика" to Color(0xFFE8115B),
                    "The Weeknd" to Color(0xFFBC5900),
                    "Электроника" to Color(0xFF0D73EC),
                    "Саундтреки" to Color(0xFF477D95),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    browseCards.forEach { (label, color) ->
                        Box(
                            modifier = Modifier
                                .width(190.dp)
                                .height(104.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(color)
                                .clickable { onQueryChange(label) }
                                .padding(14.dp),
                        ) {
                            Text(
                                text = label,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        } else if (tab == SearchTab.LOCAL) {
            TrackTable(matchingLocal, container, localPlaylists, contextTitle = "Поиск: $query", modifier = Modifier.weight(1f))
        } else if (tab == SearchTab.TRACKS) {
            TrackTable(spotifyTracks, container, localPlaylists, contextTitle = "Поиск: $query", modifier = Modifier.weight(1f))
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                val topTrack = spotifyTracks.firstOrNull()
                if (tab == SearchTab.ALL && topTrack != null) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            // Left: «Лучший результат»
                            Column(modifier = Modifier.weight(0.42f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Лучший результат", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                                TopResultCard(
                                    track = topTrack,
                                    onPlay = { container.playFromList(spotifyTracks, 0, contextTitle = "Поиск: $query") },
                                    onStartWave = { container.startWaveForTrack(topTrack) },
                                    onOpenArtist = {
                                        topTrack.spotifyArtistId?.takeIf { it.isNotBlank() }?.let(onOpenArtist)
                                    },
                                )
                            }
                            // Right: «Треки» (4 items)
                            Column(modifier = Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Треки", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                                val topFour = spotifyTracks.take(4)
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    topFour.forEachIndexed { idx, t ->
                                        CompactSearchTrackRow(
                                            track = t,
                                            onStartWave = { container.startWaveForTrack(t) },
                                            onClick = { container.playFromList(spotifyTracks, idx, contextTitle = "Поиск: $query") },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val artists = result?.artists?.items.orEmpty()
                if ((tab == SearchTab.ALL || tab == SearchTab.ARTISTS) && artists.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Исполнители", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(artists, key = { it.id }) { artist ->
                                    SpotifyCard(
                                        title = artist.name,
                                        subtitle = "Исполнитель",
                                        imageUrl = artist.images.bestUrl(),
                                        circular = true,
                                        onClick = { onOpenArtist(artist.id) },
                                        contextMenuItems = listOf(
                                            "Открыть страницу исполнителя" to { onOpenArtist(artist.id) },
                                            "Моя волна" to { container.startWaveForArtist(artist.id, artist.name) },
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                val albums = result?.albums?.items.orEmpty()
                if ((tab == SearchTab.ALL || tab == SearchTab.ALBUMS) && albums.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Альбомы", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(albums, key = { it.id }) { album ->
                                    SpotifyCard(
                                        title = album.name,
                                        subtitle = album.artists.joinToString(", ") { it.name }.ifBlank { album.releaseDate.orEmpty() },
                                        imageUrl = album.images.bestUrl(),
                                        onClick = { onOpenAlbum(album.id) },
                                        contextMenuItems = listOf(
                                            "Открыть" to { onOpenAlbum(album.id) },
                                            "Моя волна" to {
                                                container.startWaveForAlbum(
                                                    album.id,
                                                    album.name,
                                                    album.artists.joinToString(", ") { it.name },
                                                )
                                            },
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                val playlists = result?.playlists?.items.orEmpty()
                if ((tab == SearchTab.ALL || tab == SearchTab.PLAYLISTS) && playlists.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Плейлисты", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(playlists, key = { it.id }) { pl ->
                                    SpotifyCard(
                                        title = pl.name,
                                        subtitle = "Плейлист • ${pl.owner?.displayName ?: "Spotify"}",
                                        imageUrl = pl.images.bestUrl(),
                                        onClick = { onOpenPlaylist(pl.id) },
                                    )
                                }
                            }
                        }
                    }
                }

                if (tab == SearchTab.ALL && matchingLocal.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("В локальной библиотеке (${matchingLocal.size})", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                            Box(modifier = Modifier.fillMaxWidth().height((minOf(matchingLocal.size, 6) * 56 + 44).dp)) {
                                TrackTable(matchingLocal.take(6), container, localPlaylists, contextTitle = "Локальный поиск", modifier = Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopResultCard(
    track: Track,
    onPlay: () -> Unit,
    onStartWave: () -> Unit,
    onOpenArtist: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (hovered) Color(0xFF282828) else Color(0xFF181818))
            .hoverable(interactionSource)
            .clickable(onClick = onPlay)
            .padding(20.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            ArtworkThumbnail(
                artworkPath = track.artworkPath,
                artworkUrl = track.artworkUrl,
                size = 92.dp,
                shape = RoundedCornerShape(6.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = track.title,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Трек", fontSize = 13.sp, color = palette.textSecondary)
                    Text("•", fontSize = 13.sp, color = palette.textSecondary)
                    Text(
                        text = track.displayArtist,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(onClick = onOpenArtist),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.align(Alignment.BottomEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(visible = hovered, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onStartWave)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Default.AutoFixHigh, contentDescription = null, tint = palette.accent, modifier = Modifier.size(15.dp))
                    Text("Моя волна", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
            AnimatedVisibility(visible = hovered, enter = fadeIn(), exit = fadeOut()) {
                SpotifyPlayFab(isPlaying = false, onClick = onPlay, size = 48.dp)
            }
        }
    }
}

@Composable
private fun CompactSearchTrackRow(
    track: Track,
    onStartWave: () -> Unit,
    onClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (hovered) Color(0xFF2A2A2A) else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ArtworkThumbnail(
            artworkPath = track.artworkPath,
            artworkUrl = track.artworkUrl,
            size = 40.dp,
            shape = RoundedCornerShape(4.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                track.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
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
            IconButton(
                onClick = onStartWave,
                modifier = Modifier.size(26.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.AutoFixHigh,
                    contentDescription = "Моя волна по треку",
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Text(
            formatDuration(track.durationMs),
            fontSize = 12.sp,
            color = palette.textSecondary,
        )
    }
}
