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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.spotify.SpotifyArtistOverview
import com.metrolist.spotify.models.SpotifyAlbum
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.streaming.SpotifyCatalogService
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.toDesktopTrack
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyCard
import com.music.spotui.desktop.ui.components.SpotifyPlayFab
import com.music.spotui.desktop.ui.components.formatCompactNumber
import com.music.spotui.desktop.ui.components.rememberArtworkColor
import kotlinx.coroutines.launch

@Composable
fun SpotifyPlaylistDetailScreen(
    playlistId: String,
    container: AppContainer,
    onOpenArtist: (String) -> Unit = {},
    onDeleted: () -> Unit = {},
) {
    val palette = LocalSpotishitPalette.current
    val authState by container.spotifyAuthState.collectAsState()
    val localPlaylists by container.libraryRepository.playlists.collectAsState()
    var data by remember(playlistId) { mutableStateOf(container.spotifyCatalog.peekPlaylistDetails(playlistId)) }
    var loading by remember(playlistId) { mutableStateOf(data == null) }
    var error by remember(playlistId) { mutableStateOf<String?>(null) }
    var showEditDialog by remember { mutableStateOf(false) }
    var showAddTracksDialog by remember { mutableStateOf(false) }

    LaunchedEffect(playlistId) {
        if (data == null) loading = true
        error = null
        container.spotifyCatalog.getPlaylistDetails(playlistId)
            .onSuccess { data = it }
            .onFailure { if (data == null) error = it.message }
        loading = false
    }

    when {
        loading -> LoadingBox("Загрузка плейлиста…")
        error != null || data == null -> ErrorBox(error ?: "Плейлист недоступен")
        else -> {
            val details = data!!
            val pl = details.playlist
            val tracks = details.tracks
            val itemUids = details.itemUids
            val coverUrl = pl.images.bestUrl()
            val headerColor = rememberArtworkColor(artworkUrl = coverUrl, fallback = Color(0xFF333333))
            Column(modifier = Modifier.fillMaxSize()) {
                // Gradient Hero Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(headerColor, palette.surface)))
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(modifier = Modifier.shadow(16.dp, RoundedCornerShape(6.dp))) {
                        ArtworkThumbnail(artworkUrl = coverUrl, size = 188.dp, shape = RoundedCornerShape(6.dp))
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("ПЛЕЙЛИСТ", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text(
                            pl.name,
                            fontSize = 36.sp,
                            lineHeight = 42.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        pl.description?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                it.replace(Regex("<[^>]+>"), ""),
                                fontSize = 13.sp,
                                color = palette.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            "${pl.owner?.displayName ?: "Spotify"} • ${tracks.size} трек.",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.85f),
                        )
                    }
                }

                // Spotify Action Bar
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SpotifyPlayFab(
                        isPlaying = false,
                        size = 52.dp,
                        onClick = { if (tracks.isNotEmpty()) container.playFromList(tracks, 0, contextTitle = pl.name) },
                    )
                    IconButton(
                        enabled = tracks.isNotEmpty(),
                        onClick = {
                            if (!container.queueController.state.value.shuffleEnabled) container.queueController.toggleShuffle()
                            container.playFromList(tracks, 0, contextTitle = pl.name)
                        },
                    ) {
                        Icon(Icons.Default.Shuffle, contentDescription = "Перемешать", tint = palette.textSecondary, modifier = Modifier.size(26.dp))
                    }
                    IconButton(
                        enabled = tracks.isNotEmpty(),
                        onClick = { container.startWaveForPlaylist(pl.name, tracks) },
                    ) {
                        Icon(Icons.Default.AutoFixHigh, contentDescription = "Похожие (Волна)", tint = palette.accent, modifier = Modifier.size(24.dp))
                    }
                    IconButton(
                        enabled = tracks.isNotEmpty(),
                        onClick = { container.downloadManager.enqueuePlaylistDownload(tracks) },
                    ) {
                        Icon(Icons.Default.Download, contentDescription = "Скачать всё", tint = palette.textSecondary, modifier = Modifier.size(26.dp))
                    }
                    IconButton(onClick = { container.sharePlaylist(playlistId, pl.name) }) {
                        Icon(Icons.Default.Share, contentDescription = "Поделиться ссылкой", tint = palette.textSecondary, modifier = Modifier.size(22.dp))
                    }
                    if (authState.isSignedIn) {
                        IconButton(onClick = { showAddTracksDialog = true }) {
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Добавить треки", tint = palette.textSecondary, modifier = Modifier.size(24.dp))
                        }
                        IconButton(onClick = { showEditDialog = true }) {
                            Icon(Icons.Default.Edit, contentDescription = "Редактировать", tint = palette.textSecondary, modifier = Modifier.size(22.dp))
                        }
                        IconButton(onClick = {
                            container.scope.launch {
                                if (container.deleteSpotifyPlaylist(playlistId).isSuccess) {
                                    onDeleted()
                                }
                            }
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Удалить", tint = palette.textSecondary, modifier = Modifier.size(22.dp))
                        }
                    }
                }

                TrackTable(
                    tracks = tracks,
                    container = container,
                    playlists = localPlaylists,
                    contextTitle = pl.name,
                    onOpenArtist = onOpenArtist,
                    onRemoveFromPlaylist = if (authState.isSignedIn && itemUids.isNotEmpty()) { track ->
                        val sid = track.spotifyTrackId
                        val uid = itemUids[track.id]
                        if (sid != null && uid != null) {
                            container.scope.launch {
                                if (container.removeTrackFromSpotifyPlaylist(playlistId, sid, uid).isSuccess) {
                                    data = details.copy(tracks = details.tracks.filterNot { it.id == track.id })
                                }
                            }
                        }
                    } else null,
                    onMoveUp = if (authState.isSignedIn && itemUids.isNotEmpty()) { idx ->
                        val curTrack = tracks.getOrNull(idx) ?: return@TrackTable
                        val prevTrack = tracks.getOrNull(idx - 1) ?: return@TrackTable
                        val curUid = itemUids[curTrack.id] ?: return@TrackTable
                        val beforeUid = itemUids[prevTrack.id] ?: return@TrackTable
                        container.scope.launch {
                            if (container.reorderSpotifyPlaylistTrack(playlistId, curUid, beforeUid).isSuccess) {
                                val reordered = tracks.toMutableList().apply { add(idx - 1, removeAt(idx)) }
                                data = details.copy(tracks = reordered)
                            }
                        }
                    } else null,
                    onMoveDown = if (authState.isSignedIn && itemUids.isNotEmpty()) { idx ->
                        val curTrack = tracks.getOrNull(idx) ?: return@TrackTable
                        val curUid = itemUids[curTrack.id] ?: return@TrackTable
                        val afterTarget = tracks.getOrNull(idx + 2)
                        val beforeUid = afterTarget?.let { itemUids[it.id] }
                        container.scope.launch {
                            if (container.reorderSpotifyPlaylistTrack(playlistId, curUid, beforeUid).isSuccess) {
                                val reordered = tracks.toMutableList().apply { add(idx + 1, removeAt(idx)) }
                                data = details.copy(tracks = reordered)
                            }
                        }
                    } else null,
                    modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
                )
            }

            if (showEditDialog) {
                EditSpotifyPlaylistDialog(
                    playlistId = playlistId,
                    initialName = pl.name,
                    initialDescription = pl.description.orEmpty().replace(Regex("<[^>]+>"), ""),
                    currentCoverUrl = coverUrl,
                    container = container,
                    onDismiss = { showEditDialog = false },
                    onSaved = {
                        container.scope.launch {
                            container.spotifyCatalog.getPlaylistDetails(playlistId, forceRefresh = true)
                                .onSuccess { data = it }
                        }
                    },
                )
            }

            if (showAddTracksDialog) {
                AddTracksToPlaylistDialog(
                    playlistId = playlistId,
                    playlistName = pl.name,
                    container = container,
                    onDismiss = { showAddTracksDialog = false },
                    onTracksAdded = {
                        container.scope.launch {
                            container.spotifyCatalog.getPlaylistDetails(playlistId, forceRefresh = true)
                                .onSuccess { data = it }
                        }
                    },
                )
            }
        }
    }
}

