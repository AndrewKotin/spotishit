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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.spotify.models.SpotifyAlbum
import com.metrolist.spotify.models.SpotifyArtist
import com.metrolist.spotify.models.SpotifyHomeFeedItem
import com.metrolist.spotify.models.SpotifyPlaylist
import com.music.spotui.desktop.audio.karaoke.KaraokeMode
import com.music.spotui.desktop.domain.model.CoverShape
import com.music.spotui.desktop.domain.model.PlaybackSnapshot
import com.music.spotui.desktop.domain.model.PlaybackStatus
import com.music.spotui.desktop.domain.model.Playlist
import com.music.spotui.desktop.domain.model.QueueState
import com.music.spotui.desktop.domain.model.RepeatMode
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.state.FfmpegStatus
import com.music.spotui.desktop.state.UpdateCheckState
import com.music.spotui.desktop.streaming.SpotifyAuthState
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.AdaptiveMeshBackdrop
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.KaraokeControlBar
import com.music.spotui.desktop.ui.components.NerdStatsOverlay
import com.music.spotui.desktop.ui.components.SpotifyAddCircleButton
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.components.SpotifySlimSlider
import com.music.spotui.desktop.ui.components.rememberArtworkColor
import com.music.spotui.desktop.ui.components.rememberArtworkPalette
import com.music.spotui.desktop.ui.components.trackTextInputFocus
import com.music.spotui.desktop.ui.lyrics.StudioLyricsView
import com.music.spotui.desktop.ui.screens.AiPlaylistBuilderScreen
import com.music.spotui.desktop.ui.screens.AudioStudioScreen
import com.music.spotui.desktop.ui.screens.AudiobooksScreen
import com.music.spotui.desktop.ui.screens.CreatePlaylistDialog
import com.music.spotui.desktop.ui.screens.DiscoverReelsScreen
import com.music.spotui.desktop.ui.screens.ExtensionsScreen
import com.music.spotui.desktop.ui.screens.HomeScreen
import com.music.spotui.desktop.ui.screens.HomeSectionGridScreen
import com.music.spotui.desktop.ui.screens.LibraryFilter
import com.music.spotui.desktop.ui.screens.LibraryScreen
import com.music.spotui.desktop.ui.screens.NewReleasesScreen
import com.music.spotui.desktop.ui.screens.PlaylistDetailScreen
import com.music.spotui.desktop.ui.screens.PodcastsScreen
import com.music.spotui.desktop.ui.screens.SearchScreen
import com.music.spotui.desktop.ui.screens.SettingsScreen
import com.music.spotui.desktop.ui.screens.SleepTimerDialog
import com.music.spotui.desktop.ui.screens.SongMeaningDialog
import com.music.spotui.desktop.ui.screens.SpotifyAlbumDetailScreen
import com.music.spotui.desktop.ui.screens.SpotifyArtistDetailScreen
import com.music.spotui.desktop.ui.screens.SpotifyAuthDialog
import com.music.spotui.desktop.ui.screens.SpotifyOutlinedPillButton
import com.music.spotui.desktop.ui.screens.SpotifyPlaylistDetailScreen
import com.music.spotui.desktop.ui.screens.SpotifyPrimaryPillButton
import com.music.spotui.desktop.ui.screens.StatsScreen
import com.music.spotui.desktop.ui.screens.WrappedScreen
import com.music.spotui.desktop.ui.screens.formatDuration
import java.awt.Desktop
import java.net.URI
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class KeyboardCommand {
    OpenSearch,
    ToggleFullscreenLyrics,
    ExitFullscreenLyrics,
    OpenCenterLyrics,
    OpenAudioStudio,
    ToggleNerdStats,
}

sealed interface NavDestination {
    data object Home : NavDestination
    data object Search : NavDestination
    data object Library : NavDestination
    data object Liked : NavDestination
    data object NewReleases : NavDestination
    data object Podcasts : NavDestination
    data object Audiobooks : NavDestination
    data object Wrapped : NavDestination
    data object DiscoverReels : NavDestination
    data object AiPlaylistBuilder : NavDestination
    data object CenterLyrics : NavDestination
    data class SectionGridView(val title: String, val items: List<SpotifyHomeFeedItem>) : NavDestination
    data object AudioStudio : NavDestination
    data object Stats : NavDestination
    data object Extensions : NavDestination
    data object Settings : NavDestination
    data class LocalPlaylistView(val playlistId: String) : NavDestination
    data class SpotifyPlaylistView(val playlistId: String) : NavDestination
    data class SpotifyAlbumView(val albumId: String) : NavDestination
    data class SpotifyArtistView(val artistId: String) : NavDestination
}

private enum class SidebarChip(val label: String) {
    PLAYLISTS("Плейлисты"),
    ARTISTS("Исполнители"),
    ALBUMS("Альбомы"),
    LOCAL("Локальные"),
}

