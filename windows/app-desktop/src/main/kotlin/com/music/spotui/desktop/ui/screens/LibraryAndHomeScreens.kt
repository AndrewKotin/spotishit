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
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.spotify.models.SpotifyHomeFeedItem
import com.music.spotui.desktop.domain.model.Playlist
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.state.DownloadTaskState
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.MyWaveBackdrop
import com.music.spotui.desktop.ui.components.MyWaveHeroBanner
import com.music.spotui.desktop.ui.components.SpotifyAddCircleButton
import com.music.spotui.desktop.ui.components.SpotifyCard
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.components.SpotifyPlayFab
import com.music.spotui.desktop.ui.components.SpotifyQuickTile
import com.music.spotui.desktop.ui.components.onRightClickAt
import com.music.spotui.desktop.ui.components.rememberArtworkColor
import com.music.spotui.desktop.ui.components.trackTextInputFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

enum class LibraryFilter(val label: String) {
    ALL("Все треки"),
    LIKED("Любимые"),
    LOSSLESS("Lossless"),
}

private data class QuickTileData(
    val key: String,
    val title: String,
    val imageUrl: String? = null,
    val iconFallback: ImageVector? = null,
    val gradientBg: Brush? = null,
    val onClick: () -> Unit,
    val onPlayClick: (() -> Unit)? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    container: AppContainer,
    onOpenSpotifyAuth: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenLiked: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenLocalPlaylist: (String) -> Unit,
    onOpenSectionAll: (title: String, items: List<SpotifyHomeFeedItem>) -> Unit = { _, _ -> },
    onOpenFullscreen: () -> Unit = {},
) {
    val auth by container.spotifyAuthState.collectAsState()
    val feed by container.spotifyHomeFeed.collectAsState()
    val selectedFacet by container.selectedHomeFacet.collectAsState()
    val homeLoading by container.homeLoading.collectAsState()
    val spotifyPlaylists by container.spotifyPlaylists.collectAsState()
    val tracks by container.libraryRepository.tracks.collectAsState()
    val playlists by container.libraryRepository.playlists.collectAsState()
    val settings by container.settingsRepository.settings.collectAsState()
    val currentTrack by container.currentTrack.collectAsState()
    val scanning by container.scanning.collectAsState()
    val palette = LocalSpotishitPalette.current
    var hoveredTileImageUrl by remember { mutableStateOf<String?>(null) }

    val ambientColor = rememberArtworkColor(
        artworkPath = if (hoveredTileImageUrl == null) currentTrack?.artworkPath else null,
        artworkUrl = hoveredTileImageUrl ?: currentTrack?.artworkUrl,
        fallback = palette.surfaceRaised,
    )

    val quickTiles = remember(auth.isSignedIn, spotifyPlaylists, playlists, tracks.size, feed) {
        val list = mutableListOf<QuickTileData>()
        list += QuickTileData(
            key = "liked",
            title = "Любимые треки",
            iconFallback = Icons.Default.Favorite,
            gradientBg = Brush.linearGradient(listOf(Color(0xFF450AF5), Color(0xFFC4EFD9))),
            onClick = onOpenLiked,
        )
        list += QuickTileData(
            key = "playlist-of-day",
            title = "Плейлист дня",
            iconFallback = Icons.Default.AutoAwesome,
            gradientBg = Brush.linearGradient(listOf(Color(0xFFE11D48), Color(0xFFF59E0B))),
            onClick = { container.playPlaylistOfTheDay() },
            onPlayClick = { container.playPlaylistOfTheDay() },
        )
        spotifyPlaylists.take(6).forEach { pl ->
            list += QuickTileData(
                key = "sp-${pl.id}",
                title = pl.name,
                imageUrl = pl.images.bestUrl(),
                onClick = { onOpenPlaylist(pl.id) },
                onPlayClick = { container.playSpotifyPlaylist(pl.id, pl.name) },
            )
        }
        if (list.size < 8) {
            playlists.take(8 - list.size).forEach { pl ->
                list += QuickTileData(
                    key = "loc-${pl.id}",
                    title = pl.name,
                    iconFallback = Icons.Default.LibraryMusic,
                    gradientBg = Brush.linearGradient(listOf(Color(0xFF282828), Color(0xFF3E3E3E))),
                    onClick = { onOpenLocalPlaylist(pl.id) },
                )
            }
        }
        if (list.size < 8 && tracks.isNotEmpty()) {
            list += QuickTileData(
                key = "local-lib",
                title = "Локальная музыка",
                iconFallback = Icons.Default.FolderOpen,
                gradientBg = Brush.linearGradient(listOf(Color(0xFF006450), Color(0xFF1ED760))),
                onClick = onOpenLibrary,
                onPlayClick = { container.playFromList(tracks, 0, contextTitle = "Локальная музыка") },
            )
        }
        if (list.size < 8) {
            feed?.sections?.firstOrNull()?.items?.forEach { item ->
                if (list.size >= 8) return@forEach
                when (item) {
                    is SpotifyHomeFeedItem.Playlist -> if (list.none { it.key == "sp-${item.id}" }) {
                        list += QuickTileData(
                            key = "sp-${item.id}",
                            title = item.name,
                            imageUrl = item.imageUrl,
                            onClick = { onOpenPlaylist(item.id) },
                            onPlayClick = { container.playSpotifyPlaylist(item.id, item.name) },
                        )
                    }
                    is SpotifyHomeFeedItem.Album -> list += QuickTileData(
                        key = "alb-${item.id}",
                        title = item.name,
                        imageUrl = item.imageUrl,
                        onClick = { onOpenAlbum(item.id) },
                        onPlayClick = { container.playSpotifyAlbum(item.id, item.name) },
                    )
                    else -> Unit
                }
            }
        }
        list.take(8)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface)
            .verticalScroll(rememberScrollState()),
    ) {
        // Full-bleed living «Моя волна» backdrop extending behind filter chips and Quick Tiles
        MyWaveBackdrop(
            container = container,
            surfaceColor = palette.surface,
            hoverAccent = if (hoveredTileImageUrl != null) ambientColor else null,
            modifier = Modifier
                .fillMaxWidth()
                .height(640.dp),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // Top Filter Chips Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val chips = feed?.chips.orEmpty()
                    SpotifyPillChip(
                        label = "Все",
                        selected = selectedFacet.isEmpty(),
                        onClick = { container.selectHomeFacet("") },
                    )
                    if (chips.isNotEmpty()) {
                        chips.take(4).forEach { chip ->
                            SpotifyPillChip(
                                label = chip.label,
                                selected = selectedFacet == chip.id,
                                onClick = { container.selectHomeFacet(chip.id) },
                            )
                        }
                    } else {
                        SpotifyPillChip(label = "Музыка", selected = selectedFacet == "music-chip", onClick = { container.selectHomeFacet("music-chip") })
                        SpotifyPillChip(label = "Подкасты", selected = selectedFacet == "podcasts-chip", onClick = { container.selectHomeFacet("podcasts-chip") })
                        SpotifyPillChip(label = "Аудиокниги", selected = selectedFacet == "audiobooks-chip", onClick = { container.selectHomeFacet("audiobooks-chip") })
                    }
                    if (tracks.isNotEmpty()) {
                        SpotifyPillChip(
                            label = "Локальные",
                            selected = false,
                            onClick = onOpenLibrary,
                        )
                    }
                }
            }

            // Yandex Music-style «Моя волна» hero stage floating directly on the full-bleed backdrop
            MyWaveHeroBanner(
                container = container,
                onOpenArtist = onOpenArtist,
                onOpenFullscreen = onOpenFullscreen,
                embeddedInBackdrop = true,
            )

            // Quick-Access Tiles Grid (2 cols on narrow, 4 cols on wide)
            if (quickTiles.isNotEmpty() && (auth.isSignedIn || tracks.isNotEmpty() || playlists.isNotEmpty())) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val cols = if (maxWidth >= 760.dp) 4 else 2
                    val rows = quickTiles.chunked(cols)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowItems.forEach { tile ->
                                    val menuItems = buildList {
                                        add("Открыть" to tile.onClick)
                                        tile.onPlayClick?.let { play -> add("Воспроизвести" to play) }
                                    }
                                    SpotifyQuickTile(
                                        title = tile.title,
                                        imageUrl = tile.imageUrl,
                                        iconFallback = tile.iconFallback,
                                        gradientBg = tile.gradientBg,
                                        onClick = tile.onClick,
                                        onPlayClick = tile.onPlayClick,
                                        onHoverChange = { isHovered ->
                                            if (isHovered) hoveredTileImageUrl = tile.imageUrl
                                            else if (hoveredTileImageUrl == tile.imageUrl) hoveredTileImageUrl = null
                                        },
                                        contextMenuItems = menuItems,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(cols - rowItems.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // Sleek Sign-In Banner (when not signed in)
            if (!auth.isSignedIn) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFF1F1F1F), Color(0xFF142A1C))
                            )
                        )
                        .border(1.dp, Color(0xFF2A2A2A), RoundedCornerShape(10.dp))
                        .padding(20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (auth.hasAnonymousCatalog) "Каталог Spotify готов — войди в аккаунт" else "Подключи аккаунт Spotify",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        Text(
                            text = "Поиск и воспроизведение уже работают. Добавь cookie sp_dc, чтобы увидеть персональные миксы, плейлисты и любимые треки.",
                            fontSize = 13.sp,
                            color = palette.textSecondary,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 6.dp),
                        ) {
                            listOf("Топ хиты", "Daft Punk", "Synthwave", "Lo-Fi Beats", "Рок-классика").forEach { tag ->
                                SpotifyPillChip(label = tag, selected = false, onClick = { onOpenSearch(tag) })
                            }
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.accent)
                            .clickable(onClick = onOpenSpotifyAuth)
                            .padding(horizontal = 22.dp, vertical = 12.dp),
                    ) {
                        Text("Войти в Spotify", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Loading Indicator
            if (homeLoading && feed == null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = palette.accent, strokeWidth = 2.dp)
                    Text("Загружаем персональную ленту…", color = palette.textSecondary, fontSize = 13.sp)
                }
            }

            // Spotify Personalized Shelves
            feed?.sections.orEmpty().forEach { section ->
                if (section.items.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            section.title?.takeIf { it.isNotBlank() }?.let { title ->
                                Text(
                                    text = title,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.textPrimary,
                                )
                            }
                            Text(
                                text = "Показать все",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textSecondary,
                                modifier = Modifier.clickable {
                                    onOpenSectionAll(section.title?.takeIf { it.isNotBlank() } ?: "Подборка", section.items)
                                },
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(section.items, key = { it.uri }) { item ->
                                when (item) {
                                    is SpotifyHomeFeedItem.Playlist -> SpotifyCard(
                                        title = item.name,
                                        subtitle = item.about,
                                        imageUrl = item.imageUrl,
                                        onClick = { onOpenPlaylist(item.id) },
                                        onPlayClick = { container.playSpotifyPlaylist(item.id, item.name) },
                                        contextMenuItems = listOf(
                                            "Открыть" to { onOpenPlaylist(item.id) },
                                            "Воспроизвести" to { container.playSpotifyPlaylist(item.id, item.name) },
                                        ),
                                    )
                                    is SpotifyHomeFeedItem.Album -> SpotifyCard(
                                        title = item.name,
                                        subtitle = item.artists.joinToString(", ") { it.name },
                                        imageUrl = item.imageUrl,
                                        onClick = { onOpenAlbum(item.id) },
                                        onPlayClick = { container.playSpotifyAlbum(item.id, item.name) },
                                        contextMenuItems = listOf(
                                            "Открыть" to { onOpenAlbum(item.id) },
                                            "Воспроизвести" to { container.playSpotifyAlbum(item.id, item.name) },
                                            "Моя волна" to {
                                                container.startWaveForAlbum(
                                                    item.id,
                                                    item.name,
                                                    item.artists.joinToString(", ") { it.name },
                                                )
                                            },
                                        ),
                                    )
                                    is SpotifyHomeFeedItem.Artist -> SpotifyCard(
                                        title = item.name,
                                        subtitle = "Исполнитель",
                                        imageUrl = item.imageUrl,
                                        circular = true,
                                        onClick = { onOpenArtist(item.id) },
                                        contextMenuItems = listOf(
                                            "Открыть страницу исполнителя" to { onOpenArtist(item.id) },
                                            "Моя волна" to { container.startWaveForArtist(item.id, item.name) },
                                        ),
                                    )
                                    else -> Unit
                                }
                            }
                        }
                    }
                }
            }

            // Local Library Section
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (tracks.isNotEmpty()) "Локальная библиотека (${tracks.size})" else "Локальные файлы",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFF2A2A2A))
                                .clickable {
                                    container.scope.launch(Dispatchers.IO) {
                                        container.platform.pickFolder("Выберите папку с музыкой")?.let(container::addMusicFolderAndScan)
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Text("Добавить папку", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            }
                        }
                        if (settings.musicFolders.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0xFF2A2A2A))
                                    .clickable(enabled = !scanning) { container.rescanLibrary() }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                    Text(if (scanning) "Сканирование…" else "Обновить", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                }
                            }
                        }
                    }
                }
                if (tracks.isNotEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().height((minOf(tracks.size, 8) * 56 + 44).dp)) {
                        TrackTable(
                            tracks = tracks.take(8),
                            container = container,
                            playlists = playlists,
                            contextTitle = "Локальная библиотека",
                            onOpenArtist = onOpenArtist,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    container: AppContainer,
    initialFilter: LibraryFilter = LibraryFilter.ALL,
    initialTab: Int? = null,
    title: String = "Моя медиатека",
    onOpenAlbum: (String) -> Unit = {},
    onOpenArtist: (String) -> Unit = {},
    onOpenPlaylist: (String) -> Unit = {},
    onOpenLocalPlaylist: (String) -> Unit = {},
    onCreatePlaylist: () -> Unit = {},
) {
    val auth by container.spotifyAuthState.collectAsState()
    val localTracks by container.libraryRepository.tracks.collectAsState()
    val downloads by container.downloadManager.downloadedEntries.collectAsState()
    val spotifyLiked by container.spotifyLikedTracks.collectAsState()
    val spotifyLikedTotal by container.spotifyLikedTotal.collectAsState()
    val spotifyLikedHasMore by container.spotifyLikedHasMore.collectAsState()
    val loadingMoreLiked by container.loadingMoreLiked.collectAsState()
    val spotifyAlbums by container.spotifyAlbums.collectAsState()
    val spotifyArtists by container.spotifyArtists.collectAsState()
    val spotifyPlaylists by container.spotifyPlaylists.collectAsState()
    val playlists by container.libraryRepository.playlists.collectAsState()
    val externalLib by container.externalLibrary.collectAsState()
    val servicesState by container.streamingServices.state.collectAsState()
    val palette = LocalSpotishitPalette.current

    val hasPersonalServers = servicesState.isConnected(com.music.spotui.desktop.streaming.StreamingServiceId.JELLYFIN) ||
        servicesState.isConnected(com.music.spotui.desktop.streaming.StreamingServiceId.SUBSONIC) ||
        servicesState.isConnected(com.music.spotui.desktop.streaming.StreamingServiceId.PLEX) ||
        externalLib.personalServerTracks.isNotEmpty()
    val hasExternalServices = servicesState.isConnected(com.music.spotui.desktop.streaming.StreamingServiceId.YANDEX_MUSIC) ||
        servicesState.isConnected(com.music.spotui.desktop.streaming.StreamingServiceId.DEEZER) ||
        servicesState.isConnected(com.music.spotui.desktop.streaming.StreamingServiceId.TIDAL) ||
        servicesState.isConnected(com.music.spotui.desktop.streaming.StreamingServiceId.APPLE_MUSIC) ||
        externalLib.serviceTracks.isNotEmpty()

    var query by remember { mutableStateOf("") }
    var filter by remember(initialFilter) { mutableStateOf(initialFilter) }
    var libTab by remember(initialFilter, initialTab, auth.isSignedIn) {
        mutableStateOf(
            when {
                initialTab != null -> initialTab
                initialFilter == LibraryFilter.LIKED && auth.isSignedIn && spotifyLiked.isNotEmpty() -> 1
                else -> 0
            }
        )
    }

    val downloadedTracks = remember(downloads) { downloads.map { it.track } }
    val activeSourceTracks = when (libTab) {
        1 -> spotifyLiked
        4 -> downloadedTracks
        6 -> externalLib.personalServerTracks
        7 -> externalLib.serviceTracks
        else -> localTracks
    }
    val filtered = remember(activeSourceTracks, query, filter, libTab) {
        activeSourceTracks.filter { t ->
            val matchesFilter = if (libTab in listOf(1, 4, 6, 7)) true else when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.LIKED -> t.liked
                LibraryFilter.LOSSLESS -> t.lossless
            }
            val q = query.trim()
            val matchesQuery = q.isEmpty() ||
                t.title.contains(q, ignoreCase = true) ||
                t.artist.contains(q, ignoreCase = true) ||
                t.album.contains(q, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    val totalPlaylistsCount = spotifyPlaylists.size + playlists.size
    val subtitleText = when (libTab) {
        2 -> "${spotifyAlbums.size} альб."
        3 -> "${spotifyArtists.size} исп."
        5 -> "$totalPlaylistsCount плейлист."
        else -> "${filtered.size} трек."
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header with Spotify gradient
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            if (initialFilter == LibraryFilter.LIKED) Color(0xFF45248E) else Color(0xFF282828),
                            palette.surface,
                        )
                    )
                )
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                if (initialFilter == LibraryFilter.LIKED) {
                    Box(
                        modifier = Modifier
                            .size(120.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF450AF5), Color(0xFFC4EFD9)))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.size(54.dp))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (initialFilter == LibraryFilter.LIKED) "ПЛЕЙЛИСТ" else "МЕДИАТЕКА",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    Text(title, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    Text(subtitleText, fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f))
                }
            }
            if (libTab in listOf(0, 1, 4, 6, 7) && filtered.isNotEmpty()) {
                SpotifyPlayFab(
                    isPlaying = false,
                    size = 52.dp,
                    onClick = { container.playFromList(filtered, 0, contextTitle = title) },
                )
            } else if (libTab == 5) {
                SpotifyPrimaryPillButton(
                    text = "Создать плейлист",
                    icon = Icons.Default.Add,
                    onClick = onCreatePlaylist,
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Source pills
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SpotifyPillChip(label = "Локальные (${localTracks.size})", selected = libTab == 0, onClick = { libTab = 0 })
                SpotifyPillChip(label = "Загрузки (${downloads.size})", selected = libTab == 4, onClick = { libTab = 4 })
                if (auth.isSignedIn) {
                    val likedLabel = if (spotifyLikedTotal > spotifyLiked.size) {
                        "Spotify (${spotifyLiked.size}/$spotifyLikedTotal)"
                    } else "Spotify (${spotifyLiked.size})"
                    SpotifyPillChip(label = likedLabel, selected = libTab == 1, onClick = { libTab = 1 })
                    SpotifyPillChip(label = "Альбомы (${spotifyAlbums.size})", selected = libTab == 2, onClick = { libTab = 2 })
                    SpotifyPillChip(label = "Исполнители (${spotifyArtists.size})", selected = libTab == 3, onClick = { libTab = 3 })
                }
                SpotifyPillChip(label = "Плейлисты ($totalPlaylistsCount)", selected = libTab == 5, onClick = { libTab = 5 })
                if (hasPersonalServers) {
                    SpotifyPillChip(
                        label = "Медиасерверы (${externalLib.personalServerTracks.size})",
                        selected = libTab == 6,
                        onClick = { libTab = 6 },
                    )
                }
                if (hasExternalServices) {
                    SpotifyPillChip(
                        label = "Сервисы (${externalLib.serviceTracks.size})",
                        selected = libTab == 7,
                        onClick = { libTab = 7 },
                    )
                }
            }

            when (libTab) {
                2 -> {
                    if (spotifyAlbums.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("Сохранённых альбомов пока нет.", color = palette.textSecondary, fontSize = 14.sp)
                        }
                    } else {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                spotifyAlbums.forEach { album ->
                                    SpotifyCard(
                                        title = album.name,
                                        subtitle = album.artists.joinToString(", ") { it.name },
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
                3 -> {
                    if (spotifyArtists.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("Подписок на исполнителей пока нет.", color = palette.textSecondary, fontSize = 14.sp)
                        }
                    } else {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                spotifyArtists.forEach { artist ->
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
                5 -> {
                    if (spotifyPlaylists.isEmpty() && playlists.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("Плейлистов пока нет.", color = palette.textSecondary, fontSize = 14.sp)
                                SpotifyPrimaryPillButton(
                                    text = "Создать плейлист",
                                    icon = Icons.Default.Add,
                                    onClick = onCreatePlaylist,
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                spotifyPlaylists.forEach { pl ->
                                    SpotifyCard(
                                        title = pl.name,
                                        subtitle = "Spotify · ${pl.owner?.displayName ?: auth.user?.displayName ?: "Плейлист"}",
                                        imageUrl = pl.images.bestUrl(),
                                        onClick = { onOpenPlaylist(pl.id) },
                                    )
                                }
                                playlists.forEach { pl ->
                                    SpotifyCard(
                                        title = pl.name,
                                        subtitle = "Локальный · ${pl.trackIds.size} трек.",
                                        imageUrl = null,
                                        onClick = { onOpenLocalPlaylist(pl.id) },
                                    )
                                }
                            }
                        }
                    }
                }
                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Фильтр по названию, исполнителю, альбому…") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.weight(1f).trackTextInputFocus(),
                        )
                        if (libTab == 0) {
                            LibraryFilter.entries.forEach { f ->
                                SpotifyPillChip(
                                    label = f.label,
                                    selected = filter == f,
                                    onClick = { filter = f },
                                )
                            }
                        } else if (libTab == 6 || libTab == 7) {
                            val srcs = if (libTab == 6) externalLib.personalServerSources else externalLib.serviceSources
                            if (srcs.isNotEmpty()) {
                                Text(
                                    text = srcs.joinToString(" · "),
                                    color = palette.textSecondary,
                                    fontSize = 12.sp,
                                )
                            }
                            SpotifyOutlinedPillButton(
                                text = if (externalLib.loading) "Обновление…" else "Обновить",
                                onClick = { if (!externalLib.loading) container.refreshExternalLibrary() },
                            )
                        }
                    }
                    if ((libTab == 6 || libTab == 7) && filtered.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (externalLib.loading) {
                                    "Загрузка треков из подключённых источников…"
                                } else {
                                    "Пока нет треков. Проверьте подключение в «Стриминговые сервисы» и нажмите «Обновить»."
                                },
                                color = palette.textSecondary,
                                fontSize = 14.sp,
                            )
                        }
                    } else {
                        TrackTable(
                            tracks = filtered,
                            container = container,
                            playlists = playlists,
                            contextTitle = title,
                            onOpenArtist = onOpenArtist,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (libTab == 1 && spotifyLikedHasMore) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .border(1.dp, Color(0xFF727272), RoundedCornerShape(50))
                                    .clickable(enabled = !loadingMoreLiked) { container.loadMoreSpotifyLikedSongs() }
                                    .padding(horizontal = 20.dp, vertical = 8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (loadingMoreLiked) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = palette.accent)
                                    }
                                    Text(
                                        if (loadingMoreLiked) "Загрузка…" else "Загрузить ещё (${spotifyLikedTotal - spotifyLiked.size})",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistDetailScreen(
    playlist: Playlist,
    container: AppContainer,
    onDeleted: () -> Unit,
) {
    val allTracks by container.libraryRepository.tracks.collectAsState()
    val playlists by container.libraryRepository.playlists.collectAsState()
    val palette = LocalSpotishitPalette.current
    val trackMap = remember(allTracks) { allTracks.associateBy { it.id } }
    val resolvedTracks = remember(playlist.trackIds, trackMap) {
        playlist.trackIds.mapNotNull { trackMap[it] }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0xFF333333), palette.surface)))
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("ЛОКАЛЬНЫЙ ПЛЕЙЛИСТ", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text(playlist.name, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text("${resolvedTracks.size} трек.", fontSize = 13.sp, color = palette.textSecondary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (resolvedTracks.isNotEmpty()) {
                    SpotifyPlayFab(
                        isPlaying = false,
                        size = 52.dp,
                        onClick = { container.playFromList(resolvedTracks, 0, contextTitle = playlist.name) },
                    )
                    SpotifyPillChip(
                        label = "Похожие",
                        selected = false,
                        onClick = { container.startWaveForPlaylist(playlist.name, resolvedTracks) },
                    )
                }
                IconButton(
                    onClick = {
                        container.scope.launch { container.libraryRepository.deletePlaylist(playlist.id) }
                        onDeleted()
                    },
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Удалить плейлист", tint = palette.textSecondary)
                }
            }
        }

        TrackTable(
            tracks = resolvedTracks,
            container = container,
            playlists = playlists,
            contextTitle = playlist.name,
            onRemoveFromPlaylist = { track ->
                container.scope.launch { container.libraryRepository.removeTrackFromPlaylist(playlist.id, track.id) }
            },
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
        )
    }
}

@Composable
fun CreatePlaylistDialog(
    canSaveToSpotify: Boolean = false,
    onDismiss: () -> Unit,
    onCreate: (name: String, saveToSpotify: Boolean) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    var name by remember { mutableStateOf("") }
    var saveToSpotify by remember(canSaveToSpotify) { mutableStateOf(canSaveToSpotify) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceRaised,
        shape = RoundedCornerShape(12.dp),
        title = {
            Text(
                "Новый плейлист",
                color = palette.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название плейлиста") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                )
                if (canSaveToSpotify) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Создать в аккаунте Spotify", color = palette.textPrimary, fontSize = 13.sp)
                        SpotifySwitch(
                            checked = saveToSpotify,
                            onCheckedChange = { saveToSpotify = it },
                        )
                    }
                }
            }
        },
        confirmButton = {
            SpotifyPrimaryPillButton(
                text = "Создать",
                enabled = name.isNotBlank(),
                onClick = {
                    if (name.isNotBlank()) onCreate(name.trim(), saveToSpotify)
                    onDismiss()
                },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = palette.textSecondary, fontWeight = FontWeight.Medium)
            }
        },
    )
}