@Composable
fun SpotifyAlbumDetailScreen(albumId: String, container: AppContainer, onOpenArtist: (String) -> Unit) {
    val palette = LocalSpotishitPalette.current
    val localPlaylists by container.libraryRepository.playlists.collectAsState()
    var data by remember(albumId) { mutableStateOf(container.spotifyCatalog.peekAlbumDetails(albumId)) }
    var loading by remember(albumId) { mutableStateOf(data == null) }
    var error by remember(albumId) { mutableStateOf<String?>(null) }

    LaunchedEffect(albumId) {
        if (data == null) loading = true
        error = null
        container.spotifyCatalog.getAlbumDetails(albumId)
            .onSuccess { data = it }
            .onFailure { if (data == null) error = it.message }
        loading = false
    }

    when {
        loading -> LoadingBox("Загрузка альбома…")
        error != null || data == null -> ErrorBox(error ?: "Альбом недоступен")
        else -> {
            val (album, tracks) = data!!
            val coverUrl = album.images.bestUrl()
            val headerColor = rememberArtworkColor(artworkUrl = coverUrl, fallback = Color(0xFF333333))
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(headerColor, palette.surface)))
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(modifier = Modifier.shadow(16.dp, RoundedCornerShape(6.dp))) {
                        ArtworkThumbnail(artworkUrl = coverUrl, size = 188.dp, shape = RoundedCornerShape(6.dp))
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            when (album.albumType?.lowercase()) {
                                "single" -> "СИНГЛ"
                                "compilation" -> "СБОРНИК"
                                else -> "АЛЬБОМ"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Text(
                            album.name,
                            fontSize = 34.sp,
                            lineHeight = 40.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            buildString {
                                append(album.artists.joinToString(", ") { it.name })
                                album.releaseDate?.take(4)?.let { append(" • $it") }
                                append(" • ${tracks.size} трек.")
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.85f),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SpotifyPlayFab(
                        isPlaying = false,
                        size = 52.dp,
                        onClick = { if (tracks.isNotEmpty()) container.playFromList(tracks, 0, contextTitle = album.name) },
                    )
                    SpotifyOutlinedPillButton(
                        text = "Моя волна",
                        icon = Icons.Default.AutoFixHigh,
                        onClick = {
                            container.startWaveForAlbum(
                                albumId = album.id,
                                albumName = album.name,
                                artistName = album.artists.joinToString(", ") { it.name },
                                seedTracks = tracks,
                            )
                        },
                    )
                    album.artists.firstOrNull()?.id?.takeIf { it.isNotBlank() }?.let { aid ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .border(1.dp, Color(0xFF727272), RoundedCornerShape(50))
                                .clickable { onOpenArtist(aid) }
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                        ) {
                            Text("Об исполнителе", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                    }
                    IconButton(onClick = { container.shareAlbum(album.id, album.name) }) {
                        Icon(Icons.Default.Share, contentDescription = "Поделиться ссылкой", tint = palette.textSecondary, modifier = Modifier.size(22.dp))
                    }
                }

                TrackTable(
                    tracks = tracks,
                    container = container,
                    playlists = localPlaylists,
                    contextTitle = album.name,
                    onOpenArtist = onOpenArtist,
                    modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
                )
            }
        }
    }
}