@Composable
fun DesktopShell(
    container: AppContainer,
    keyboardCommands: SharedFlow<KeyboardCommand>? = null,
) {
    val palette = LocalSpotishitPalette.current
    val authState by container.spotifyAuthState.collectAsState()
    val localTracks by container.libraryRepository.tracks.collectAsState()
    val localPlaylists by container.libraryRepository.playlists.collectAsState()
    val downloads by container.downloadManager.downloadedEntries.collectAsState()
    val spotifyPlaylists by container.spotifyPlaylists.collectAsState()
    val spotifyArtists by container.spotifyArtists.collectAsState()
    val spotifyAlbums by container.spotifyAlbums.collectAsState()
    val spotifyLikedTotal by container.spotifyLikedTotal.collectAsState()
    val spotifyLikedTracks by container.spotifyLikedTracks.collectAsState()
    val currentTrack by container.currentTrack.collectAsState()
    val activeSourceLabel by container.activeSourceLabel.collectAsState()
    val likedTrackIds by container.likedTrackIds.collectAsState()
    val contextTitle by container.currentContextTitle.collectAsState()
    val queue by container.queueState.collectAsState()
    val lyrics by container.currentLyrics.collectAsState()
    val lyricsLoading by container.lyricsLoading.collectAsState()
    val lyricsOffsetNudgeMs by container.lyricsOffsetNudgeMs.collectAsState()
    val artistOverview by container.currentArtistOverview.collectAsState()
    val albumDetails by container.currentAlbumDetails.collectAsState()
    val settings by container.settingsRepository.settings.collectAsState()
    val toast by container.toastMessage.collectAsState()
    val ffmpegStatus by container.ffmpegBootstrap.status.collectAsState()
    val updateState by container.updateChecker.state.collectAsState()
    val sleepTimerState by container.sleepTimer.state.collectAsState()
    val currentHeatmap by container.currentTrackHeatmap.collectAsState()
    val karaokeState by container.karaokeState.collectAsState()
    val isOnline by container.networkMonitor.isOnline.collectAsState()
    val isPlaying by remember {
        container.playbackSnapshot.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsState(initial = false)
    var showUpdateDialog by remember { mutableStateOf(false) }
    var showNerdStats by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showMeaningDialog by remember { mutableStateOf(false) }

    var destination by remember { mutableStateOf<NavDestination>(NavDestination.Home) }
    val backStack = remember { mutableStateListOf<NavDestination>() }
    val forwardStack = remember { mutableStateListOf<NavDestination>() }

    var globalSearchQuery by remember { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }

    var sidebarCollapsed by remember { mutableStateOf(false) }
    var rightPanelMode by remember { mutableStateOf<RightPanelMode?>(RightPanelMode.NOW_PLAYING) }
    var fullscreenPlayer by remember { mutableStateOf(false) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var showSpotifyAuth by remember { mutableStateOf(false) }

    fun navigate(next: NavDestination) {
        if (next == destination) return
        backStack.add(destination)
        if (backStack.size > 40) backStack.removeAt(0)
        forwardStack.clear()
        destination = next
    }

    fun goBack() {
        if (backStack.isEmpty()) return
        forwardStack.add(destination)
        destination = backStack.removeAt(backStack.lastIndex)
    }

    fun goForward() {
        if (forwardStack.isEmpty()) return
        backStack.add(destination)
        destination = forwardStack.removeAt(forwardStack.lastIndex)
    }

    fun toggleDestination(target: NavDestination) {
        if (destination == target) {
            if (backStack.isNotEmpty()) goBack() else navigate(NavDestination.Home)
        } else {
            navigate(target)
        }
    }

    fun openSearchWithQuery(q: String) {
        globalSearchQuery = q
        navigate(NavDestination.Search)
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(3_600)
            container.clearToast()
        }
    }

    LaunchedEffect(keyboardCommands) {
        keyboardCommands?.collect { cmd ->
            when (cmd) {
                KeyboardCommand.OpenSearch -> {
                    navigate(NavDestination.Search)
                    runCatching { searchFocusRequester.requestFocus() }
                }
                KeyboardCommand.ToggleFullscreenLyrics -> {
                    if (currentTrack != null) fullscreenPlayer = !fullscreenPlayer
                }
                KeyboardCommand.ExitFullscreenLyrics -> fullscreenPlayer = false
                KeyboardCommand.OpenCenterLyrics -> navigate(NavDestination.CenterLyrics)
                KeyboardCommand.OpenAudioStudio -> navigate(NavDestination.AudioStudio)
                KeyboardCommand.ToggleNerdStats -> showNerdStats = !showNerdStats
            }
        }
    }

    val likedCount = if (authState.isSignedIn) maxOf(spotifyLikedTotal, spotifyLikedTracks.size) else localTracks.count { it.liked }
    val currentTrackLiked = currentTrack?.let { it.id in likedTrackIds || it.liked } ?: false
    val dspActive = settings.audio.equalizer.enabled || settings.audio.effect.isActive

    Box(modifier = Modifier.fillMaxSize().background(palette.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Global Spotify Top Bar
            SpotifyTopBar(
                current = destination,
                canGoBack = backStack.isNotEmpty(),
                canGoForward = forwardStack.isNotEmpty(),
                searchQuery = globalSearchQuery,
                searchFocusRequester = searchFocusRequester,
                authState = authState,
                dspActive = dspActive,
                availableUpdateVersion = (updateState as? UpdateCheckState.UpdateAvailable)?.latestVersion,
                onOpenUpdateDialog = { showUpdateDialog = true },
                onLogoClick = { navigate(NavDestination.Home) },
                onBack = ::goBack,
                onForward = ::goForward,
                onHome = { navigate(NavDestination.Home) },
                onSearchQueryChange = { q ->
                    globalSearchQuery = q
                    if (destination != NavDestination.Search) {
                        navigate(NavDestination.Search)
                    }
                },
                onSearchClick = {
                    if (destination != NavDestination.Search) {
                        navigate(NavDestination.Search)
                    }
                },
                onBrowseClick = { navigate(NavDestination.Library) },
                onOpenAudioStudio = { toggleDestination(NavDestination.AudioStudio) },
                onOpenNewReleases = { toggleDestination(NavDestination.NewReleases) },
                onOpenStats = { toggleDestination(NavDestination.Stats) },
                onOpenExtensions = { toggleDestination(NavDestination.Extensions) },
                onOpenSettings = { toggleDestination(NavDestination.Settings) },
                onOpenAccount = { showSpotifyAuth = true },
            )

            // Compact FFmpeg Bootstrap Banner when downloading / missing / failed
            FfmpegStatusBanner(
                status = ffmpegStatus,
                onInstallClick = { container.ffmpegBootstrap.startDownloadAndInstall() },
            )

            // Network connectivity & Offline Mode banner
            if (!isOnline || settings.offlineMode) {
                NetworkOfflineBanner(
                    isOnline = isOnline,
                    offlineMode = settings.offlineMode,
                    onRecheck = {
                        container.networkMonitor.recheckNow { online ->
                            container.showToast(if (online) "Соединение с интернетом восстановлено" else "Сеть по-прежнему недоступна")
                        }
                    },
                    onDisableOfflineMode = {
                        container.updateSettings { it.copy(offlineMode = false) }
                        container.showToast("Онлайн-режим восстановлен")
                    },
                    onOpenDownloads = { navigate(NavDestination.Library) },
                )
            }

            // 2. Main 3-Pane Floating Row
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Left Panel: «Моя медиатека»
                SpotifyLibrarySidebar(
                    collapsed = sidebarCollapsed,
                    current = destination,
                    authState = authState,
                    likedCount = likedCount,
                    localTracksCount = localTracks.size,
                    downloadsCount = downloads.size,
                    localPlaylists = localPlaylists,
                    spotifyPlaylists = spotifyPlaylists,
                    spotifyArtists = spotifyArtists,
                    spotifyAlbums = spotifyAlbums,
                    onToggleCollapse = { sidebarCollapsed = !sidebarCollapsed },
                    onCreatePlaylist = { showCreatePlaylist = true },
                    onSelect = ::navigate,
                )

                // Center Floating Viewport
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surface),
                ) {
                    when (val dest = destination) {
                        NavDestination.Home -> HomeScreen(
                            container = container,
                            onOpenSpotifyAuth = { showSpotifyAuth = true },
                            onOpenSearch = ::openSearchWithQuery,
                            onOpenLiked = { navigate(NavDestination.Liked) },
                            onOpenLibrary = { navigate(NavDestination.Library) },
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onOpenPlaylist = { id -> navigate(NavDestination.SpotifyPlaylistView(id)) },
                            onOpenLocalPlaylist = { id -> navigate(NavDestination.LocalPlaylistView(id)) },
                            onOpenSectionAll = { title, items -> navigate(NavDestination.SectionGridView(title, items)) },
                        )
                        is NavDestination.SectionGridView -> HomeSectionGridScreen(
                            title = dest.title,
                            items = dest.items,
                            container = container,
                            onOpenPlaylist = { id -> navigate(NavDestination.SpotifyPlaylistView(id)) },
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                        )
                        NavDestination.CenterLyrics -> CenterLyricsDestination(
                            container = container,
                            lyrics = lyrics,
                            lyricsLoading = lyricsLoading,
                            lyricsOffsetNudgeMs = lyricsOffsetNudgeMs,
                            fontScale = settings.lyricsFontScale,
                            onOpenFullscreen = { fullscreenPlayer = true },
                            onOpenMeaning = { if (currentTrack != null) showMeaningDialog = true },
                        )
                        NavDestination.Search -> SearchScreen(
                            container = container,
                            query = globalSearchQuery,
                            onQueryChange = { globalSearchQuery = it },
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onOpenPlaylist = { id -> navigate(NavDestination.SpotifyPlaylistView(id)) },
                        )
                        NavDestination.Library -> LibraryScreen(
                            container = container,
                            initialFilter = LibraryFilter.ALL,
                            title = "Моя медиатека",
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                        )
                        NavDestination.Liked -> LibraryScreen(
                            container = container,
                            initialFilter = LibraryFilter.LIKED,
                            title = "Любимые треки",
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                        )
                        NavDestination.NewReleases -> NewReleasesScreen(
                            container = container,
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenSpotifyAuth = { showSpotifyAuth = true },
                        )
                        NavDestination.Podcasts -> PodcastsScreen(
                            container = container,
                            onOpenSpotifyAuth = { showSpotifyAuth = true },
                        )
                        NavDestination.Audiobooks -> AudiobooksScreen(container)
                        NavDestination.Wrapped -> WrappedScreen(
                            container = container,
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onOpenSpotifyAuth = { showSpotifyAuth = true },
                        )
                        NavDestination.DiscoverReels -> DiscoverReelsScreen(
                            container = container,
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                        )
                        NavDestination.AiPlaylistBuilder -> AiPlaylistBuilderScreen(
                            container = container,
                            onPlaylistCreated = { id, isSpotify ->
                                navigate(if (isSpotify) NavDestination.SpotifyPlaylistView(id) else NavDestination.LocalPlaylistView(id))
                            },
                        )
                        NavDestination.AudioStudio -> AudioStudioScreen(container)
                        NavDestination.Stats -> StatsScreen(
                            container = container,
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onOpenSettings = { navigate(NavDestination.Settings) },
                        )
                        NavDestination.Extensions -> ExtensionsScreen(container)
                        NavDestination.Settings -> SettingsScreen(container)
                        is NavDestination.LocalPlaylistView -> {
                            val pl = localPlaylists.firstOrNull { it.id == dest.playlistId }
                            if (pl != null) {
                                PlaylistDetailScreen(pl, container, onDeleted = { navigate(NavDestination.Home) })
                            } else {
                                destination = NavDestination.Home
                            }
                        }
                        is NavDestination.SpotifyPlaylistView -> SpotifyPlaylistDetailScreen(
                            playlistId = dest.playlistId,
                            container = container,
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onDeleted = { navigate(NavDestination.Home) },
                        )
                        is NavDestination.SpotifyAlbumView -> SpotifyAlbumDetailScreen(
                            albumId = dest.albumId,
                            container = container,
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                        )
                        is NavDestination.SpotifyArtistView -> SpotifyArtistDetailScreen(
                            artistId = dest.artistId,
                            container = container,
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                        )
                    }

                    if (showNerdStats) {
                        NerdStatsOverlay(
                            telemetryFlow = container.audioTelemetry,
                            onClose = { showNerdStats = false },
                            modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                        )
                    }
                }

                // Right Floating Panel: Now Playing View / Queue
                rightPanelMode?.let { mode ->
                    NowPlayingSidePanel(
                        mode = mode,
                        currentTrack = currentTrack,
                        activeSourceLabel = activeSourceLabel,
                        playbackSnapshot = container.playbackSnapshot,
                        isTrackLiked = currentTrackLiked,
                        contextTitle = contextTitle,
                        queue = queue,
                        lyrics = lyrics,
                        artistOverview = artistOverview,
                        albumDetails = albumDetails,
                        coverShape = settings.coverShape,
                        isPlaying = isPlaying,
                        karaokeState = karaokeState,
                        onToggleKaraoke = container::toggleKaraoke,
                        onSetKaraokeVocalLevel = container::setKaraokeVocalLevel,
                        onToggleLike = container::toggleLike,
                        onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                        onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                        onPlayArtistTrack = { t -> container.playFromList(listOf(t), 0, contextTitle = artistOverview?.name) },
                        onShareTrack = container::shareTrack,
                        onOpenMeaning = { if (currentTrack != null) showMeaningDialog = true },
                        onJumpToBestPart = if (currentHeatmap != null) ({ container.jumpToBestPart() }) else null,
                        onOpenNerdStats = { showNerdStats = !showNerdStats },
                        onOpenMusicVideo = { currentTrack?.let(container::openMusicVideoForTrack) },
                        onOpenCenterLyrics = { navigate(NavDestination.CenterLyrics) },
                        onJumpToQueueIndex = container::jumpToQueueIndex,
                        onMoveQueueItem = container::moveQueueItem,
                        onRemoveQueueItem = container::removeQueueItem,
                        onRemoveManualQueueItem = container::removeManualQueueItem,
                        onClearManualQueue = container.queueController::clearManualQueue,
                        onClose = { rightPanelMode = null },
                    )
                }
            }

            // 3. Bottom Player Bar
            SpotifyBottomPlayerBar(
                isTrackLiked = currentTrackLiked,
                queue = queue,
                rightPanelMode = rightPanelMode,
                isCenterLyricsOpen = destination == NavDestination.CenterLyrics,
                isAudioStudioOpen = destination == NavDestination.AudioStudio,
                sleepTimerBadge = sleepTimerState.formatBadge(),
                hasBestPart = currentHeatmap != null,
                onToggleRightMode = { target ->
                    rightPanelMode = if (rightPanelMode == target) null else target
                },
                onToggleCenterLyrics = { toggleDestination(NavDestination.CenterLyrics) },
                onOpenAudioStudio = { toggleDestination(NavDestination.AudioStudio) },
                onOpenSleepTimer = { showSleepTimerDialog = true },
                onJumpToBestPart = container::jumpToBestPart,
                onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                onOpenFullscreen = { fullscreenPlayer = true },
                container = container,
            )
        }

        if (fullscreenPlayer) {
            FullscreenNowPlayingOverlay(
                queue = queue,
                isTrackLiked = currentTrackLiked,
                lyrics = lyrics,
                lyricsLoading = lyricsLoading,
                offsetNudgeMs = lyricsOffsetNudgeMs,
                fontScale = settings.lyricsFontScale,
                coverShape = settings.coverShape,
                backdropStyle = settings.playerBackdropStyle,
                onClose = { fullscreenPlayer = false },
                container = container,
            )
        }

        toast?.let { msg ->
            Snackbar(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp, start = 24.dp, end = 24.dp),
                containerColor = palette.surfaceRaised,
                contentColor = palette.textPrimary,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(msg, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }

    if (showCreatePlaylist) {
        CreatePlaylistDialog(
            canSaveToSpotify = authState.isSignedIn,
            onDismiss = { showCreatePlaylist = false },
            onCreate = { name, saveToSpotify ->
                container.scope.launch {
                    if (saveToSpotify && authState.isSignedIn) {
                        container.createSpotifyPlaylist(name).onSuccess { created ->
                            navigate(NavDestination.SpotifyPlaylistView(created.id))
                        }
                    } else {
                        val created = container.libraryRepository.createPlaylist(name)
                        navigate(NavDestination.LocalPlaylistView(created.id))
                    }
                }
            },
        )
    }

    if (showSpotifyAuth) {
        SpotifyAuthDialog(
            container = container,
            onDismiss = { showSpotifyAuth = false },
        )
    }

    if (showSleepTimerDialog) {
        SleepTimerDialog(
            container = container,
            onDismiss = { showSleepTimerDialog = false },
        )
    }

    val activeTrackForMeaning = currentTrack
    if (showMeaningDialog && activeTrackForMeaning != null) {
        SongMeaningDialog(
            track = activeTrackForMeaning,
            container = container,
            onDismiss = { showMeaningDialog = false },
        )
    }

    val availableUpdate = updateState as? UpdateCheckState.UpdateAvailable
    if (showUpdateDialog && availableUpdate != null) {
        AlertDialog(
            onDismissRequest = { showUpdateDialog = false },
            containerColor = palette.surfaceRaised,
            shape = RoundedCornerShape(14.dp),
            title = {
                Text(
                    "Доступно обновление v${availableUpdate.latestVersion}",
                    color = palette.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Установлена версия v${availableUpdate.currentVersion}. Новая сборка (${availableUpdate.tagName}) уже доступна на GitHub.",
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                    )
                    if (availableUpdate.releaseNotes.isNotBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.surface)
                                .padding(12.dp),
                        ) {
                            Text(
                                availableUpdate.releaseNotes.take(700),
                                color = palette.textPrimary,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                SpotifyPrimaryPillButton(
                    text = "Скачать",
                    onClick = {
                        runCatching { Desktop.getDesktop().browse(URI(availableUpdate.downloadUrl)) }
                        showUpdateDialog = false
                    },
                )
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        runCatching { Desktop.getDesktop().browse(URI(availableUpdate.releaseUrl)) }
                    }) {
                        Text("GitHub", color = palette.accent, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { showUpdateDialog = false }) {
                        Text("Позже", color = palette.textSecondary)
                    }
                }
            },
        )
    }
}