@Composable
fun HomeSectionGridScreen(
    title: String,
    items: List<SpotifyHomeFeedItem>,
    container: AppContainer,
    onOpenPlaylist: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
) {
    val palette = LocalSpotishitPalette.current

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 180.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f),
        ) {
            gridItems(items, key = { it.uri }) { item ->
                when (item) {
                    is SpotifyHomeFeedItem.Playlist -> SpotifyCard(
                        title = item.name,
                        subtitle = item.about,
                        imageUrl = item.imageUrl,
                        onClick = { onOpenPlaylist(item.id) },
                        onPlayClick = { container.playSpotifyPlaylist(item.id, item.name) },
                        contextMenuItems = listOf(
                            "Открыть" to { onOpenPlaylist(item.id) },
                            "Воспроизвести" to { container.playSpotifyPlaylist(item.id, item.name) },
                        ),
                    )
                    is SpotifyHomeFeedItem.Album -> SpotifyCard(
                        title = item.name,
                        subtitle = item.artists.joinToString(", ") { it.name },
                        imageUrl = item.imageUrl,
                        onClick = { onOpenAlbum(item.id) },
                        onPlayClick = { container.playSpotifyAlbum(item.id, item.name) },
                        contextMenuItems = listOf(
                            "Открыть" to { onOpenAlbum(item.id) },
                            "Воспроизвести" to { container.playSpotifyAlbum(item.id, item.name) },
                            "Моя волна" to {
                                container.startWaveForAlbum(
                                    item.id,
                                    item.name,
                                    item.artists.joinToString(", ") { it.name },
                                )
                            },
                        ),
                    )
                    is SpotifyHomeFeedItem.Artist -> SpotifyCard(
                        title = item.name,
                        subtitle = "Исполнитель",
                        imageUrl = item.imageUrl,
                        circular = true,
                        onClick = { onOpenArtist(item.id) },
                        contextMenuItems = listOf(
                            "Открыть страницу исполнителя" to { onOpenArtist(item.id) },
                            "Моя волна" to { container.startWaveForArtist(item.id, item.name) },
                        ),
                    )
                    else -> Unit
                }
            }
        }
    }
}