@Composable
fun SpotifyArtistDetailScreen(artistId: String, container: AppContainer, onOpenAlbum: (String) -> Unit, onOpenArtist: (String) -> Unit) {
    val palette = LocalSpotishitPalette.current
    val localPlaylists by container.libraryRepository.playlists.collectAsState()
    var overview by remember(artistId) { mutableStateOf(container.spotifyCatalog.peekArtistOverview(artistId)) }
    var loading by remember(artistId) { mutableStateOf(overview == null) }
    var error by remember(artistId) { mutableStateOf<String?>(null) }

    LaunchedEffect(artistId) {
        if (overview == null) loading = true
        error = null
        container.spotifyCatalog.getArtistOverview(artistId)
            .onSuccess { overview = it }
            .onFailure { if (overview == null) error = it.message }
        loading = false
    }

    when {
        loading -> LoadingBox("Загрузка исполнителя…")
        error != null || overview == null -> ErrorBox(error ?: "Исполнитель недоступен")
        else -> {
            val ov = overview!!
            val topTracks = remember(ov) { ov.topTracks.map { it.track.toDesktopTrack() } }
            val avatarUrl = ov.avatarImages.bestUrl() ?: ov.headerImages.bestUrl()
            val headerColor = rememberArtworkColor(artworkUrl = avatarUrl, fallback = Color(0xFF3A3A3A))
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(headerColor, palette.surface)))
                        .padding(horizontal = 24.dp, vertical = 26.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    ArtworkThumbnail(
                        artworkUrl = avatarUrl,
                        size = 168.dp,
                        shape = CircleShape,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (ov.verified) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.Verified, null, tint = Color(0xFF3D91F4), modifier = Modifier.size(18.dp))
                                Text("Подтверждённый исполнитель", fontSize = 13.sp, color = Color.White)
                            }
                        }
                        Text(ov.name, fontSize = 42.sp, lineHeight = 46.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        ov.monthlyListeners?.let { ml ->
                            Text("${formatCompactNumber(ml)} слушателей за месяц", fontSize = 14.sp, color = Color.White.copy(alpha = 0.85f))
                        }
                    }
                }

                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (topTracks.isNotEmpty()) {
                            SpotifyPlayFab(
                                isPlaying = false,
                                size = 52.dp,
                                onClick = { container.playFromList(topTracks, 0, contextTitle = ov.name) },
                            )
                        }
                        SpotifyOutlinedPillButton(
                            text = "Моя волна",
                            icon = Icons.Default.AutoFixHigh,
                            onClick = { container.startWaveForArtist(ov.id, ov.name, topTracks) },
                        )
                        IconButton(onClick = { container.shareArtist(ov.id, ov.name) }) {
                            Icon(Icons.Default.Share, contentDescription = "Поделиться ссылкой", tint = palette.textSecondary, modifier = Modifier.size(22.dp))
                        }
                    }
                    if (topTracks.isNotEmpty()) {
                        Text("Популярные треки", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Box(modifier = Modifier.fillMaxWidth().height((minOf(topTracks.size, 8) * 56 + 44).dp)) {
                            TrackTable(topTracks.take(8), container, localPlaylists, contextTitle = ov.name, onOpenArtist = onOpenArtist, modifier = Modifier.fillMaxSize())
                        }
                    }

                    if (ov.popularReleases.isNotEmpty()) {
                        Text("Релизы", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(ov.popularReleases, key = { it.id }) { album ->
                                SpotifyCard(
                                    title = album.name,
                                    subtitle = album.releaseDate?.take(4) ?: album.albumType.orEmpty(),
                                    imageUrl = album.images.bestUrl(),
                                    onClick = { onOpenAlbum(album.id) },
                                    contextMenuItems = listOf(
                                        "Открыть" to { onOpenAlbum(album.id) },
                                        "Моя волна" to { container.startWaveForAlbum(album.id, album.name, ov.name) },
                                        "Поделиться ссылкой" to { container.shareAlbum(album.id, album.name) },
                                    ),
                                )
                            }
                        }
                    }

                    if (ov.relatedArtists.isNotEmpty()) {
                        Text("Поклонникам также нравится", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(ov.relatedArtists, key = { it.id }) { artist ->
                                SpotifyCard(
                                    title = artist.name,
                                    subtitle = "Исполнитель",
                                    imageUrl = artist.images.bestUrl(),
                                    circular = true,
                                    onClick = { onOpenArtist(artist.id) },
                                    contextMenuItems = listOf(
                                        "Открыть страницу исполнителя" to { onOpenArtist(artist.id) },
                                        "Моя волна" to { container.startWaveForArtist(artist.id, artist.name) },
                                        "Поделиться ссылкой" to { container.shareArtist(artist.id, artist.name) },
                                    ),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun LoadingBox(label: String) {
    val palette = LocalSpotishitPalette.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(color = palette.accent)
            Text(label, color = palette.textSecondary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun ErrorBox(message: String) {
    val palette = LocalSpotishitPalette.current
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(message, color = palette.highlight, style = MaterialTheme.typography.bodyLarge)
    }
}