@Composable
private fun NetworkOfflineBanner(
    isOnline: Boolean,
    offlineMode: Boolean,
    onRecheck: () -> Unit,
    onDisableOfflineMode: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val amber = Color(0xFFF5A623)
    val message = when {
        offlineMode && !isOnline -> "Офлайн-режим · Нет подключения к сети. Доступны локальные файлы, загрузки и кэш."
        offlineMode -> "Включён офлайн-режим. Сетевые запросы заблокированы — доступны локальные файлы, загрузки и кэш."
        else -> "Нет подключения к интернету. Воспроизведение доступно из локальных файлов, загрузок и умного кэша."
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(amber.copy(alpha = 0.14f))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = message,
            color = Color(0xFFFFD68A),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (offlineMode) {
            SpotifyOutlinedPillButton(text = "Выйти из офлайна", onClick = onDisableOfflineMode)
        }
        if (!isOnline) {
            SpotifyOutlinedPillButton(text = "Проверить сеть", onClick = onRecheck)
        }
        SpotifyOutlinedPillButton(text = "Мои загрузки", onClick = onOpenDownloads)
    }
}

@Composable
private fun FfmpegStatusBanner(
    status: FfmpegStatus,
    onInstallClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    when (status) {
        is FfmpegStatus.Downloading -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surfaceRaised)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(status.stage, color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                LinearProgressIndicator(
                    progress = { status.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = palette.accent,
                    trackColor = palette.surfaceSoft,
                )
                val sizeLabel = if (status.totalMb > 0f) {
                    "%.0f / %.0f МБ".format(status.downloadedMb, status.totalMb)
                } else {
                    "${(status.progress * 100).toInt()}%"
                }
                Text(sizeLabel, color = palette.textSecondary, fontSize = 11.sp)
            }
        }
        FfmpegStatus.Missing -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surfaceRaised)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "FFmpeg не найден — нужен для потокового аудио (YouTube) и офлайн-загрузок M4A.",
                    color = palette.textPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                SpotifyPrimaryPillButton(text = "Установить FFmpeg", onClick = onInstallClick)
            }
        }
        is FfmpegStatus.Error -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.highlight.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Ошибка установки FFmpeg: ${status.message}",
                    color = palette.highlight,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                SpotifyOutlinedPillButton(text = "Повторить", onClick = onInstallClick)
            }
        }
        else -> Unit
    }
}