@Composable
fun TrackTable(
    tracks: List<Track>,
    container: AppContainer,
    playlists: List<Playlist>,
    contextTitle: String? = null,
    onOpenArtist: ((String) -> Unit)? = null,
    onRemoveFromPlaylist: ((Track) -> Unit)? = null,
    onMoveUp: ((Int) -> Unit)? = null,
    onMoveDown: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val currentTrackId by container.currentTrackId.collectAsState()
    val likedTrackIds by container.likedTrackIds.collectAsState()
    val downloads by container.downloadManager.downloadedEntries.collectAsState()
    val dlStates by container.downloadManager.taskStates.collectAsState()
    val spotifyPlaylists by container.spotifyPlaylists.collectAsState()
    val authState by container.spotifyAuthState.collectAsState()
    val downloadedIds = remember(downloads) { downloads.map { it.track.id }.toSet() }
    val palette = LocalSpotishitPalette.current
    val density = LocalDensity.current

    Column(modifier = modifier.fillMaxWidth()) {
        // Spotify-style Table Column Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("#", fontSize = 12.sp, color = palette.textSecondary, modifier = Modifier.width(24.dp))
            Text("Название", fontSize = 12.sp, color = palette.textSecondary, modifier = Modifier.weight(1.7f))
            Text("Альбом", fontSize = 12.sp, color = palette.textSecondary, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(68.dp))
            Icon(Icons.Default.Schedule, contentDescription = "Длительность", tint = palette.textSecondary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(34.dp))
        }
        HorizontalDivider(color = palette.outline.copy(alpha = 0.6f), thickness = 1.dp)

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(tracks, key = { idx, t -> "${t.id}-$idx" }) { idx, track ->
                val isCurrent = currentTrackId == track.id
                val isLiked = track.id in likedTrackIds || track.liked
                val interactionSource = remember { MutableInteractionSource() }
                val hovered by interactionSource.collectIsHoveredAsState()
                var menuOpen by remember { mutableStateOf(false) }
                var menuOffset by remember { mutableStateOf(DpOffset.Zero) }

                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (hovered) palette.surfaceSoft else Color.Transparent)
                            .hoverable(interactionSource)
                            .onRightClickAt { pos ->
                                menuOffset = with(density) { DpOffset(pos.x.toDp(), pos.y.toDp() - 54.dp) }
                                menuOpen = true
                            }
                            .clickable { container.playFromList(tracks, idx, contextTitle = contextTitle) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(modifier = Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                            if (hovered) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = "Воспроизвести",
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Text(
                                    text = "${idx + 1}",
                                    fontSize = 13.sp,
                                    color = if (isCurrent) palette.accent else palette.textSecondary,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.weight(1.7f),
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
                                    text = track.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isCurrent) palette.accent else palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track.displayArtist,
                                    fontSize = 12.sp,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = if (onOpenArtist != null && !track.spotifyArtistId.isNullOrBlank()) {
                                        Modifier.clickable { onOpenArtist(track.spotifyArtistId!!) }
                                    } else Modifier,
                                )
                            }
                        }

                        Text(
                            text = track.displayAlbum,
                            fontSize = 13.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )

                        // Download status / Wave / Like (+)
                        Row(
                            modifier = Modifier.width(96.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val isDownloaded = track.id in downloadedIds
                            val dlState = dlStates[track.id]
                            if (dlState is DownloadTaskState.Downloading || dlState is DownloadTaskState.Queued) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = palette.accent)
                                Spacer(Modifier.width(6.dp))
                            } else if (isDownloaded) {
                                Icon(
                                    imageVector = Icons.Default.DownloadDone,
                                    contentDescription = "Доступно офлайн",
                                    tint = palette.accent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                            }

                            if (hovered) {
                                IconButton(
                                    onClick = { container.startWaveForTrack(track) },
                                    modifier = Modifier.size(26.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoFixHigh,
                                        contentDescription = "Моя волна по треку",
                                        tint = palette.accent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Spacer(Modifier.width(2.dp))
                            }

                            if (hovered || isLiked) {
                                SpotifyAddCircleButton(
                                    saved = isLiked,
                                    onClick = { container.toggleLike(track) },
                                    size = 18.dp,
                                )
                            }
                        }

                        Text(
                            text = formatDuration(track.durationMs),
                            fontSize = 12.sp,
                            color = palette.textSecondary,
                            modifier = Modifier.width(42.dp),
                        )

                        Box(modifier = Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                            if (hovered || menuOpen) {
                                IconButton(
                                    onClick = {
                                        menuOffset = DpOffset.Zero
                                        menuOpen = true
                                    },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Default.MoreHoriz, contentDescription = "Ещё", tint = palette.textPrimary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        offset = menuOffset,
                        containerColor = palette.surfaceRaised,
                    ) {
                        DropdownMenuItem(
                            text = { Text("Воспроизвести", color = palette.textPrimary) },
                            leadingIcon = { Icon(Icons.Default.PlayArrow, null, tint = palette.textPrimary) },
                            onClick = {
                                container.playFromList(tracks, idx, contextTitle = contextTitle)
                                menuOpen = false
                            },
                        )
                        if (onOpenArtist != null && !track.spotifyArtistId.isNullOrBlank()) {
                            DropdownMenuItem(
                                text = { Text("Перейти к исполнителю", color = palette.textPrimary) },
                                leadingIcon = { Icon(Icons.Default.Radio, null, tint = palette.textPrimary) },
                                onClick = {
                                    onOpenArtist(track.spotifyArtistId!!)
                                    menuOpen = false
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Включить следующим", color = palette.textPrimary) },
                            leadingIcon = { Icon(Icons.Default.PlayArrow, null, tint = palette.textPrimary) },
                            onClick = {
                                container.queueController.playNext(track)
                                container.showToast("«${track.title}» прозвучит следующим")
                                menuOpen = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Добавить в очередь", color = palette.textPrimary) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = palette.textPrimary) },
                            onClick = {
                                container.queueController.addToQueue(track)
                                container.showToast("«${track.title}» добавлен в очередь")
                                menuOpen = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Моя волна по треку", color = palette.textPrimary) },
                            leadingIcon = { Icon(Icons.Default.AutoFixHigh, null, tint = palette.accent) },
                            onClick = {
                                container.startWaveForTrack(track)
                                menuOpen = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Поделиться ссылкой", color = palette.textPrimary) },
                            leadingIcon = { Icon(Icons.Default.Share, null, tint = palette.textPrimary) },
                            onClick = {
                                container.shareTrack(track)
                                menuOpen = false
                            },
                        )
                        if (track.sourceType != TrackSourceType.LOCAL) {
                            if (track.id in downloadedIds) {
                                DropdownMenuItem(
                                    text = { Text("Удалить из офлайна", color = palette.textPrimary) },
                                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = palette.textPrimary) },
                                    onClick = {
                                        container.downloadManager.deleteDownload(track.id)
                                        menuOpen = false
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("Скачать для офлайна", color = palette.textPrimary) },
                                    leadingIcon = { Icon(Icons.Default.Download, null, tint = palette.textPrimary) },
                                    onClick = {
                                        container.downloadManager.enqueueDownload(track)
                                        menuOpen = false
                                    },
                                )
                            }
                        }
                        if (!track.spotifyTrackId.isNullOrBlank() && authState.isSignedIn) {
                            spotifyPlaylists.take(10).forEach { spPl ->
                                DropdownMenuItem(
                                    text = { Text("Spotify: добавить в «${spPl.name}»", color = palette.textPrimary) },
                                    leadingIcon = { Icon(Icons.Default.Add, null, tint = palette.textPrimary) },
                                    onClick = {
                                        container.addTrackToSpotifyPlaylist(spPl, track)
                                        menuOpen = false
                                    },
                                )
                            }
                        }
                        playlists.forEach { pl ->
                            DropdownMenuItem(
                                text = { Text("Добавить в «${pl.name}»", color = palette.textPrimary) },
                                leadingIcon = { Icon(Icons.Default.Add, null, tint = palette.textPrimary) },
                                onClick = {
                                    container.scope.launch { container.libraryRepository.addTrackToPlaylist(pl.id, track.id) }
                                    container.showToast("Добавлено в «${pl.name}»")
                                    menuOpen = false
                                },
                            )
                        }
                        if (onMoveUp != null && idx > 0) {
                            DropdownMenuItem(
                                text = { Text("Переместить вверх", color = palette.textPrimary) },
                                leadingIcon = { Icon(Icons.Default.KeyboardArrowUp, null, tint = palette.textPrimary) },
                                onClick = {
                                    onMoveUp(idx)
                                    menuOpen = false
                                },
                            )
                        }
                        if (onMoveDown != null && idx < tracks.lastIndex) {
                            DropdownMenuItem(
                                text = { Text("Переместить вниз", color = palette.textPrimary) },
                                leadingIcon = { Icon(Icons.Default.KeyboardArrowDown, null, tint = palette.textPrimary) },
                                onClick = {
                                    onMoveDown(idx)
                                    menuOpen = false
                                },
                            )
                        }
                        if (onRemoveFromPlaylist != null) {
                            DropdownMenuItem(
                                text = { Text("Удалить из плейлиста", color = palette.textPrimary) },
                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = palette.textPrimary) },
                                onClick = {
                                    onRemoveFromPlaylist(track)
                                    menuOpen = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "--:--"
    val totalSec = ms / 1000L
    val m = totalSec / 60L
    val s = totalSec % 60L
    return "%d:%02d".format(m, s)
}
