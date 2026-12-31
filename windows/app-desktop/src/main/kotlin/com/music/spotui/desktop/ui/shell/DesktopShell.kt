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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.OndemandVideo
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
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
import com.music.spotui.desktop.state.VideoStatus
import com.music.spotui.desktop.streaming.SpotifyAuthState
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.theme.LocalSpotishitSkin
import com.music.spotui.desktop.theme.LocalSpotishitStyle
import com.music.spotui.desktop.theme.rememberSkinBitmap
import com.music.spotui.desktop.theme.spotishitPaneSurface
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
import com.music.spotui.desktop.ui.screens.GoogleDriveScreen
import com.music.spotui.desktop.ui.screens.StreamingServicesScreen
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
    data object LibraryAlbums : NavDestination
    data object LibraryArtists : NavDestination
    data object LibraryPlaylists : NavDestination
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
    data object StreamingServices : NavDestination
    data object GoogleDrive : NavDestination
    data object Extensions : NavDestination
    data object Settings : NavDestination
    data class LocalPlaylistView(val playlistId: String) : NavDestination
    data class SpotifyPlaylistView(val playlistId: String) : NavDestination
    data class SpotifyAlbumView(val albumId: String) : NavDestination
    data class SpotifyArtistView(val artistId: String) : NavDestination
}