@Composable
private fun SpotifyTopBar(
    current: NavDestination,
    canGoBack: Boolean,
    canGoForward: Boolean,
    searchQuery: String,
    searchFocusRequester: FocusRequester,
    authState: SpotifyAuthState,
    dspActive: Boolean,
    availableUpdateVersion: String? = null,
    onOpenUpdateDialog: () -> Unit = {},
    onLogoClick: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onHome: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchClick: () -> Unit,
    onBrowseClick: () -> Unit,
    onOpenAudioStudio: () -> Unit,
    onOpenNewReleases: () -> Unit = {},
    onOpenStats: () -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccount: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    var searchFocused by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(palette.background)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: Logo + History arrows
        Row(
            modifier = Modifier.weight(0.26f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.textPrimary)
                    .clickable(onClick = onLogoClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.MusicNote, contentDescription = "Spotishit", tint = palette.background, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(4.dp))
            TopCircleIcon(
                icon = Icons.Default.ChevronLeft,
                contentDescription = "Назад",
                enabled = canGoBack,
                onClick = onBack,
            )
            TopCircleIcon(
                icon = Icons.Default.ChevronRight,
                contentDescription = "Вперёд",
                enabled = canGoForward,
                onClick = onForward,
            )
        }

        // Center: Home circle + Search Pill
        Row(
            modifier = Modifier.weight(0.48f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            val isHome = current == NavDestination.Home
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(palette.surfaceRaised)
                    .clickable(onClick = onHome),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isHome) Icons.Default.Home else Icons.Outlined.Home,
                    contentDescription = "Главная",
                    tint = if (isHome) palette.textPrimary else palette.textSecondary,
                    modifier = Modifier.size(24.dp),
                )
            }

            Spacer(Modifier.width(8.dp))

            Row(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = 240.dp, max = 460.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (searchFocused) palette.surfaceSoft else palette.surfaceRaised)
                    .border(
                        width = if (searchFocused) 1.5.dp else 0.dp,
                        color = if (searchFocused) palette.textPrimary else Color.Transparent,
                        shape = RoundedCornerShape(50),
                    )
                    .clickable(onClick = onSearchClick)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = if (searchFocused) palette.textPrimary else palette.textSecondary,
                    modifier = Modifier.size(22.dp),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Что хочешь включить?",
                            color = palette.textSecondary,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Normal),
                        cursorBrush = SolidColor(palette.textPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(searchFocusRequester)
                            .trackTextInputFocus()
                            .onFocusChanged {
                                searchFocused = it.isFocused
                                if (it.isFocused) onSearchClick()
                            },
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Очистить", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }
                Box(modifier = Modifier.width(1.dp).height(20.dp).background(palette.outline))
                IconButton(onClick = onBrowseClick, modifier = Modifier.size(26.dp)) {
                    Icon(
                        Icons.Default.LibraryMusic,
                        contentDescription = "Медиатека",
                        tint = if (current == NavDestination.Library) palette.textPrimary else palette.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Right: Update pill, Audio DSP, Extensions, Settings, Account Avatar
        Row(
            modifier = Modifier.weight(0.26f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        ) {
            if (availableUpdateVersion != null) {
                Text(
                    text = "v$availableUpdateVersion",
                    color = Color.Black,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(palette.accent)
                        .clickable(onClick = onOpenUpdateDialog)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
                Spacer(Modifier.width(2.dp))
            }
            Box(modifier = Modifier.size(34.dp)) {
                TopUtilityIcon(
                    icon = Icons.Default.Tune,
                    contentDescription = "Эквалайзер и DSP",
                    active = current == NavDestination.AudioStudio,
                    onClick = onOpenAudioStudio,
                )
                if (dspActive) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 5.dp, end = 5.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(palette.accent),
                    )
                }
            }
            TopUtilityIcon(
                icon = Icons.Default.Notifications,
                contentDescription = "Новые релизы",
                active = current == NavDestination.NewReleases,
                onClick = onOpenNewReleases,
            )
            TopUtilityIcon(
                icon = Icons.Default.Insights,
                contentDescription = "Статистика",
                active = current == NavDestination.Stats,
                onClick = onOpenStats,
            )
            TopUtilityIcon(
                icon = Icons.Default.Extension,
                contentDescription = "Расширения",
                active = current == NavDestination.Extensions,
                onClick = onOpenExtensions,
            )
            TopUtilityIcon(
                icon = Icons.Default.Settings,
                contentDescription = "Настройки",
                active = current == NavDestination.Settings,
                onClick = onOpenSettings,
            )
            Spacer(Modifier.width(6.dp))

            // Account Avatar Pill (unclipped outer Box so online indicator dot never clips)
            Box(modifier = Modifier.size(38.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(palette.surfaceRaised)
                        .clickable(onClick = onOpenAccount),
                    contentAlignment = Alignment.Center,
                ) {
                    val avatarUrl = authState.user?.images?.bestUrl()
                    if (avatarUrl != null) {
                        ArtworkThumbnail(artworkUrl = avatarUrl, size = 30.dp, shape = CircleShape)
                    } else {
                        val initial = authState.user?.displayName?.firstOrNull()?.uppercaseChar()?.toString()
                            ?: if (authState.isSignedIn) "S" else null
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(if (authState.isSignedIn) Color(0xFFB49BC8) else palette.surfaceSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (initial != null) {
                                Text(initial, color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.Default.Person, contentDescription = "Войти в Spotify", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                if (authState.isSignedIn) {
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .align(Alignment.BottomEnd)
                            .clip(CircleShape)
                            .background(palette.background)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(palette.accent),
                    )
                }
            }
        }
    }
}

@Composable
private fun TopCircleIcon(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(palette.surface)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = if (enabled) palette.textPrimary else palette.textSecondary.copy(alpha = 0.4f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DesktopIconTooltip(
    text: String,
    preferAbove: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val placement = if (preferAbove) {
        TooltipPlacement.ComponentRect(
            anchor = Alignment.TopCenter,
            alignment = Alignment.TopCenter,
            offset = androidx.compose.ui.unit.DpOffset(0.dp, (-8).dp),
        )
    } else {
        TooltipPlacement.ComponentRect(
            anchor = Alignment.BottomCenter,
            alignment = Alignment.BottomCenter,
            offset = androidx.compose.ui.unit.DpOffset(0.dp, 6.dp),
        )
    }
    TooltipArea(
        tooltip = {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.surfaceRaised)
                    .border(1.dp, palette.outline, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = text,
                    color = palette.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        },
        delayMillis = 450,
        tooltipPlacement = placement,
        content = content,
    )
}

@Composable
private fun TopUtilityIcon(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    DesktopIconTooltip(text = contentDescription) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(34.dp).hoverable(interactionSource),
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = when {
                    active -> palette.accent
                    hovered -> palette.textPrimary
                    else -> palette.textSecondary
                },
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SpotifyLibrarySidebar(
    collapsed: Boolean,
    current: NavDestination,
    authState: SpotifyAuthState,
    likedCount: Int,
    localTracksCount: Int,
    downloadsCount: Int,
    localPlaylists: List<Playlist>,
    spotifyPlaylists: List<SpotifyPlaylist>,
    spotifyArtists: List<SpotifyArtist>,
    spotifyAlbums: List<SpotifyAlbum>,
    onToggleCollapse: () -> Unit,
    onCreatePlaylist: () -> Unit,
    onSelect: (NavDestination) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    var activeChip by remember { mutableStateOf<SidebarChip?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var filterText by remember { mutableStateOf("") }
    var sortAlpha by remember { mutableStateOf(false) }

    val width = if (collapsed) 72.dp else 280.dp
    val q = filterText.trim()

    val shownSpotifyPlaylists = remember(spotifyPlaylists, q, sortAlpha, activeChip) {
        if (activeChip != null && activeChip != SidebarChip.PLAYLISTS) emptyList()
        else spotifyPlaylists
            .filter { q.isEmpty() || it.name.contains(q, true) }
            .let { if (sortAlpha) it.sortedBy { p -> p.name.lowercase() } else it }
    }
    val shownLocalPlaylists = remember(localPlaylists, q, sortAlpha, activeChip) {
        if (activeChip != null && activeChip != SidebarChip.PLAYLISTS && activeChip != SidebarChip.LOCAL) emptyList()
        else localPlaylists
            .filter { q.isEmpty() || it.name.contains(q, true) }
            .let { if (sortAlpha) it.sortedBy { p -> p.name.lowercase() } else it }
    }
    val shownArtists = remember(spotifyArtists, q, sortAlpha, activeChip) {
        if (activeChip != null && activeChip != SidebarChip.ARTISTS) emptyList()
        else spotifyArtists
            .filter { q.isEmpty() || it.name.contains(q, true) }
            .let { if (sortAlpha) it.sortedBy { a -> a.name.lowercase() } else it }
    }
    val shownAlbums = remember(spotifyAlbums, q, sortAlpha, activeChip) {
        if (activeChip != SidebarChip.ALBUMS) emptyList()
        else spotifyAlbums
            .filter { q.isEmpty() || it.name.contains(q, true) }
            .let { if (sortAlpha) it.sortedBy { a -> a.name.lowercase() } else it }
    }

    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .clip(RoundedCornerShape(8.dp))
            .background(palette.surface)
            .padding(top = 12.dp),
    ) {
        // Header: «Моя медиатека» + «+ Создать» + collapse toggle
        if (collapsed) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onToggleCollapse, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.LibraryMusic, contentDescription = "Развернуть медиатеку", tint = palette.textSecondary)
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(palette.surfaceRaised)
                        .clickable(onClick = onCreatePlaylist),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Создать плейлист", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Моя медиатека",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable(onClick = onToggleCollapse),
                )
                Row(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(50))
                        .background(palette.surfaceRaised)
                        .clickable(onClick = onCreatePlaylist)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                    Text("Создать", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                }
                IconButton(onClick = onToggleCollapse, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "Свернуть", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                }
            }

            // Filter Chips Row
            Spacer(Modifier.height(10.dp))
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(SidebarChip.entries) { chip ->
                    SpotifyPillChip(
                        label = chip.label,
                        selected = activeChip == chip,
                        onClick = { activeChip = if (activeChip == chip) null else chip },
                    )
                }
            }

            // Inline Search & Sort Row
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (searchOpen) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(palette.surfaceSoft)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Default.Search, null, tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                        BasicTextField(
                            value = filterText,
                            onValueChange = { filterText = it },
                            singleLine = true,
                            textStyle = TextStyle(color = palette.textPrimary, fontSize = 12.sp),
                            cursorBrush = SolidColor(palette.textPrimary),
                            modifier = Modifier.weight(1f).trackTextInputFocus(),
                        )
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Закрыть поиск",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(14.dp).clickable {
                                filterText = ""
                                searchOpen = false
                            },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                } else {
                    IconButton(onClick = { searchOpen = true }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Search, contentDescription = "Поиск в медиатеке", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { sortAlpha = !sortAlpha }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (sortAlpha) "А–Я" else "Недавние",
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        fontWeight = FontWeight.Medium,
                    )
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Сортировка", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Scrollable Library Items
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Pinned: Любимые треки
            if (activeChip == null || activeChip == SidebarChip.PLAYLISTS) {
                if (q.isEmpty() || "любимые треки".contains(q, true)) {
                    item(key = "pinned-liked") {
                        LibraryIconRow(
                            title = "Любимые треки",
                            subtitle = "Плейлист • $likedCount трек.",
                            selected = current == NavDestination.Liked,
                            collapsed = collapsed,
                            gradient = Brush.linearGradient(listOf(Color(0xFF450AF5), Color(0xFFC4EFD9))),
                            icon = Icons.Default.Favorite,
                            onClick = { onSelect(NavDestination.Liked) },
                        )
                    }
                }
            }

            // Local Music & Downloads entries
            if (activeChip == SidebarChip.LOCAL || (activeChip == null && (localTracksCount > 0 || downloadsCount > 0))) {
                if (localTracksCount > 0 && (q.isEmpty() || "локальная музыка".contains(q, true))) {
                    item(key = "pinned-local") {
                        LibraryIconRow(
                            title = "Локальная музыка",
                            subtitle = "Файлы • $localTracksCount трек.",
                            selected = current == NavDestination.Library,
                            collapsed = collapsed,
                            gradient = Brush.linearGradient(listOf(Color(0xFF006450), Color(0xFF1ED760))),
                            icon = Icons.Default.Folder,
                            onClick = { onSelect(NavDestination.Library) },
                        )
                    }
                }
                if (downloadsCount > 0 && (q.isEmpty() || "загрузки".contains(q, true))) {
                    item(key = "pinned-downloads") {
                        LibraryIconRow(
                            title = "Загрузки",
                            subtitle = "Офлайн • $downloadsCount трек.",
                            selected = false,
                            collapsed = collapsed,
                            gradient = Brush.linearGradient(listOf(Color(0xFF1D4E89), Color(0xFF00B4D8))),
                            icon = Icons.Default.DownloadDone,
                            onClick = { onSelect(NavDestination.Library) },
                        )
                    }
                }
            }

            // Quick-access Desktop Modes
            if (activeChip == null && q.isEmpty()) {
                item(key = "mode-podcasts") {
                    LibraryIconRow(
                        title = "Подкасты",
                        subtitle = "Шоу и SponsorBlock",
                        selected = current == NavDestination.Podcasts,
                        collapsed = collapsed,
                        gradient = Brush.linearGradient(listOf(Color(0xFF006450), Color(0xFF148A08))),
                        icon = Icons.Default.Podcasts,
                        onClick = { onSelect(NavDestination.Podcasts) },
                    )
                }
                item(key = "mode-audiobooks") {
                    LibraryIconRow(
                        title = "Аудиокниги",
                        subtitle = "LibriVox · Бесплатно",
                        selected = current == NavDestination.Audiobooks,
                        collapsed = collapsed,
                        gradient = Brush.linearGradient(listOf(Color(0xFF5D4037), Color(0xFF8D6E63))),
                        icon = Icons.AutoMirrored.Filled.MenuBook,
                        onClick = { onSelect(NavDestination.Audiobooks) },
                    )
                }
                item(key = "mode-wrapped") {
                    LibraryIconRow(
                        title = "Replay / Итоги",
                        subtitle = "Топ треков и артистов",
                        selected = current == NavDestination.Wrapped,
                        collapsed = collapsed,
                        gradient = Brush.linearGradient(listOf(Color(0xFFE91429), Color(0xFFFF6B35))),
                        icon = Icons.Default.AutoAwesome,
                        onClick = { onSelect(NavDestination.Wrapped) },
                    )
                }
                item(key = "mode-reels") {
                    LibraryIconRow(
                        title = "Лента превью",
                        subtitle = "Открытие музыки",
                        selected = current == NavDestination.DiscoverReels,
                        collapsed = collapsed,
                        gradient = Brush.linearGradient(listOf(Color(0xFF7B2CBF), Color(0xFFC77DFF))),
                        icon = Icons.Default.Explore,
                        onClick = { onSelect(NavDestination.DiscoverReels) },
                    )
                }
                item(key = "mode-aimix") {
                    LibraryIconRow(
                        title = "AI-миксы",
                        subtitle = "Генератор плейлистов",
                        selected = current == NavDestination.AiPlaylistBuilder,
                        collapsed = collapsed,
                        gradient = Brush.linearGradient(listOf(Color(0xFF0077B6), Color(0xFF00B4D8))),
                        icon = Icons.Default.AutoFixHigh,
                        onClick = { onSelect(NavDestination.AiPlaylistBuilder) },
                    )
                }
            }

            // Spotify Playlists
            items(shownSpotifyPlaylists, key = { "sp-${it.id}" }) { pl ->
                LibraryImageRow(
                    title = pl.name,
                    subtitle = "Плейлист • ${pl.owner?.displayName ?: authState.user?.displayName ?: "Spotify"}",
                    imageUrl = pl.images.bestUrl(),
                    circular = false,
                    selected = (current as? NavDestination.SpotifyPlaylistView)?.playlistId == pl.id,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.SpotifyPlaylistView(pl.id)) },
                )
            }

            // Local Playlists
            items(shownLocalPlaylists, key = { "loc-${it.id}" }) { pl ->
                LibraryImageRow(
                    title = pl.name,
                    subtitle = "Плейлист • ${pl.trackIds.size} трек.",
                    imageUrl = null,
                    circular = false,
                    selected = (current as? NavDestination.LocalPlaylistView)?.playlistId == pl.id,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.LocalPlaylistView(pl.id)) },
                )
            }

            // Spotify Artists
            items(shownArtists, key = { "art-${it.id}" }) { artist ->
                LibraryImageRow(
                    title = artist.name,
                    subtitle = "Исполнитель",
                    imageUrl = artist.images.bestUrl(),
                    circular = true,
                    selected = (current as? NavDestination.SpotifyArtistView)?.artistId == artist.id,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.SpotifyArtistView(artist.id)) },
                )
            }

            // Spotify Albums
            items(shownAlbums, key = { "alb-${it.id}" }) { album ->
                LibraryImageRow(
                    title = album.name,
                    subtitle = "Альбом • ${album.artists.joinToString(", ") { it.name }}",
                    imageUrl = album.images.bestUrl(),
                    circular = false,
                    selected = (current as? NavDestination.SpotifyAlbumView)?.albumId == album.id,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.SpotifyAlbumView(album.id)) },
                )
            }

            item { Spacer(Modifier.height(10.dp)) }
        }
    }
}