@Composable
fun DesktopShell(
    container: AppContainer,
    keyboardCommands: SharedFlow<KeyboardCommand>? = null,
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val activeSkin = LocalSpotishitSkin.current
    val hasWallpaper = activeSkin?.wallpaperPath != null
    val wallpaperBitmap = rememberSkinBitmap(activeSkin?.wallpaperPath)
    val authState by container.spotifyAuthState.collectAsState()
    val driveState by container.googleDrive.state.collectAsState()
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
    val videoState by container.musicVideoState.collectAsState()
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .then(
                if (style.isGlass) {
                    Modifier.drawBehind {
                        val maxDim = maxOf(size.width, size.height).coerceAtLeast(1f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    palette.accent.copy(alpha = if (palette.isDark) 0.18f else 0.14f),
                                    Color.Transparent,
                                ),
                                center = Offset(size.width * 0.16f, size.height * 0.18f),
                                radius = maxDim * 0.56f,
                            ),
                            radius = maxDim * 0.56f,
                            center = Offset(size.width * 0.16f, size.height * 0.18f),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    palette.highlight.copy(alpha = if (palette.isDark) 0.12f else 0.08f),
                                    Color.Transparent,
                                ),
                                center = Offset(size.width * 0.86f, size.height * 0.82f),
                                radius = maxDim * 0.52f,
                            ),
                            radius = maxDim * 0.52f,
                            center = Offset(size.width * 0.86f, size.height * 0.82f),
                        )
                    }
                } else Modifier,
            ),
    ) {
        if (wallpaperBitmap != null && activeSkin != null) {
            Image(
                bitmap = wallpaperBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = activeSkin.manifest.wallpaperAlpha.coerceIn(0.05f, 1f),
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Global Spotify Top Bar
            SpotifyTopBar(
                current = destination,
                canGoBack = backStack.isNotEmpty(),
                canGoForward = forwardStack.isNotEmpty(),
                searchQuery = globalSearchQuery,
                searchFocusRequester = searchFocusRequester,
                authState = authState,
                driveConnected = driveState.connected,
                sleepTimerBadge = sleepTimerState.formatBadge(),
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
                onOpenNewReleases = { toggleDestination(NavDestination.NewReleases) },
                onOpenStreamingServices = { toggleDestination(NavDestination.StreamingServices) },
                onOpenGoogleDrive = { toggleDestination(NavDestination.GoogleDrive) },
                onOpenSleepTimer = { showSleepTimerDialog = true },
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
                        .spotishitPaneSurface(palette, style, hasWallpaper = hasWallpaper),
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
                            onOpenFullscreen = { fullscreenPlayer = true },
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
                            initialTab = 0,
                            title = "Локальные файлы",
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onOpenPlaylist = { id -> navigate(NavDestination.SpotifyPlaylistView(id)) },
                            onOpenLocalPlaylist = { id -> navigate(NavDestination.LocalPlaylistView(id)) },
                            onCreatePlaylist = { showCreatePlaylist = true },
                        )
                        NavDestination.LibraryAlbums -> LibraryScreen(
                            container = container,
                            initialFilter = LibraryFilter.ALL,
                            initialTab = 2,
                            title = "Альбомы",
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onOpenPlaylist = { id -> navigate(NavDestination.SpotifyPlaylistView(id)) },
                            onOpenLocalPlaylist = { id -> navigate(NavDestination.LocalPlaylistView(id)) },
                            onCreatePlaylist = { showCreatePlaylist = true },
                        )
                        NavDestination.LibraryArtists -> LibraryScreen(
                            container = container,
                            initialFilter = LibraryFilter.ALL,
                            initialTab = 3,
                            title = "Исполнители",
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onOpenPlaylist = { id -> navigate(NavDestination.SpotifyPlaylistView(id)) },
                            onOpenLocalPlaylist = { id -> navigate(NavDestination.LocalPlaylistView(id)) },
                            onCreatePlaylist = { showCreatePlaylist = true },
                        )
                        NavDestination.LibraryPlaylists -> LibraryScreen(
                            container = container,
                            initialFilter = LibraryFilter.ALL,
                            initialTab = 5,
                            title = "Плейлисты",
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onOpenPlaylist = { id -> navigate(NavDestination.SpotifyPlaylistView(id)) },
                            onOpenLocalPlaylist = { id -> navigate(NavDestination.LocalPlaylistView(id)) },
                            onCreatePlaylist = { showCreatePlaylist = true },
                        )
                        NavDestination.Liked -> LibraryScreen(
                            container = container,
                            initialFilter = LibraryFilter.LIKED,
                            title = "Любимые треки",
                            onOpenAlbum = { id -> navigate(NavDestination.SpotifyAlbumView(id)) },
                            onOpenArtist = { id -> navigate(NavDestination.SpotifyArtistView(id)) },
                            onOpenPlaylist = { id -> navigate(NavDestination.SpotifyPlaylistView(id)) },
                            onOpenLocalPlaylist = { id -> navigate(NavDestination.LocalPlaylistView(id)) },
                            onCreatePlaylist = { showCreatePlaylist = true },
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
                        NavDestination.StreamingServices -> StreamingServicesScreen(
                            container = container,
                            onOpenSpotifyFallback = { showSpotifyAuth = true },
                        )
                        NavDestination.GoogleDrive -> GoogleDriveScreen(container)
                        NavDestination.Extensions -> ExtensionsScreen(container)
                        NavDestination.Settings -> SettingsScreen(
                            container = container,
                            onOpenStreamingServices = { navigate(NavDestination.StreamingServices) },
                            onOpenGoogleDrive = { navigate(NavDestination.GoogleDrive) },
                        )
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
                        onStartWaveForTrack = container::startWaveForTrack,
                        onStartWaveForArtist = { id, name -> container.startWaveForArtist(id, name) },
                        onShareTrack = container::shareTrack,
                        onOpenMeaning = { if (currentTrack != null) showMeaningDialog = true },
                        onJumpToBestPart = if (currentHeatmap != null) ({ container.jumpToBestPart() }) else null,
                        onOpenNerdStats = { showNerdStats = !showNerdStats },
                        videoState = videoState,
                        videoFrameFlow = container.musicVideoFrame,
                        onToggleVideo = container::toggleMusicVideo,
                        onExpandVideo = { fullscreenPlayer = true },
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
                coverShape = settings.coverShape,
                rightPanelMode = rightPanelMode,
                isCenterLyricsOpen = destination == NavDestination.CenterLyrics,
                isAudioStudioOpen = destination == NavDestination.AudioStudio,
                dspActive = dspActive,
                hasBestPart = currentHeatmap != null,
                onToggleRightMode = { target ->
                    rightPanelMode = if (rightPanelMode == target) null else target
                },
                onToggleCenterLyrics = { toggleDestination(NavDestination.CenterLyrics) },
                onOpenAudioStudio = { toggleDestination(NavDestination.AudioStudio) },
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
    driveConnected: Boolean = false,
    sleepTimerBadge: String = "",
    availableUpdateVersion: String? = null,
    onOpenUpdateDialog: () -> Unit = {},
    onLogoClick: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onHome: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchClick: () -> Unit,
    onBrowseClick: () -> Unit,
    onOpenNewReleases: () -> Unit = {},
    onOpenStreamingServices: () -> Unit = {},
    onOpenGoogleDrive: () -> Unit = {},
    onOpenSleepTimer: () -> Unit = {},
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

        // Right: Update pill, Notifications, Account menu (Stats, Extensions, Settings)
        Row(
            modifier = Modifier.weight(0.26f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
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
            }
            TopUtilityIcon(
                icon = Icons.Default.Notifications,
                contentDescription = "Новые релизы",
                active = current == NavDestination.NewReleases,
                onClick = onOpenNewReleases,
            )

            // Account Avatar Pill with dropdown menu for secondary app pages
            var profileMenuOpen by remember { mutableStateOf(false) }
            Box(modifier = Modifier.size(38.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(palette.surfaceRaised)
                        .clickable { profileMenuOpen = true },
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
                DropdownMenu(
                    expanded = profileMenuOpen,
                    onDismissRequest = { profileMenuOpen = false },
                    containerColor = palette.surfaceRaised,
                ) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                Icons.Default.Person,
                                contentDescription = null,
                                tint = if (authState.isSignedIn) palette.accent else palette.textPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        text = {
                            Text(
                                text = authState.user?.displayName ?: "Войти в Spotify",
                                color = palette.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        },
                        onClick = {
                            profileMenuOpen = false
                            onOpenAccount()
                        },
                    )
                    HorizontalDivider(color = palette.outline.copy(alpha = 0.5f))
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                Icons.Default.LibraryMusic,
                                contentDescription = null,
                                tint = if (authState.isSignedIn) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        text = { Text("Стриминговые сервисы", color = palette.textPrimary, fontSize = 13.sp) },
                        onClick = {
                            profileMenuOpen = false
                            onOpenStreamingServices()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                Icons.Default.Cloud,
                                contentDescription = null,
                                tint = if (driveConnected) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        text = { Text("Google Диск", color = palette.textPrimary, fontSize = 13.sp) },
                        onClick = {
                            profileMenuOpen = false
                            onOpenGoogleDrive()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                Icons.Default.Bedtime,
                                contentDescription = null,
                                tint = if (sleepTimerBadge.isNotBlank()) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        text = {
                            Text(
                                text = if (sleepTimerBadge.isNotBlank()) "Таймер сна · $sleepTimerBadge" else "Таймер сна",
                                color = palette.textPrimary,
                                fontSize = 13.sp,
                            )
                        },
                        onClick = {
                            profileMenuOpen = false
                            onOpenSleepTimer()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Insights, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp)) },
                        text = { Text("Статистика", color = palette.textPrimary, fontSize = 13.sp) },
                        onClick = {
                            profileMenuOpen = false
                            onOpenStats()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Extension, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp)) },
                        text = { Text("Расширения", color = palette.textPrimary, fontSize = 13.sp) },
                        onClick = {
                            profileMenuOpen = false
                            onOpenExtensions()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp)) },
                        text = { Text("Настройки", color = palette.textPrimary, fontSize = 13.sp) },
                        onClick = {
                            profileMenuOpen = false
                            onOpenSettings()
                        },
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
    val style = LocalSpotishitStyle.current
    val hasWallpaper = LocalSpotishitSkin.current?.wallpaperPath != null
    var searchOpen by remember { mutableStateOf(false) }
    var filterText by remember { mutableStateOf("") }

    val width = if (collapsed) 64.dp else 248.dp
    val q = filterText.trim()

    val shownSpotifyPlaylists = remember(spotifyPlaylists, q) {
        spotifyPlaylists.filter { q.isEmpty() || it.name.contains(q, true) }
    }
    val shownLocalPlaylists = remember(localPlaylists, q) {
        localPlaylists.filter { q.isEmpty() || it.name.contains(q, true) }
    }
    val ownerFallback = authState.user?.displayName ?: "Spotify"

    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .spotishitPaneSurface(palette, style, hasWallpaper = hasWallpaper)
            .padding(top = 8.dp, bottom = 8.dp),
    ) {
        // Subtle top collapse toggle
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onToggleCollapse, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = if (collapsed) Icons.Default.ChevronRight else Icons.Default.ChevronLeft,
                    contentDescription = if (collapsed) "Развернуть меню" else "Свернуть меню",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Primary navigation
            item(key = "nav-home") {
                SidebarNavItem(
                    label = "Главная",
                    icon = if (current == NavDestination.Home) Icons.Default.Home else Icons.Outlined.Home,
                    selected = current == NavDestination.Home,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.Home) },
                )
            }
            item(key = "nav-search") {
                SidebarNavItem(
                    label = "Поиск",
                    icon = Icons.Default.Search,
                    selected = current == NavDestination.Search,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.Search) },
                )
            }
            item(key = "nav-recents") {
                SidebarNavItem(
                    label = "Недавние",
                    icon = Icons.Default.History,
                    selected = current == NavDestination.Stats,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.Stats) },
                )
            }

            // Library section
            item(key = "sec-library") {
                if (collapsed) {
                    Spacer(Modifier.height(10.dp))
                } else {
                    SidebarSectionHeader(title = "Медиатека")
                }
            }
            item(key = "lib-songs") {
                SidebarNavItem(
                    label = "Треки",
                    icon = Icons.Default.MusicNote,
                    selected = current == NavDestination.Liked,
                    collapsed = collapsed,
                    badge = likedCount.takeIf { it > 0 }?.toString(),
                    onClick = { onSelect(NavDestination.Liked) },
                )
            }
            item(key = "lib-albums") {
                SidebarNavItem(
                    label = "Альбомы",
                    icon = Icons.Default.Album,
                    selected = current == NavDestination.LibraryAlbums,
                    collapsed = collapsed,
                    badge = spotifyAlbums.size.takeIf { it > 0 }?.toString(),
                    onClick = { onSelect(NavDestination.LibraryAlbums) },
                )
            }
            item(key = "lib-artists") {
                SidebarNavItem(
                    label = "Исполнители",
                    icon = Icons.Default.Person,
                    selected = current == NavDestination.LibraryArtists,
                    collapsed = collapsed,
                    badge = spotifyArtists.size.takeIf { it > 0 }?.toString(),
                    onClick = { onSelect(NavDestination.LibraryArtists) },
                )
            }
            item(key = "lib-playlists") {
                SidebarNavItem(
                    label = "Плейлисты",
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    selected = current == NavDestination.LibraryPlaylists,
                    collapsed = collapsed,
                    badge = (spotifyPlaylists.size + localPlaylists.size).takeIf { it > 0 }?.toString(),
                    onClick = { onSelect(NavDestination.LibraryPlaylists) },
                )
            }
            if (localTracksCount > 0 || downloadsCount > 0) {
                item(key = "lib-local") {
                    SidebarNavItem(
                        label = "Локальные",
                        icon = Icons.Default.Folder,
                        selected = current == NavDestination.Library,
                        collapsed = collapsed,
                        badge = (localTracksCount + downloadsCount).toString(),
                        onClick = { onSelect(NavDestination.Library) },
                    )
                }
            }

            // Desktop Modes section
            item(key = "sec-modes") {
                if (collapsed) {
                    Spacer(Modifier.height(10.dp))
                } else {
                    SidebarSectionHeader(title = "Режимы")
                }
            }
            item(key = "mode-releases") {
                SidebarNavItem(
                    label = "Новые релизы",
                    icon = Icons.Default.Notifications,
                    selected = current == NavDestination.NewReleases,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.NewReleases) },
                )
            }
            item(key = "mode-podcasts") {
                SidebarNavItem(
                    label = "Подкасты",
                    icon = Icons.Default.Podcasts,
                    selected = current == NavDestination.Podcasts,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.Podcasts) },
                )
            }
            item(key = "mode-audiobooks") {
                SidebarNavItem(
                    label = "Аудиокниги",
                    icon = Icons.AutoMirrored.Filled.MenuBook,
                    selected = current == NavDestination.Audiobooks,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.Audiobooks) },
                )
            }
            item(key = "mode-wrapped") {
                SidebarNavItem(
                    label = "Replay / Итоги",
                    icon = Icons.Default.AutoAwesome,
                    selected = current == NavDestination.Wrapped,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.Wrapped) },
                )
            }
            item(key = "mode-reels") {
                SidebarNavItem(
                    label = "Лента превью",
                    icon = Icons.Default.Explore,
                    selected = current == NavDestination.DiscoverReels,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.DiscoverReels) },
                )
            }
            item(key = "mode-aimix") {
                SidebarNavItem(
                    label = "Моя волна",
                    icon = Icons.Default.AutoFixHigh,
                    selected = current == NavDestination.AiPlaylistBuilder,
                    collapsed = collapsed,
                    onClick = { onSelect(NavDestination.AiPlaylistBuilder) },
                )
            }

            // Playlists list section
            if (!collapsed) {
                item(key = "sec-my-playlists") {
                    SidebarSectionHeader(
                        title = "Мои плейлисты",
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) filterText = "" }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Default.Search, contentDescription = "Фильтр плейлистов", tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                                }
                                IconButton(onClick = onCreatePlaylist, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Default.Add, contentDescription = "Создать плейлист", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                    )
                }
                if (searchOpen) {
                    item(key = "playlist-filter-field") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .height(30.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.surfaceSoft)
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.Search, null, tint = palette.textSecondary, modifier = Modifier.size(14.dp))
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
                                contentDescription = "Очистить поиск",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(13.dp).clickable {
                                    filterText = ""
                                    searchOpen = false
                                },
                            )
                        }
                    }
                }
                items(shownSpotifyPlaylists, key = { "sp-${it.id}" }) { pl ->
                    SidebarPlaylistRow(
                        title = pl.name,
                        subtitle = pl.owner?.displayName ?: ownerFallback,
                        imageUrl = pl.images.bestUrl(),
                        selected = (current as? NavDestination.SpotifyPlaylistView)?.playlistId == pl.id,
                        onClick = { onSelect(NavDestination.SpotifyPlaylistView(pl.id)) },
                    )
                }
                items(shownLocalPlaylists, key = { "loc-${it.id}" }) { pl ->
                    SidebarPlaylistRow(
                        title = pl.name,
                        subtitle = "${pl.trackIds.size} трек.",
                        imageUrl = null,
                        selected = (current as? NavDestination.LocalPlaylistView)?.playlistId == pl.id,
                        onClick = { onSelect(NavDestination.LocalPlaylistView(pl.id)) },
                    )
                }
            } else {
                item(key = "collapsed-add-pl") {
                    Spacer(Modifier.height(6.dp))
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        IconButton(onClick = onCreatePlaylist, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Add, contentDescription = "Создать плейлист", tint = palette.textSecondary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun SidebarSectionHeader(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalSpotishitPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 6.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.textSecondary.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
private fun SidebarNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    collapsed: Boolean,
    badge: String? = null,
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
    val fg = when {
        selected -> palette.textPrimary
        hovered -> palette.textPrimary
        else -> palette.textSecondary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = if (collapsed) 0.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = fg,
            modifier = Modifier.size(20.dp),
        )
        if (!collapsed) {
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (badge != null) {
                Text(
                    text = badge,
                    fontSize = 11.sp,
                    color = palette.textSecondary.copy(alpha = 0.7f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SidebarPlaylistRow(
    title: String,
    subtitle: String,
    imageUrl: String?,
    selected: Boolean,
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
            .height(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ArtworkThumbnail(
            artworkUrl = imageUrl,
            size = 26.dp,
            shape = RoundedCornerShape(4.dp),
        )
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) palette.textPrimary else palette.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (hovered && subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                fontSize = 10.sp,
                color = palette.textSecondary.copy(alpha = 0.65f),
                maxLines = 1,
            )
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
    val settings by container.settingsRepository.settings.collectAsState()
    val karaokeState by container.karaokeState.collectAsState()
    val videoState by container.musicVideoState.collectAsState()
    val activeTrack by container.currentTrack.collectAsState()
    val track = activeTrack
    val isPlaying by remember {
        container.playbackSnapshot.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsState(initial = false)
    DisposableEffect(videoState.enabled) {
        if (!videoState.enabled) {
            container.audioEngine.acquireSpectrum()
            onDispose { container.audioEngine.releaseSpectrum() }
        } else {
            onDispose {}
        }
    }
    val artPalette = rememberArtworkPalette(
        artworkPath = track?.artworkPath,
        artworkUrl = track?.artworkUrl,
    )
    AdaptiveMeshBackdrop(
        artworkPalette = artPalette,
        beatEnergyFlow = if (isPlaying && !videoState.enabled) container.spectrumBars else null,
        style = settings.playerBackdropStyle,
        videoFrameFlow = if (videoState.enabled) container.musicVideoFrame else null,
        videoDimAlpha = 0.50f,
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (track != null) {
                        if (track.sourceType != com.music.spotui.desktop.domain.model.TrackSourceType.LOCAL) {
                            val videoColor = if (videoState.status == VideoStatus.PLAYING) Color(0xFF1ED760) else Color(0xFFF5A623)
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (videoState.enabled) videoColor.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.10f),
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (videoState.enabled) videoColor.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.20f),
                                        shape = RoundedCornerShape(50),
                                    )
                                    .clickable(onClick = container::toggleMusicVideo)
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    Icons.Default.OndemandVideo,
                                    contentDescription = null,
                                    tint = if (videoState.enabled) videoColor else Color.White,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = if (videoState.status == VideoStatus.LOADING) "Клип…" else "Клип",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                            }
                        }
                        val karaokeColor = if (karaokeState.mode == KaraokeMode.AI) Color(0xFF1ED760) else Color(0xFFF5A623)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (karaokeState.isOn) karaokeColor.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.10f),
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (karaokeState.isOn) karaokeColor.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.20f),
                                    shape = RoundedCornerShape(50),
                                )
                                .clickable(onClick = container::toggleKaraoke)
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                Icons.Default.Mic,
                                contentDescription = null,
                                tint = if (karaokeState.isOn) karaokeColor else Color.White,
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
                                color = Color.White,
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
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    KaraokeControlBar(
                        state = karaokeState,
                        onVocalLevelChange = container::setKaraokeVocalLevel,
                        onDisable = container::toggleKaraoke,
                        onDarkBackdrop = true,
                    )
                }
            }
            StudioLyricsView(
                lyrics = lyrics,
                loading = lyricsLoading,
                playbackSnapshotFlow = container.playbackSnapshot,
                fontScale = fontScale,
                fullscreen = true,
                karaokeMode = karaokeState.isOn,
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
    coverShape: CoverShape = CoverShape.ROUNDED,
    rightPanelMode: RightPanelMode?,
    isCenterLyricsOpen: Boolean,
    isAudioStudioOpen: Boolean,
    dspActive: Boolean = false,
    hasBestPart: Boolean = false,
    onToggleRightMode: (RightPanelMode) -> Unit,
    onToggleCenterLyrics: () -> Unit,
    onOpenAudioStudio: () -> Unit,
    onJumpToBestPart: () -> Unit = {},
    onOpenArtist: (String) -> Unit,
    onOpenFullscreen: () -> Unit,
    container: AppContainer,
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val activeSkin = LocalSpotishitSkin.current
    val playerBarBitmap = rememberSkinBitmap(activeSkin?.playerBarPath)
    val useLedViz = activeSkin?.winampLedVisualizer == true
    val activeTrack by container.currentTrack.collectAsState()
    val track = activeTrack
    val isPlaying by remember {
        container.playbackSnapshot.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsState(initial = false)
    val status by remember {
        container.playbackSnapshot.map { it.status }.distinctUntilChanged()
    }.collectAsState(initial = PlaybackStatus.IDLE)
    val errorMessage by remember {
        container.playbackSnapshot.map { it.errorMessage }.distinctUntilChanged()
    }.collectAsState(initial = null)
    val volume by remember {
        container.playbackSnapshot.map { it.volume }.distinctUntilChanged()
    }.collectAsState(initial = 0.85f)
    val isBuffering = status == PlaybackStatus.BUFFERING
    val isMuted = volume <= 0.01f

    DisposableEffect(useLedViz) {
        if (useLedViz) {
            container.audioEngine.acquireSpectrum()
            onDispose { container.audioEngine.releaseSpectrum() }
        } else {
            onDispose {}
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(82.dp)
            .background(palette.background),
    ) {
        if (playerBarBitmap != null && activeSkin != null) {
            Image(
                bitmap = playerBarBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = activeSkin.manifest.playerBarAlpha.coerceIn(0.05f, 1f),
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.background.copy(alpha = if (palette.isDark) 0.35f else 0.25f)),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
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
                    StyledTrackArtwork(
                        artworkPath = track.artworkPath,
                        artworkUrl = track.artworkUrl,
                        coverShape = coverShape,
                        isPlaying = isPlaying,
                        roundedCorner = style.artworkRadius,
                        modifier = Modifier.size(56.dp),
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
                        text = if (status == PlaybackStatus.ERROR && !errorMessage.isNullOrBlank()) {
                            errorMessage!!
                        } else {
                            track.displayArtist
                        },
                        fontSize = 11.sp,
                        color = if (status == PlaybackStatus.ERROR) palette.highlight else palette.textSecondary,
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
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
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

            IsolatedProgressSliderRow(
                snapshotFlow = container.playbackSnapshot,
                trackKey = track?.id,
                onSeekMs = container::seekToMs,
                textColor = palette.textSecondary,
                timeWidth = 34.dp,
            )
        }

        // Right: Panel Toggles + More Menu + Volume + Fullscreen (30%)
        Row(
            modifier = Modifier.weight(0.30f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        ) {
            if (useLedViz) {
                IsolatedBeatVisualizer(
                    spectrumFlow = container.spectrumBars,
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .width(86.dp)
                        .height(30.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 3.dp, vertical = 2.dp),
                )
            }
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
                contentDescription = "Эквалайзер и DSP",
                active = isAudioStudioOpen || dspActive,
                onClick = onOpenAudioStudio,
            )
            if (track != null) {
                TransportToggleIcon(
                    icon = Icons.Default.AutoFixHigh,
                    contentDescription = "Моя волна по треку",
                    active = false,
                    onClick = { container.startWaveForTrack(track) },
                )
                if (hasBestPart) {
                    DesktopIconTooltip(text = "Лучший момент трека", preferAbove = true) {
                        IconButton(onClick = onJumpToBestPart, modifier = Modifier.size(30.dp)) {
                            Icon(
                                Icons.Default.LocalFireDepartment,
                                contentDescription = "Лучший момент трека",
                                tint = Color(0xFFFF8C42),
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            DesktopIconTooltip(text = if (isMuted) "Включить звук" else "Выключить звук", preferAbove = true) {
                IconButton(onClick = container::toggleMute, modifier = Modifier.size(30.dp)) {
                    Icon(
                        if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = if (isMuted) "Включить звук" else "Выключить звук",
                        tint = if (isMuted) palette.highlight else palette.textSecondary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            SpotifySlimSlider(
                value = volume,
                onValueChange = { vol -> container.updateAudioConfig { it.copy(masterVolume = vol) } },
                modifier = Modifier.width(96.dp),
            )
            DesktopIconTooltip(text = "На весь экран", preferAbove = true) {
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
    val activeTrack by container.currentTrack.collectAsState()
    val track = activeTrack
    val isPlaying by remember {
        container.playbackSnapshot.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsState(initial = false)
    val karaokeState by container.karaokeState.collectAsState()
    val videoState by container.musicVideoState.collectAsState()
    var cinemaOnly by remember { mutableStateOf(false) }
    val showCinema = cinemaOnly && videoState.enabled
    var showKaraokeMenu by remember { mutableStateOf(false) }

    LaunchedEffect(karaokeState.isOn) {
        if (!karaokeState.isOn) showKaraokeMenu = false
    }

    DisposableEffect(showCinema) {
        if (!showCinema) {
            container.audioEngine.acquireSpectrum()
            onDispose { container.audioEngine.releaseSpectrum() }
        } else {
            onDispose {}
        }
    }

    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
    }

    val artPalette = rememberArtworkPalette(
        artworkPath = track?.artworkPath,
        artworkUrl = track?.artworkUrl,
    )

    AdaptiveMeshBackdrop(
        artworkPalette = artPalette,
        beatEnergyFlow = if (isPlaying && !videoState.enabled) container.spectrumBars else null,
        style = backdropStyle,
        videoFrameFlow = if (videoState.enabled) container.musicVideoFrame else null,
        videoDimAlpha = if (showCinema) 0.18f else 0.46f,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Main).changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Unified frosted-glass top-right toolbar (never overlaps lyrics lines)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.38f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    FullscreenToolbarPill(
                        text = "Караоке",
                        icon = Icons.Default.Mic,
                        active = karaokeState.isOn,
                        loading = karaokeState.mode == KaraokeMode.PREPARING,
                        enabled = track != null,
                        statusDotColor = if (karaokeState.mode == KaraokeMode.AI) Color(0xFF1ED760) else null,
                        trailingIcon = if (karaokeState.isOn) {
                            if (showKaraokeMenu) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown
                        } else null,
                        onClick = {
                            if (!karaokeState.isOn) {
                                container.toggleKaraoke()
                            } else {
                                showKaraokeMenu = !showKaraokeMenu
                            }
                        },
                    )
                    if (track != null && track.sourceType != com.music.spotui.desktop.domain.model.TrackSourceType.LOCAL) {
                        FullscreenToolbarPill(
                            text = "Клип",
                            icon = Icons.Default.OndemandVideo,
                            active = videoState.enabled,
                            loading = videoState.status == VideoStatus.LOADING,
                            statusDotColor = if (videoState.enabled && videoState.status == VideoStatus.PLAYING) Color(0xFF1ED760) else null,
                            onClick = container::toggleMusicVideo,
                        )
                    }
                    AnimatedVisibility(
                        visible = videoState.enabled,
                        enter = fadeIn(tween(150)) + expandHorizontally(tween(180)),
                        exit = fadeOut(tween(120)) + shrinkHorizontally(tween(150)),
                    ) {
                        FullscreenToolbarPill(
                            text = if (showCinema) "Текст" else "Кинорежим",
                            icon = if (showCinema) Icons.Default.Lyrics else Icons.Default.SmartDisplay,
                            active = showCinema,
                            onClick = { cinemaOnly = !cinemaOnly },
                        )
                    }
                }
                val closeInteraction = remember { MutableInteractionSource() }
                val closeHovered by closeInteraction.collectIsHoveredAsState()
                DesktopIconTooltip(text = "Закрыть (Esc)") {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = if (closeHovered) 0.58f else 0.38f))
                            .border(
                                width = 1.dp,
                                color = Color.White.copy(alpha = if (closeHovered) 0.24f else 0.14f),
                                shape = CircleShape,
                            )
                            .hoverable(closeInteraction)
                            .clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Закрыть", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (showCinema) {
                    // Edge-to-edge cinema mode with centered floating translucent transport bar
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 920.dp)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.Black.copy(alpha = 0.56f))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                                .padding(horizontal = 24.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            IsolatedProgressSliderRow(
                                snapshotFlow = container.playbackSnapshot,
                                trackKey = track?.id,
                                onSeekMs = container::seekToMs,
                                textColor = Color.White.copy(alpha = 0.8f),
                                timeWidth = 38.dp,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        track?.title.orEmpty(),
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        track?.displayArtist.orEmpty(),
                                        fontSize = 12.sp,
                                        color = Color.White.copy(alpha = 0.78f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = container::skipPrevious) {
                                        Icon(Icons.Default.SkipPrevious, contentDescription = "Предыдущий", tint = Color.White, modifier = Modifier.size(28.dp))
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(CircleShape)
                                            .background(Color.White)
                                            .clickable { container.togglePlayPause() },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = "Воспроизведение / Пауза",
                                            tint = Color.Black,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }
                                    IconButton(onClick = container::skipNext) {
                                        Icon(Icons.Default.SkipNext, contentDescription = "Следующий", tint = Color.White, modifier = Modifier.size(28.dp))
                                    }
                                }
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                                    if (track != null) {
                                        SpotifyAddCircleButton(
                                            saved = isTrackLiked,
                                            onClick = { container.toggleLike(track) },
                                            size = 22.dp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .widthIn(max = 1280.dp)
                            .fillMaxSize()
                            .padding(horizontal = 48.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.width(360.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            StyledTrackArtwork(
                                artworkPath = track?.artworkPath,
                                artworkUrl = track?.artworkUrl,
                                coverShape = coverShape,
                                isPlaying = isPlaying,
                                roundedCorner = LocalSpotishitStyle.current.cardRadius.coerceAtLeast(4.dp),
                                shadowElevation = 28.dp,
                                glowColor = artPalette.accent,
                                showRim = true,
                                modifier = Modifier.size(320.dp),
                            )
                            Spacer(Modifier.height(22.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val metaShadow = Shadow(
                                        color = Color.Black.copy(alpha = 0.70f),
                                        offset = Offset(0f, 2f),
                                        blurRadius = 8f,
                                    )
                                    Text(
                                        track?.title.orEmpty(),
                                        style = MaterialTheme.typography.headlineSmall.copy(shadow = metaShadow),
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val subtitleLine = track?.let { t ->
                                        val albumPart = t.displayAlbum.takeIf {
                                            it.isNotBlank() && !it.equals("Unknown Album", ignoreCase = true)
                                        }
                                        listOfNotNull(t.displayArtist.takeIf { it.isNotBlank() }, albumPart).joinToString(" · ")
                                    }.orEmpty()
                                    if (subtitleLine.isNotEmpty()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            subtitleLine,
                                            style = MaterialTheme.typography.bodyMedium.copy(shadow = metaShadow),
                                            color = Color.White.copy(alpha = 0.78f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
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
                            IsolatedBeatVisualizer(
                                spectrumFlow = container.spectrumBars,
                                barColor = Color.White.copy(alpha = 0.72f),
                                modifier = Modifier.fillMaxWidth().height(34.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            IsolatedProgressSliderRow(
                                snapshotFlow = container.playbackSnapshot,
                                trackKey = track?.id,
                                onSeekMs = container::seekToMs,
                                textColor = Color.White.copy(alpha = 0.78f),
                                timeWidth = 36.dp,
                            )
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
                                        .background(Color.White)
                                        .clickable { container.togglePlayPause() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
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
                        }

                        StudioLyricsView(
                            lyrics = lyrics,
                            loading = lyricsLoading,
                            playbackSnapshotFlow = container.playbackSnapshot,
                            fontScale = fontScale,
                            fullscreen = true,
                            karaokeMode = karaokeState.isOn,
                            transparentBackground = true,
                            accentOverride = Color.White,
                            offsetNudgeMs = offsetNudgeMs,
                            onNudgeOffsetMs = container::nudgeLyricsOffsetMs,
                            onReloadLyrics = container::reloadCurrentLyrics,
                            onSeekMs = container::seekToMs,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        }

        // Click-outside scrim + floating Karaoke popover anchored beneath the top-right toolbar
        if (showKaraokeMenu && karaokeState.isOn) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showKaraokeMenu = false },
                    ),
            )
        }
        AnimatedVisibility(
            visible = showKaraokeMenu && karaokeState.isOn,
            enter = fadeIn(tween(150)) + expandVertically(expandFrom = Alignment.Top, animationSpec = tween(180)),
            exit = fadeOut(tween(120)) + shrinkVertically(shrinkTowards = Alignment.Top, animationSpec = tween(140)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 64.dp, end = 24.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(336.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                KaraokeControlBar(
                    state = karaokeState,
                    onVocalLevelChange = container::setKaraokeVocalLevel,
                    onDisable = {
                        showKaraokeMenu = false
                        container.toggleKaraoke()
                    },
                    onDarkBackdrop = true,
                    elevatedPopover = true,
                )
            }
        }
    }
}

@Composable
private fun FullscreenToolbarPill(
    text: String,
    icon: ImageVector,
    active: Boolean,
    loading: Boolean = false,
    enabled: Boolean = true,
    statusDotColor: Color? = null,
    trailingIcon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val targetBg = when {
        active -> Color.White
        hovered && enabled -> Color.White.copy(alpha = 0.14f)
        else -> Color.Transparent
    }
    val targetFg = when {
        active -> Color(0xFF121212)
        enabled -> Color.White.copy(alpha = 0.90f)
        else -> Color.White.copy(alpha = 0.38f)
    }
    val bg by animateColorAsState(targetValue = targetBg, animationSpec = tween(durationMillis = 160))
    val fg by animateColorAsState(targetValue = targetFg, animationSpec = tween(durationMillis = 160))

    Row(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .hoverable(interactionSource, enabled = enabled)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = fg,
                strokeWidth = 1.8.dp,
                modifier = Modifier.size(13.dp),
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
        )
        if (!loading && statusDotColor != null) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(statusDotColor),
            )
        }
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = fg.copy(alpha = 0.8f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun IsolatedProgressSliderRow(
    snapshotFlow: kotlinx.coroutines.flow.StateFlow<PlaybackSnapshot>,
    trackKey: String?,
    onSeekMs: (Long) -> Unit,
    textColor: Color,
    timeWidth: androidx.compose.ui.unit.Dp,
) {
    val snapshot by snapshotFlow.collectAsState()
    var previewSeek by remember(trackKey) { mutableStateOf<Float?>(null) }
    val displayedFrac = previewSeek ?: snapshot.progressFraction
    val displayedPosMs = previewSeek
        ?.takeIf { snapshot.durationMs > 0L }
        ?.let { (it * snapshot.durationMs).toLong() }
        ?: snapshot.positionMs

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = formatDuration(displayedPosMs),
            fontSize = 11.sp,
            color = textColor,
            modifier = Modifier.width(timeWidth),
        )
        SpotifySlimSlider(
            value = displayedFrac,
            enabled = snapshot.durationMs > 0L,
            onValueChange = { previewSeek = it },
            onValueChangeFinished = { frac ->
                previewSeek = null
                if (snapshot.durationMs > 0L) onSeekMs((frac * snapshot.durationMs).toLong())
            },
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatDuration(snapshot.durationMs),
            fontSize = 11.sp,
            color = textColor,
            modifier = Modifier.width(timeWidth),
        )
    }
}

@Composable
private fun IsolatedBeatVisualizer(
    spectrumFlow: kotlinx.coroutines.flow.StateFlow<FloatArray>,
    barColor: Color? = null,
    modifier: Modifier = Modifier,
) {
    val bars by spectrumFlow.collectAsState()
    BeatVisualizerCanvas(bars = bars, barColor = barColor, modifier = modifier)
}

@Composable
private fun BeatVisualizerCanvas(
    bars: FloatArray,
    barColor: Color? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val activeSkin = LocalSpotishitSkin.current
    val resolvedColor = barColor ?: palette.accent
    val peaks = remember(bars.size) { FloatArray(bars.size) }

    Canvas(modifier = modifier) {
        if (bars.isEmpty()) return@Canvas
        val count = bars.size
        if (activeSkin != null && activeSkin.winampLedVisualizer && activeSkin.visualizerColors.isNotEmpty()) {
            val ledColors = activeSkin.visualizerColors
            val peakColor = activeSkin.visualizerPeakColor ?: Color.White
            val gapX = 2f
            val barWidth = ((size.width - gapX * (count - 1)) / count).coerceAtLeast(2f)
            val segments = 12
            val gapY = 2f
            val segHeight = ((size.height - gapY * (segments - 1)) / segments).coerceAtLeast(1.5f)
            for (i in 0 until count) {
                val level = bars[i].coerceIn(0f, 1f)
                val lit = (level * segments).toInt().coerceIn(0, segments)
                val prevPeak = peaks[i]
                val nextPeak = if (level >= prevPeak) level else (prevPeak - 0.025f).coerceAtLeast(0f)
                peaks[i] = nextPeak
                val x = i * (barWidth + gapX)
                for (s in 0 until lit) {
                    val colorIdx = ((s.toFloat() / (segments - 1).coerceAtLeast(1)) * (ledColors.lastIndex)).toInt()
                        .coerceIn(0, ledColors.lastIndex)
                    val y = size.height - (s + 1) * segHeight - s * gapY
                    drawRect(
                        color = ledColors[colorIdx],
                        topLeft = Offset(x, y),
                        size = Size(barWidth, segHeight),
                    )
                }
                val peakSeg = (nextPeak * segments).toInt().coerceIn(0, segments - 1)
                if (nextPeak > 0.05f) {
                    val py = size.height - (peakSeg + 1) * segHeight - peakSeg * gapY
                    drawRect(
                        color = peakColor,
                        topLeft = Offset(x, py),
                        size = Size(barWidth, segHeight),
                    )
                }
            }
        } else {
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
}