@Composable
private fun LibraryIconRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    collapsed: Boolean,
    gradient: Brush,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val bg = when {
        selected -> palette.surfaceSoft
        hovered -> palette.surfaceRaised
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(gradient),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = title, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        if (!collapsed) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (selected) palette.accent else palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LibraryImageRow(
    title: String,
    subtitle: String,
    imageUrl: String?,
    circular: Boolean,
    selected: Boolean,
    collapsed: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val bg = when {
        selected -> palette.surfaceSoft
        hovered -> palette.surfaceRaised
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(12.dp),
    ) {
        ArtworkThumbnail(
            artworkUrl = imageUrl,
            size = 48.dp,
            shape = if (circular) CircleShape else RoundedCornerShape(4.dp),
        )
        if (!collapsed) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (selected) palette.accent else palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CenterLyricsDestination(
    container: AppContainer,
    lyrics: com.music.spotui.desktop.domain.model.LyricsDocument?,
    lyricsLoading: Boolean,
    lyricsOffsetNudgeMs: Long,
    fontScale: Float,
    onOpenFullscreen: () -> Unit,
    onOpenMeaning: () -> Unit = {},
) {
    DisposableEffect(Unit) {
        container.audioEngine.acquireSpectrum()
        onDispose { container.audioEngine.releaseSpectrum() }
    }
    val snapshot by container.playbackSnapshot.collectAsState()
    val spectrumBars by container.spectrumBars.collectAsState()
    val settings by container.settingsRepository.settings.collectAsState()
    val karaokeState by container.karaokeState.collectAsState()
    val track = snapshot.currentTrack
    val artPalette = rememberArtworkPalette(
        artworkPath = track?.artworkPath,
        artworkUrl = track?.artworkUrl,
    )
    val beatEnergy = remember(spectrumBars) {
        if (spectrumBars.isEmpty()) 0f else spectrumBars.take(4).average().toFloat()
    }
    AdaptiveMeshBackdrop(
        artworkPalette = artPalette,
        beatEnergy = if (snapshot.isPlaying) beatEnergy else 0f,
        style = settings.playerBackdropStyle,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (track != null) {
                        ArtworkThumbnail(
                            artworkPath = track.artworkPath,
                            artworkUrl = track.artworkUrl,
                            size = 44.dp,
                            shape = RoundedCornerShape(4.dp),
                        )
                        Column {
                            Text(track.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            Text(track.displayArtist, fontSize = 12.sp, color = Color.White.copy(alpha = 0.78f), maxLines = 1)
                        }
                    } else {
                        Text("Текст песни", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (track != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (karaokeState.isOn) artPalette.accent.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.14f),
                                )
                                .clickable(onClick = container::toggleKaraoke)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                Icons.Default.Mic,
                                contentDescription = null,
                                tint = if (karaokeState.isOn) Color.Black else Color.White,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = when (karaokeState.mode) {
                                    KaraokeMode.AI -> "AI Караоке"
                                    KaraokeMode.PREPARING -> "Караоке…"
                                    KaraokeMode.SIMPLE -> "Караоке"
                                    KaraokeMode.OFF -> "AI Караоке"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (karaokeState.isOn) Color.Black else Color.White,
                            )
                        }
                        SpotifyOutlinedPillButton(
                            text = "О песне (Genius)",
                            icon = Icons.Default.AutoAwesome,
                            onClick = onOpenMeaning,
                        )
                    }
                    IconButton(onClick = onOpenFullscreen, enabled = track != null) {
                        Icon(Icons.Default.OpenInFull, contentDescription = "На весь экран", tint = Color.White)
                    }
                }
            }
            if (karaokeState.isOn && track != null) {
                KaraokeControlBar(
                    state = karaokeState,
                    onVocalLevelChange = container::setKaraokeVocalLevel,
                    onDisable = container::toggleKaraoke,
                    onDarkBackdrop = true,
                    modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
                )
            }
            StudioLyricsView(
                lyrics = lyrics,
                loading = lyricsLoading,
                positionMs = snapshot.positionMs,
                fontScale = fontScale,
                fullscreen = true,
                transparentBackground = true,
                accentOverride = artPalette.accent,
                offsetNudgeMs = lyricsOffsetNudgeMs,
                onNudgeOffsetMs = container::nudgeLyricsOffsetMs,
                onReloadLyrics = container::reloadCurrentLyrics,
                onSeekMs = container::seekToMs,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SpotifyBottomPlayerBar(
    isTrackLiked: Boolean,
    queue: QueueState,
    rightPanelMode: RightPanelMode?,
    isCenterLyricsOpen: Boolean,
    isAudioStudioOpen: Boolean,
    sleepTimerBadge: String = "",
    hasBestPart: Boolean = false,
    onToggleRightMode: (RightPanelMode) -> Unit,
    onToggleCenterLyrics: () -> Unit,
    onOpenAudioStudio: () -> Unit,
    onOpenSleepTimer: () -> Unit = {},
    onJumpToBestPart: () -> Unit = {},
    onOpenArtist: (String) -> Unit,
    onOpenFullscreen: () -> Unit,
    container: AppContainer,
) {
    val palette = LocalSpotishitPalette.current
    val snapshot by container.playbackSnapshot.collectAsState()
    val track = snapshot.currentTrack
    val isBuffering = snapshot.status == PlaybackStatus.BUFFERING
    val isMuted = snapshot.volume <= 0.01f
    var previewSeekFraction by remember(track?.id) { mutableStateOf<Float?>(null) }

    val displayedProgress = previewSeekFraction ?: snapshot.progressFraction
    val displayedPositionMs = previewSeekFraction
        ?.takeIf { snapshot.durationMs > 0L }
        ?.let { (it * snapshot.durationMs).toLong() }
        ?: snapshot.positionMs

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(82.dp)
            .background(palette.background)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: Track Info (30%)
        Row(
            modifier = Modifier.weight(0.30f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (track != null) {
                Box(modifier = Modifier.clickable(onClick = onOpenFullscreen)) {
                    ArtworkThumbnail(
                        artworkPath = track.artworkPath,
                        artworkUrl = track.artworkUrl,
                        size = 56.dp,
                        shape = RoundedCornerShape(4.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = track.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(onClick = onOpenFullscreen),
                    )
                    Text(
                        text = if (snapshot.status == PlaybackStatus.ERROR && !snapshot.errorMessage.isNullOrBlank()) {
                            snapshot.errorMessage!!
                        } else {
                            track.displayArtist
                        },
                        fontSize = 11.sp,
                        color = if (snapshot.status == PlaybackStatus.ERROR) palette.highlight else palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (!track.spotifyArtistId.isNullOrBlank()) {
                            Modifier.clickable { onOpenArtist(track.spotifyArtistId!!) }
                        } else Modifier,
                    )
                }
                Spacer(Modifier.width(4.dp))
                SpotifyAddCircleButton(
                    saved = isTrackLiked,
                    onClick = { container.toggleLike(track) },
                    size = 20.dp,
                )
                DesktopIconTooltip(text = "Поделиться ссылкой", preferAbove = true) {
                    IconButton(
                        onClick = { container.shareTrack(track) },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            Icons.Default.Share,
                            contentDescription = "Поделиться ссылкой",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            } else {
                Spacer(Modifier.width(1.dp))
            }
        }

        // Center: Transport + Slim Seekbar (40%)
        Column(
            modifier = Modifier.weight(0.40f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                TransportToggleIcon(
                    icon = Icons.Default.Shuffle,
                    contentDescription = "Перемешать",
                    active = queue.shuffleEnabled,
                    onClick = { container.queueController.toggleShuffle() },
                )
                IconButton(onClick = container::skipPrevious, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Предыдущий", tint = palette.textSecondary, modifier = Modifier.size(24.dp))
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(palette.textPrimary)
                        .clickable { container.togglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(color = palette.background, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    } else {
                        Icon(
                            if (snapshot.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Воспроизведение / Пауза",
                            tint = palette.background,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                IconButton(onClick = container::skipNext, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Следующий", tint = palette.textSecondary, modifier = Modifier.size(24.dp))
                }
                TransportToggleIcon(
                    icon = if (queue.repeatMode == RepeatMode.TRACK) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    contentDescription = "Повтор",
                    active = queue.repeatMode != RepeatMode.OFF,
                    onClick = { container.queueController.cycleRepeatMode() },
                )
            }

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = formatDuration(displayedPositionMs),
                    fontSize = 11.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.width(34.dp),
                )
                SpotifySlimSlider(
                    value = displayedProgress,
                    enabled = snapshot.durationMs > 0L,
                    onValueChange = { frac ->
                        previewSeekFraction = frac
                    },
                    onValueChangeFinished = { frac ->
                        previewSeekFraction = null
                        if (snapshot.durationMs > 0L) container.seekToMs((frac * snapshot.durationMs).toLong())
                    },
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = formatDuration(snapshot.durationMs),
                    fontSize = 11.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.width(34.dp),
                )
            }
        }

        // Right: Panel Toggles + Volume + Fullscreen (30%)
        Row(
            modifier = Modifier.weight(0.30f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        ) {
            TransportToggleIcon(
                icon = Icons.Default.SmartDisplay,
                contentDescription = "Экран «Сейчас играет»",
                active = rightPanelMode == RightPanelMode.NOW_PLAYING,
                onClick = { onToggleRightMode(RightPanelMode.NOW_PLAYING) },
            )
            TransportToggleIcon(
                icon = Icons.Default.Lyrics,
                contentDescription = "Текст песни",
                active = isCenterLyricsOpen,
                onClick = onToggleCenterLyrics,
            )
            TransportToggleIcon(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = "Очередь",
                active = rightPanelMode == RightPanelMode.QUEUE,
                onClick = { onToggleRightMode(RightPanelMode.QUEUE) },
            )
            TransportToggleIcon(
                icon = Icons.Default.Tune,
                contentDescription = "Аудио DSP",
                active = isAudioStudioOpen,
                onClick = onOpenAudioStudio,
            )
            if (hasBestPart) {
                TransportToggleIcon(
                    icon = Icons.Default.LocalFireDepartment,
                    contentDescription = "Лучший момент трека",
                    active = true,
                    onClick = onJumpToBestPart,
                )
            }
            Box(contentAlignment = Alignment.Center) {
                TransportToggleIcon(
                    icon = Icons.Default.Bedtime,
                    contentDescription = if (sleepTimerBadge.isNotBlank()) "Таймер сна: $sleepTimerBadge" else "Таймер сна",
                    active = sleepTimerBadge.isNotBlank(),
                    onClick = onOpenSleepTimer,
                )
            }
            IconButton(onClick = container::toggleMute, modifier = Modifier.size(30.dp)) {
                Icon(
                    if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (isMuted) "Включить звук" else "Выключить звук",
                    tint = if (isMuted) palette.highlight else palette.textSecondary,
                    modifier = Modifier.size(19.dp),
                )
            }
            SpotifySlimSlider(
                value = snapshot.volume,
                onValueChange = { vol -> container.updateAudioConfig { it.copy(masterVolume = vol) } },
                modifier = Modifier.width(96.dp),
            )
            IconButton(onClick = onOpenFullscreen, enabled = track != null, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Default.OpenInFull,
                    contentDescription = "На весь экран",
                    tint = if (track != null) palette.textSecondary else Color(0xFF4D4D4D),
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

@Composable
private fun TransportToggleIcon(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()

    DesktopIconTooltip(text = contentDescription, preferAbove = true) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (hovered) palette.surfaceRaised else Color.Transparent)
                .hoverable(hoverSource)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = when {
                    active -> palette.accent
                    hovered -> palette.textPrimary
                    else -> palette.textSecondary
                },
                modifier = Modifier.size(19.dp),
            )
            if (active) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 2.dp)
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(palette.accent),
                )
            }
        }
    }
}

@Composable
private fun FullscreenNowPlayingOverlay(
    queue: QueueState,
    isTrackLiked: Boolean,
    lyrics: com.music.spotui.desktop.domain.model.LyricsDocument?,
    lyricsLoading: Boolean,
    offsetNudgeMs: Long,
    fontScale: Float,
    coverShape: CoverShape,
    backdropStyle: com.music.spotui.desktop.domain.model.PlayerBackdropStyle,
    onClose: () -> Unit,
    container: AppContainer,
) {
    DisposableEffect(Unit) {
        container.audioEngine.acquireSpectrum()
        onDispose { container.audioEngine.releaseSpectrum() }
    }
    val snapshot by container.playbackSnapshot.collectAsState()
    val spectrum by container.spectrumBars.collectAsState()
    val karaokeState by container.karaokeState.collectAsState()
    val track = snapshot.currentTrack
    var previewSeek by remember(track?.id) { mutableStateOf<Float?>(null) }

    val artPalette = rememberArtworkPalette(
        artworkPath = track?.artworkPath,
        artworkUrl = track?.artworkUrl,
    )
    val beatEnergy = remember(spectrum) {
        if (spectrum.isEmpty()) 0f else spectrum.take(4).average().toFloat()
    }
    val displayedFrac = previewSeek ?: snapshot.progressFraction
    val displayedPosMs = previewSeek?.takeIf { snapshot.durationMs > 0L }?.let { (it * snapshot.durationMs).toLong() }
        ?: snapshot.positionMs

    AdaptiveMeshBackdrop(
        artworkPalette = artPalette,
        beatEnergy = if (snapshot.isPlaying) beatEnergy else 0f,
        style = backdropStyle,
        modifier = Modifier.fillMaxSize(),
    ) {
        IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(20.dp)) {
            Icon(Icons.Default.Close, contentDescription = "Закрыть", tint = Color.White)
        }

        Row(
            modifier = Modifier.fillMaxSize().padding(48.dp),
            horizontalArrangement = Arrangement.spacedBy(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.width(380.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                StyledTrackArtwork(
                    artworkPath = track?.artworkPath,
                    artworkUrl = track?.artworkUrl,
                    coverShape = coverShape,
                    isPlaying = snapshot.isPlaying,
                    roundedCorner = 12.dp,
                    modifier = Modifier.size(332.dp),
                )
                Spacer(Modifier.height(22.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            track?.title.orEmpty(),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            track?.let { "${it.displayArtist} · ${it.displayAlbum}" }.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (track != null) {
                        SpotifyAddCircleButton(
                            saved = isTrackLiked,
                            onClick = { container.toggleLike(track) },
                            size = 24.dp,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                BeatVisualizerCanvas(
                    bars = spectrum,
                    barColor = artPalette.accent,
                    modifier = Modifier.fillMaxWidth().height(38.dp),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(formatDuration(displayedPosMs), fontSize = 11.sp, color = Color.White.copy(alpha = 0.78f), modifier = Modifier.width(36.dp))
                    SpotifySlimSlider(
                        value = displayedFrac,
                        enabled = snapshot.durationMs > 0L,
                        onValueChange = { previewSeek = it },
                        onValueChangeFinished = { frac ->
                            previewSeek = null
                            if (snapshot.durationMs > 0L) container.seekToMs((frac * snapshot.durationMs).toLong())
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Text(formatDuration(snapshot.durationMs), fontSize = 11.sp, color = Color.White.copy(alpha = 0.78f), modifier = Modifier.width(36.dp))
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    TransportToggleIcon(
                        icon = Icons.Default.Shuffle,
                        contentDescription = "Перемешать",
                        active = queue.shuffleEnabled,
                        onClick = { container.queueController.toggleShuffle() },
                    )
                    IconButton(onClick = container::skipPrevious) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Предыдущий", tint = Color.White, modifier = Modifier.size(32.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(artPalette.accent)
                            .clickable { container.togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (snapshot.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Воспроизведение / Пауза",
                            tint = Color.Black,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    IconButton(onClick = container::skipNext) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Следующий", tint = Color.White, modifier = Modifier.size(32.dp))
                    }
                    TransportToggleIcon(
                        icon = if (queue.repeatMode == RepeatMode.TRACK) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        contentDescription = "Повтор",
                        active = queue.repeatMode != RepeatMode.OFF,
                        onClick = { container.queueController.cycleRepeatMode() },
                    )
                }
                Spacer(Modifier.height(14.dp))
                if (karaokeState.isOn) {
                    KaraokeControlBar(
                        state = karaokeState,
                        onVocalLevelChange = container::setKaraokeVocalLevel,
                        onDisable = container::toggleKaraoke,
                        onDarkBackdrop = true,
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(enabled = track != null, onClick = container::toggleKaraoke)
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text("AI Караоке", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }

            StudioLyricsView(
                lyrics = lyrics,
                loading = lyricsLoading,
                positionMs = snapshot.positionMs,
                fontScale = fontScale,
                fullscreen = true,
                transparentBackground = true,
                accentOverride = artPalette.accent,
                offsetNudgeMs = offsetNudgeMs,
                onNudgeOffsetMs = container::nudgeLyricsOffsetMs,
                onReloadLyrics = container::reloadCurrentLyrics,
                onSeekMs = container::seekToMs,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun BeatVisualizerCanvas(
    bars: FloatArray,
    barColor: Color? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val resolvedColor = barColor ?: palette.accent
    Canvas(modifier = modifier) {
        if (bars.isEmpty()) return@Canvas
        val count = bars.size
        val gap = 3f
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        for (i in 0 until count) {
            val h = (bars[i].coerceIn(0.06f, 1f) * size.height)
            val x = i * (barWidth + gap)
            val y = size.height - h
            drawRoundRect(
                color = resolvedColor.copy(alpha = 0.88f),
                topLeft = Offset(x, y),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}
