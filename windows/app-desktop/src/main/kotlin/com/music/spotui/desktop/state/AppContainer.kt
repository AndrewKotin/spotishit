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

package com.music.spotui.desktop.state

import com.metrolist.spotify.SpotifyArtistOverview
import com.metrolist.spotify.models.SpotifyAlbum
import com.metrolist.spotify.models.SpotifyArtist
import com.metrolist.spotify.models.SpotifyEpisodeDetails
import com.metrolist.spotify.models.SpotifyHomeFeed
import com.metrolist.spotify.models.SpotifyPlaylist
import com.metrolist.spotify.models.SpotifyUser
import com.music.spotui.desktop.audio.decoder.AudioDecoderFactory
import com.music.spotui.desktop.audio.decoder.FfmpegPcmSource
import com.music.spotui.desktop.audio.karaoke.KaraokeState
import com.music.spotui.desktop.audio.mixer.AudioEngineTelemetry
import com.music.spotui.desktop.audio.mixer.AutomixPlanner
import com.music.spotui.desktop.audio.mixer.AutomixTransitionPlan
import com.music.spotui.desktop.audio.mixer.DualDeckAudioEngine
import com.music.spotui.desktop.audio.mixer.JavaSoundAudioSink
import com.music.spotui.desktop.data.cache.DiskSmartCache
import com.music.spotui.desktop.data.db.SqliteLibraryRepository
import com.music.spotui.desktop.data.local.LocalMusicScanner
import com.music.spotui.desktop.data.settings.JsonSettingsRepository
import com.music.spotui.desktop.domain.model.AppSettings
import com.music.spotui.desktop.domain.model.AudioPipelineConfig
import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.ListeningStatsSummary
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.PersistedPlaybackSession
import com.music.spotui.desktop.domain.model.PlaybackSnapshot
import com.music.spotui.desktop.domain.model.PlaybackStatus
import com.music.spotui.desktop.domain.model.QueueState
import com.music.spotui.desktop.domain.model.RepeatMode
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.domain.ports.ResolvedStream
import com.music.spotui.desktop.domain.queue.QueueController
import com.music.spotui.desktop.extensions.host.DesktopExtensionHost
import com.music.spotui.desktop.lyrics.meaning.GeniusMeaningService
import com.music.spotui.desktop.lyrics.resolver.DesktopLyricsResolver
import com.music.spotui.desktop.platform.DesktopPlatform
import com.music.spotui.desktop.platform.DesktopPlatformCallbacks
import com.music.spotui.desktop.platform.MediaKeyAction
import com.music.spotui.desktop.platform.NoOpDesktopPlatform
import com.music.spotui.desktop.platform.windows.WindowsDesktopPlatform
import com.music.spotui.desktop.streaming.BestPartService
import com.music.spotui.desktop.streaming.LibriVoxBook
import com.music.spotui.desktop.streaming.LibriVoxService
import com.music.spotui.desktop.streaming.SponsorSegment
import com.music.spotui.desktop.streaming.SponsorSkipService
import com.music.spotui.desktop.streaming.SpotifyAuthState
import com.music.spotui.desktop.streaming.SpotifyCatalogService
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.toDesktopTrack
import com.music.spotui.desktop.streaming.SpotifySessionManager
import com.music.spotui.desktop.streaming.TrackHeatmap
import com.music.spotui.desktop.streaming.YouTubeStreamResolver
import com.music.spotui.desktop.streaming.scrobble.DesktopScrobbler
import com.music.spotui.desktop.ui.components.DesktopArtworkLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Central desktop application container & playback coordinator connecting Domain, Audio Engine,
 * Data/SmartCache, Offline Downloads, Word-Synced Lyrics, Orpheon Extensions,
 * Spotify Catalog + Auth, built-in YouTube Stream Resolver, and OS Platform integration.
 */
class AppContainer(
    val appDataDir: File = defaultAppDataDir(),
) : Closeable {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val networkMonitor = NetworkMonitor(scope)
    private val sessionJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val playbackSessionFile = File(appDataDir, "playback-session.json")

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    val settingsRepository = JsonSettingsRepository(File(appDataDir, "settings.json"))
    val libraryRepository = SqliteLibraryRepository(File(appDataDir, "library.db"))
    val localScanner = LocalMusicScanner(File(appDataDir, "cache/artwork"))
    val smartCache = DiskSmartCache(
        cacheDir = File(appDataDir, "cache/audio"),
        limitMb = settingsRepository.settings.value.cacheLimitMb,
    )
    val extensionHost = DesktopExtensionHost(
        extensionsRoot = File(appDataDir, "extensions"),
        dataRoot = File(appDataDir, "extensions-data"),
        onToast = { showToast(it) },
    )

    // Spotify Auth, Catalog & built-in YouTube Audio Stream Resolver
    val spotifySession = SpotifySessionManager(File(appDataDir, "spotify-session.json"))
    val spotifyCatalog = SpotifyCatalogService(spotifySession)
    val youtubeResolver = YouTubeStreamResolver(
        videoMapFile = File(appDataDir, "cache/yt-video-map.json"),
    )
    private val spotifySnapshotFile = File(appDataDir, "cache/spotify-snapshot.json")

    @Serializable
    private data class SpotifyLibrarySnapshot(
        val playlists: List<SpotifyPlaylist> = emptyList(),
        val likedTracks: List<Track> = emptyList(),
        val likedTotal: Int = 0,
        val albums: List<SpotifyAlbum> = emptyList(),
        val artists: List<SpotifyArtist> = emptyList(),
    )

    val ffmpegBootstrap = FfmpegBootstrapManager(
        appDataDir = appDataDir,
        scope = scope,
        onToast = { showToast(it) },
    )
    val updateChecker = UpdateChecker(
        appDataDir = appDataDir,
        scope = scope,
    )
    val geniusMeaning = GeniusMeaningService(File(appDataDir, "cache/genius"))
    val bestPartService = BestPartService(File(appDataDir, "cache/best-part-heat.json"))
    val sponsorSkip = SponsorSkipService(File(appDataDir, "cache/sponsor-segments.json"))
    val libriVox = LibriVoxService()

    private val podcastProgressFile = File(appDataDir, "podcast-progress.json")
    private val podcastProgress = ConcurrentHashMap<String, Long>()
    private var activeSponsorSegments: List<SponsorSegment> = emptyList()
    private var activeSponsorEpisodeId: String? = null
    private val skippedSponsorKeys = ConcurrentHashMap.newKeySet<String>()

    val lanServer = LanCompanionServer(
        stateProvider = {
            val snap = audioEngine.snapshot.value
            val q = queueController.state.value
            val upcoming = if (q.currentIndex in q.items.indices && q.currentIndex + 1 < q.items.size) {
                q.items.subList(q.currentIndex + 1, minOf(q.items.size, q.currentIndex + 9))
                    .map { LanQueueItem(it.track.title, it.track.displayArtist) }
            } else emptyList()
            LanPlaybackState(
                title = snap.currentTrack?.title ?: "Spotishit",
                artist = snap.currentTrack?.displayArtist.orEmpty(),
                album = snap.currentTrack?.displayAlbum.orEmpty(),
                artworkUrl = snap.currentTrack?.artworkUrl.orEmpty(),
                isPlaying = snap.isPlaying,
                positionMs = snap.positionMs,
                durationMs = snap.durationMs,
                volume = snap.volume,
                queue = upcoming,
            )
        },
        onPlayPause = { togglePlayPause() },
        onNext = { skipNext() },
        onPrevious = { skipPrevious() },
        onSeekMs = { seekToMs(it) },
        onSetVolume = { v -> updateAudioConfig { it.copy(masterVolume = v) } },
    )

    val sleepTimer = SleepTimerManager(
        scope = scope,
        onFadeMultiplier = { audioEngine.setFadeMultiplier(it) },
        onTriggerPause = { audioEngine.setPlaying(false) },
        onToast = { showToast(it) },
    )

    private val _spotifyNewReleases = MutableStateFlow<List<SpotifyAlbum>>(emptyList())
    val spotifyNewReleases: StateFlow<List<SpotifyAlbum>> = _spotifyNewReleases.asStateFlow()

    private val _newReleasesLoading = MutableStateFlow(false)
    val newReleasesLoading: StateFlow<Boolean> = _newReleasesLoading.asStateFlow()

    private val _currentTrackHeatmap = MutableStateFlow<TrackHeatmap?>(null)
    val currentTrackHeatmap: StateFlow<TrackHeatmap?> = _currentTrackHeatmap.asStateFlow()
    private var heatmapJob: Job? = null

    val downloadManager = DownloadManager(
        downloadsDir = File(appDataDir, "downloads"),
        scope = scope,
        ffmpegPathProvider = { ffmpegBootstrap.resolveExecutable(settingsRepository.settings.value.ffmpegPath) },
        streamResolverChain = { track, quality -> resolveStreamChain(track, quality) },
        qualityProvider = { settingsRepository.settings.value.preferredQuality },
        onToast = { showToast(it) },
    )

    val spotifyAuthState: StateFlow<SpotifyAuthState> = spotifySession.authState

    private val _spotifyHomeFeed = MutableStateFlow<SpotifyHomeFeed?>(null)
    val spotifyHomeFeed: StateFlow<SpotifyHomeFeed?> = _spotifyHomeFeed.asStateFlow()

    private val _selectedHomeFacet = MutableStateFlow("")
    val selectedHomeFacet: StateFlow<String> = _selectedHomeFacet.asStateFlow()

    private val _homeLoading = MutableStateFlow(false)
    val homeLoading: StateFlow<Boolean> = _homeLoading.asStateFlow()

    private val _currentContextTitle = MutableStateFlow("")
    val currentContextTitle: StateFlow<String> = _currentContextTitle.asStateFlow()

    private val artistOverviewCache = ConcurrentHashMap<String, SpotifyArtistOverview>()
    private val _currentArtistOverview = MutableStateFlow<SpotifyArtistOverview?>(null)
    val currentArtistOverview: StateFlow<SpotifyArtistOverview?> = _currentArtistOverview.asStateFlow()
    private var artistOverviewJob: Job? = null

    private val albumDetailsCache = ConcurrentHashMap<String, SpotifyAlbum>()
    private val _currentAlbumDetails = MutableStateFlow<SpotifyAlbum?>(null)
    val currentAlbumDetails: StateFlow<SpotifyAlbum?> = _currentAlbumDetails.asStateFlow()
    private var albumDetailsJob: Job? = null

    private val _spotifyPlaylists = MutableStateFlow<List<SpotifyPlaylist>>(emptyList())
    val spotifyPlaylists: StateFlow<List<SpotifyPlaylist>> = _spotifyPlaylists.asStateFlow()

    private val _spotifyLikedTracks = MutableStateFlow<List<Track>>(emptyList())
    val spotifyLikedTracks: StateFlow<List<Track>> = _spotifyLikedTracks.asStateFlow()

    private val _likedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val likedTrackIds: StateFlow<Set<String>> = _likedTrackIds.asStateFlow()

    private val _spotifyLikedTotal = MutableStateFlow(0)
    val spotifyLikedTotal: StateFlow<Int> = _spotifyLikedTotal.asStateFlow()

    private val _spotifyLikedHasMore = MutableStateFlow(false)
    val spotifyLikedHasMore: StateFlow<Boolean> = _spotifyLikedHasMore.asStateFlow()

    private val _loadingMoreLiked = MutableStateFlow(false)
    val loadingMoreLiked: StateFlow<Boolean> = _loadingMoreLiked.asStateFlow()

    private var likedNextOffset: Int = 0

    private val _spotifyAlbums = MutableStateFlow<List<SpotifyAlbum>>(emptyList())
    val spotifyAlbums: StateFlow<List<SpotifyAlbum>> = _spotifyAlbums.asStateFlow()

    private val _spotifyArtists = MutableStateFlow<List<SpotifyArtist>>(emptyList())
    val spotifyArtists: StateFlow<List<SpotifyArtist>> = _spotifyArtists.asStateFlow()

    val lyricsResolver = DesktopLyricsResolver(
        cacheDir = File(appDataDir, "cache/lyrics"),
        spotifyLyricsProvider = { track ->
            track.spotifyTrackId?.let { spotifyCatalog.fetchSpotifyLyrics(it) }
        },
        extensionLyricsProvider = extensionHost,
        settingsProvider = { settingsRepository.settings.value.lyricsSources },
    )

    private val _listeningStats = MutableStateFlow(ListeningStatsSummary())
    val listeningStats: StateFlow<ListeningStatsSummary> = _listeningStats.asStateFlow()

    @Volatile
    private var activeStatsSinceMs: Long = 0L

    val scrobbler = DesktopScrobbler(
        appDataDir = appDataDir,
        scope = scope,
        onQualifiedListen = { track, playedMs ->
            scope.launch {
                libraryRepository.recordPlayEvent(track, playedMs)
                refreshListeningStats(activeStatsSinceMs)
            }
        },
        onToast = { showToast(it) },
    )

    val decoderFactory = AudioDecoderFactory(
        ffmpegPathProvider = { ffmpegBootstrap.resolveExecutable(settingsRepository.settings.value.ffmpegPath) },
    )
    val queueController = QueueController()
    val audioEngine = DualDeckAudioEngine()

    val platform: DesktopPlatform = if (WindowsDesktopPlatform.isWindowsOs()) {
        WindowsDesktopPlatform()
    } else {
        NoOpDesktopPlatform()
    }

    val playbackSnapshot: StateFlow<PlaybackSnapshot> = audioEngine.snapshot
    val audioTelemetry: StateFlow<AudioEngineTelemetry> = audioEngine.telemetry
    val spectrumBars: StateFlow<FloatArray> = audioEngine.spectrumBars
    val queueState: StateFlow<QueueState> = queueController.state

    // Coarse-grained playback flows so non-seekbar screens do not recompose at 15 Hz
    private val _currentTrack = MutableStateFlow<Track?>(null)
    val currentTrack: StateFlow<Track?> = _currentTrack.asStateFlow()

    private val _currentTrackId = MutableStateFlow<String?>(null)
    val currentTrackId: StateFlow<String?> = _currentTrackId.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _activeSourceLabel = MutableStateFlow("")
    val activeSourceLabel: StateFlow<String> = _activeSourceLabel.asStateFlow()

    private val _currentLyrics = MutableStateFlow<LyricsDocument?>(null)
    val currentLyrics: StateFlow<LyricsDocument?> = _currentLyrics.asStateFlow()

    private val _lyricsLoading = MutableStateFlow(false)
    val lyricsLoading: StateFlow<Boolean> = _lyricsLoading.asStateFlow()

    private val _lyricsOffsetNudgeMs = MutableStateFlow(0L)
    val lyricsOffsetNudgeMs: StateFlow<Long> = _lyricsOffsetNudgeMs.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private var lyricsJob: Job? = null
    private var standbyJob: Job? = null
    private var speculativePrefetchJob: Job? = null
    private var playJob: Job? = null
    private var pendingResumePositionMs: Long = 0L
    private var lastScrobblePlaying: Boolean = false
    private var lastNonZeroVolume: Float = settingsRepository.settings.value.audio.masterVolume.takeIf { it > 0.01f } ?: 0.85f

    init {
        DesktopArtworkLoader.diskCacheDir = File(appDataDir, "cache/artwork").apply { mkdirs() }
        audioEngine.karaoke.setModelDir(File(appDataDir, "karaoke"))
        audioEngine.updateConfig(settingsRepository.settings.value.audio)
        audioEngine.listener = object : DualDeckAudioEngine.Listener {
            override fun onStandbyNeeded(currentTrack: Track) {
                prepareNextTrackStandby()
            }

            override fun onTrackTransitioned(newTrack: Track, promotedFromStandby: Boolean) {
                if (sleepTimer.consumeEndOfTrackIfArmed()) {
                    audioEngine.setPlaying(false)
                    showToast("Таймер сна: трек завершён, воспроизведение остановлено")
                    return
                }
                if (promotedFromStandby) {
                    queueController.advanceNext(manualSkip = false)
                }
                onActiveTrackChanged(newTrack)
                persistPlaybackSessionAsync()
            }

            override fun onTrackEnded(track: Track) {
                if (sleepTimer.consumeEndOfTrackIfArmed()) {
                    audioEngine.setPlaying(false)
                    showToast("Таймер сна: трек завершён, воспроизведение остановлено")
                    return
                }
                scope.launch {
                    val next = queueController.advanceNext(manualSkip = false)
                    if (next != null) startTrack(next)
                }
            }

            override fun onLoudnessMeasured(track: Track, integratedLufs: Float) {
                scope.launch {
                    libraryRepository.saveMeasuredLoudness(track.id, track.album, integratedLufs)
                }
            }

            override fun onPlaybackError(track: Track?, message: String) {
                showToast("Ошибка воспроизведения: $message")
            }
        }
        audioEngine.start()

        // Keep reactive likedTrackIds synced with local DB and loaded Spotify liked tracks
        scope.launch {
            libraryRepository.tracks.collect { local ->
                val localLiked = local.asSequence().filter { it.liked }.map { it.id }.toSet()
                val spLiked = _spotifyLikedTracks.value.asSequence().map { it.id }.toSet()
                _likedTrackIds.value = localLiked + spLiked
            }
        }
        scope.launch {
            _spotifyLikedTracks.collect { sp ->
                val localLiked = libraryRepository.tracks.value.asSequence().filter { it.liked }.map { it.id }.toSet()
                val spLiked = sp.asSequence().map { it.id }.toSet()
                _likedTrackIds.value = localLiked + spLiked
            }
        }

        // Hydrate sidebar & library instantly from last disk snapshot before network responds
        loadSpotifySnapshot()

        // Prune artwork disk cache in background on startup
        scope.launch(Dispatchers.IO) { DesktopArtworkLoader.pruneDiskCache() }

        // Restore previous queue & playback position quietly
        loadPodcastProgress()
        restorePlaybackSession()

        // Load initial local listening stats
        refreshListeningStats(0L)

        // Periodically checkpoint playback position, podcast resume, SponsorSkip & scrobbler
        scope.launch {
            var tick = 0
            while (isActive) {
                delay(1_000L)
                val snap = audioEngine.snapshot.value
                val track = snap.currentTrack
                if (snap.isPlaying && track != null) {
                    val pos = snap.positionMs
                    // Auto-skip SponsorBlock segments in podcast episodes
                    if (track.id.startsWith("episode:") && settingsRepository.settings.value.sponsorSkipEnabled) {
                        val epId = track.id.removePrefix("episode:")
                        if (activeSponsorEpisodeId == epId && activeSponsorSegments.isNotEmpty()) {
                            val seg = activeSponsorSegments.firstOrNull { pos in it.startMs..(it.endMs - 1_000L) }
                            if (seg != null && skippedSponsorKeys.add("$epId:${seg.startMs}")) {
                                seekToMs(seg.endMs)
                                showToast("Пропущена интеграция (${seg.category})")
                            }
                        }
                        if (tick % 4 == 0 && pos > 2_000L) {
                            podcastProgress[epId] = pos
                            savePodcastProgressAsync()
                        }
                    }
                    if (++tick % 2 == 0) {
                        lastScrobblePlaying = true
                        scrobbler.onPlaybackSample(track, snap.positionMs, snap.durationMs)
                        if (tick % 10 == 0) {
                            persistPlaybackSessionSync()
                        }
                    }
                } else if (lastScrobblePlaying) {
                    lastScrobblePlaying = false
                    scrobbler.onPlaybackStopped()
                }
            }
        }

        // Boot Spotify session (anonymous guest catalog + saved sp_dc account if present)
        scope.launch {
            spotifySession.initialize()
            if (spotifySession.isSignedIn) {
                refreshSpotifyLibrary()
            }
        }

        // Keep audio engine & cache synced with Settings changes
        scope.launch {
            settingsRepository.settings.collect { settings ->
                if (settings.audio.masterVolume > 0.01f) {
                    lastNonZeroVolume = settings.audio.masterVolume
                }
                audioEngine.updateConfig(settings.audio)
                smartCache.updateLimitMb(settings.cacheLimitMb)
                platform.setGlobalMediaKeysEnabled(settings.globalMediaKeysEnabled)
                platform.setSmtcEnabled(settings.smtcEnabled)
                if (settings.lanRemoteEnabled) {
                    lanServer.start(settings.lanRemotePort)
                } else {
                    lanServer.stop()
                }
            }
        }

        // Check/bootstrap FFmpeg automatically and check GitHub Releases for updates
        ffmpegBootstrap.ensureAvailableAsync(settingsRepository.settings.value.ffmpegPath, autoDownload = true)
        updateChecker.checkForUpdatesAsync(force = false, initialDelayMs = 4_000L)

        // Sync tray tooltip, SMTC v2 timeline/controls, rich Toast Notification player, and coarse UI flows
        scope.launch {
            var lastTrackId: String? = null
            var lastPlaying = false
            var lastPushedPosMs = -1L
            var lastPushedDurMs = -1L
            var lastPushedWallMs = 0L
            var lastShuffle = queueController.state.value.shuffleEnabled
            var lastRepeat = queueController.state.value.repeatMode
            var currentNotifyCoverFile: File? = null
            var coverPrepJob: Job? = null

            fun pushNowPlayingToPlatform(
                track: Track?,
                playing: Boolean,
                posMs: Long,
                durMs: Long,
                shuffle: Boolean,
                repeat: RepeatMode,
                cover: File?,
            ) {
                platform.updateNowPlaying(
                    track = track,
                    isPlaying = playing,
                    artworkFile = cover,
                    positionMs = posMs,
                    durationMs = durMs,
                    shuffleEnabled = shuffle,
                    repeatMode = repeat,
                )
                lastPushedPosMs = posMs
                lastPushedDurMs = durMs
                lastPushedWallMs = System.currentTimeMillis()
                lastShuffle = shuffle
                lastRepeat = repeat
            }

            launch {
                queueController.state.collect { q ->
                    if (q.shuffleEnabled != lastShuffle || q.repeatMode != lastRepeat) {
                        val snap = audioEngine.snapshot.value
                        pushNowPlayingToPlatform(
                            track = snap.currentTrack,
                            playing = snap.isPlaying,
                            posMs = snap.positionMs,
                            durMs = snap.durationMs,
                            shuffle = q.shuffleEnabled,
                            repeat = q.repeatMode,
                            cover = currentNotifyCoverFile,
                        )
                    }
                }
            }

            audioEngine.snapshot.collect { snap ->
                val track = snap.currentTrack
                val playing = snap.isPlaying
                val posMs = snap.positionMs
                val durMs = snap.durationMs
                val newId = track?.id
                val q = queueController.state.value
                val settings = settingsRepository.settings.value

                if (_currentTrack.value != track) _currentTrack.value = track
                if (_currentTrackId.value != newId) _currentTrackId.value = newId
                if (_isPlaying.value != playing) _isPlaying.value = playing
                if (_activeSourceLabel.value != snap.activeSourceLabel) _activeSourceLabel.value = snap.activeSourceLabel

                val trackChanged = newId != lastTrackId
                val playingChanged = playing != lastPlaying
                val now = System.currentTimeMillis()

                if (trackChanged) {
                    lastTrackId = newId
                    lastPlaying = playing
                    coverPrepJob?.cancel()
                    currentNotifyCoverFile = null
                    pushNowPlayingToPlatform(track, playing, posMs, durMs, q.shuffleEnabled, q.repeatMode, null)

                    if (track == null) {
                        platform.clearNowPlayingToast()
                    } else if (snap.activeSourceLabel != "Restored session") {
                        coverPrepJob = scope.launch(Dispatchers.IO) {
                            val cover = DesktopArtworkLoader.resolveNotificationCoverFile(track.artworkPath, track.artworkUrl)
                            if (audioEngine.snapshot.value.currentTrack?.id == track.id) {
                                currentNotifyCoverFile = cover
                                val latest = audioEngine.snapshot.value
                                val latestQ = queueController.state.value
                                pushNowPlayingToPlatform(
                                    track = track,
                                    playing = latest.isPlaying,
                                    posMs = latest.positionMs,
                                    durMs = latest.durationMs,
                                    shuffle = latestQ.shuffleEnabled,
                                    repeat = latestQ.repeatMode,
                                    cover = cover,
                                )
                                if (settings.showTrackNotifications || settings.smtcEnabled) {
                                    platform.showNowPlayingToast(
                                        track = track,
                                        isPlaying = latest.isPlaying,
                                        artworkFile = cover,
                                        suppressPopup = !settings.showTrackNotifications,
                                    )
                                }
                            }
                        }
                    }
                } else if (playingChanged) {
                    lastPlaying = playing
                    pushNowPlayingToPlatform(track, playing, posMs, durMs, q.shuffleEnabled, q.repeatMode, currentNotifyCoverFile)
                    if (track != null && snap.activeSourceLabel != "Restored session" && (settings.showTrackNotifications || settings.smtcEnabled)) {
                        platform.showNowPlayingToast(
                            track = track,
                            isPlaying = playing,
                            artworkFile = currentNotifyCoverFile,
                            suppressPopup = true,
                        )
                    }
                } else if (track != null) {
                    val expectedPos = if (playing && lastPushedPosMs >= 0L) {
                        lastPushedPosMs + (now - lastPushedWallMs)
                    } else {
                        lastPushedPosMs
                    }
                    val needsTimelineSync = durMs != lastPushedDurMs ||
                        kotlin.math.abs(posMs - expectedPos) > 1_500L ||
                        (playing && now - lastPushedWallMs >= 5_000L)
                    if (needsTimelineSync) {
                        pushNowPlayingToPlatform(track, playing, posMs, durMs, q.shuffleEnabled, q.repeatMode, currentNotifyCoverFile)
                    }
                }
            }
        }
    }

    fun bindPlatform(
        onShowWindow: () -> Unit,
        onExit: () -> Unit,
        onTrayMenuRequested: (Int, Int) -> Unit = { _, _ -> },
    ) {
        platform.initialize(object : DesktopPlatformCallbacks {
            override fun onMediaKey(action: MediaKeyAction) {
                when (action) {
                    MediaKeyAction.PLAY_PAUSE -> togglePlayPause()
                    MediaKeyAction.PLAY -> if (!audioEngine.snapshot.value.isPlaying) togglePlayPause()
                    MediaKeyAction.PAUSE -> if (audioEngine.snapshot.value.isPlaying) togglePlayPause()
                    MediaKeyAction.NEXT -> skipNext()
                    MediaKeyAction.PREVIOUS -> skipPrevious()
                    MediaKeyAction.STOP -> audioEngine.stop()
                }
            }

            override fun onShowMainWindow() = onShowWindow()
            override fun onRequestExit() = onExit()
            override fun onTrayMenuRequested(screenX: Int, screenY: Int) = onTrayMenuRequested(screenX, screenY)
            override fun onSeekToMs(positionMs: Long) = seekToMs(positionMs)
            override fun onSetShuffle(enabled: Boolean) {
                queueController.setShuffle(enabled)
                persistPlaybackSessionAsync()
            }
            override fun onSetRepeatMode(mode: RepeatMode) {
                queueController.setRepeatMode(mode)
                persistPlaybackSessionAsync()
            }
        })
        platform.setGlobalMediaKeysEnabled(settingsRepository.settings.value.globalMediaKeysEnabled)
        platform.setSmtcEnabled(settingsRepository.settings.value.smtcEnabled)
    }

    fun openExternalAudioFiles(files: List<File>) {
        val supported = files.filter { it.isFile && it.extension.lowercase() in LocalMusicScanner.SUPPORTED_EXTENSIONS }
        if (supported.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val tracks = supported.mapNotNull { localScanner.readTrackMetadata(it) }
            if (tracks.isEmpty()) return@launch
            libraryRepository.upsertTracks(tracks)
            playFromList(tracks, 0, contextTitle = "Локальные файлы")
            showToast(if (tracks.size == 1) "Воспроизведение: ${tracks.first().title}" else "Открыто файлов: ${tracks.size}")
        }
    }

    suspend fun signInSpotify(rawCookie: String): Result<SpotifyUser> {
        val res = spotifySession.signInWithCookie(rawCookie)
        res.onSuccess { user ->
            showToast("Подключён Spotify: ${user.displayName?.ifBlank { user.id } ?: user.id}")
            refreshSpotifyLibrary()
        }
        return res
    }

    suspend fun signOutSpotify() {
        spotifySession.signOut()
        _spotifyHomeFeed.value = null
        _spotifyPlaylists.value = emptyList()
        _spotifyLikedTracks.value = emptyList()
        _spotifyLikedTotal.value = 0
        _spotifyLikedHasMore.value = false
        likedNextOffset = 0
        _spotifyAlbums.value = emptyList()
        _spotifyArtists.value = emptyList()
        _spotifyNewReleases.value = emptyList()
        spotifyCatalog.clearCaches()
        runCatching { spotifySnapshotFile.delete() }
        showToast("Вы вышли из Spotify")
    }

    suspend fun switchSpotifyAccount(accountId: String): Result<SpotifyUser> {
        val res = spotifySession.switchAccount(accountId)
        res.onSuccess { user ->
            spotifyCatalog.clearCaches()
            _spotifyHomeFeed.value = null
            _spotifyNewReleases.value = emptyList()
            showToast("Переключён аккаунт Spotify: ${user.displayName?.ifBlank { user.id } ?: user.id}")
            refreshSpotifyLibrary()
        }.onFailure { err ->
            showToast("Не удалось переключить аккаунт: ${err.message}")
        }
        return res
    }

    suspend fun removeSpotifyAccount(accountId: String) {
        spotifySession.removeAccount(accountId)
        spotifyCatalog.clearCaches()
        if (spotifySession.isSignedIn) {
            refreshSpotifyLibrary()
        } else {
            _spotifyHomeFeed.value = null
            _spotifyPlaylists.value = emptyList()
            _spotifyLikedTracks.value = emptyList()
            _spotifyAlbums.value = emptyList()
            _spotifyArtists.value = emptyList()
            _spotifyNewReleases.value = emptyList()
        }
        showToast("Аккаунт удалён из списка")
    }

    fun refreshNewReleases(force: Boolean = false) {
        if (!spotifySession.isSignedIn) return
        scope.launch {
            _newReleasesLoading.value = true
            try {
                spotifyCatalog.getNewReleases(limit = 50, forceRefresh = force)
                    .onSuccess { _spotifyNewReleases.value = it }
                    .onFailure { showToast("Новые релизы: ${it.message}") }
            } finally {
                _newReleasesLoading.value = false
            }
        }
    }

    fun jumpToBestPart() {
        val heat = _currentTrackHeatmap.value ?: return
        seekToMs(heat.peakStartMs)
        showToast("Переход к лучшему моменту трека")
    }

    fun getSavedEpisodeProgressMs(episodeId: String): Long = podcastProgress[episodeId] ?: 0L

    fun playPodcastEpisode(episode: SpotifyEpisodeDetails) {
        scope.launch {
            showToast("Загрузка эпизода «${episode.name}»…")
            val audioUrl = spotifyCatalog.getEpisodeAudioUrl(episode.id).getOrNull()
            if (audioUrl.isNullOrBlank()) {
                showToast("Не найден прямой аудиопоток для этого эпизода")
                return@launch
            }
            val cover = episode.images.bestUrl() ?: episode.showImages.bestUrl()
            val track = Track(
                id = "episode:${episode.id}",
                title = episode.name.ifBlank { "Эпизод" },
                artist = episode.showName.ifBlank { "Подкаст" },
                album = episode.showName,
                durationMs = episode.durationMs.coerceAtLeast(0L),
                sourceUri = audioUrl,
                sourceType = TrackSourceType.STREAM,
                artworkUrl = cover,
                releaseDate = episode.releaseDate.takeIf { it.isNotBlank() },
                providerId = "podcast",
                providerLabel = "Подкаст",
            )
            val resumeMs = maxOf(getSavedEpisodeProgressMs(episode.id), episode.playedPositionMs)
                .takeIf { it > 3_000L && (episode.durationMs <= 0L || it < episode.durationMs - 10_000L) } ?: 0L
            queueController.setQueue(listOf(track), 0)
            _currentContextTitle.value = episode.showName.ifBlank { "Подкаст" }
            activeSponsorEpisodeId = episode.id
            activeSponsorSegments = emptyList()
            skippedSponsorKeys.clear()
            launchStartTrack(track, seekOnStartMs = resumeMs)
            if (settingsRepository.settings.value.sponsorSkipEnabled) {
                scope.launch(Dispatchers.IO) {
                    val segs = sponsorSkip.getSegments(episode.id)
                    if (activeSponsorEpisodeId == episode.id) activeSponsorSegments = segs
                }
            }
        }
    }

    fun playLibriVoxBook(book: LibriVoxBook, startChapterIndex: Int = 0) {
        if (book.chapters.isEmpty()) {
            showToast("У книги «${book.title}» нет доступных глав")
            return
        }
        val tracks = book.chapters.map { ch ->
            Track(
                id = "librivox:${book.id}:${ch.number}",
                title = ch.title.ifBlank { "Глава ${ch.number}" },
                artist = book.authorLine,
                album = book.title,
                durationMs = ch.durationMs.coerceAtLeast(0L),
                sourceUri = ch.url,
                sourceType = TrackSourceType.STREAM,
                artworkUrl = book.coverUrl.takeIf { it.isNotBlank() },
                trackNumber = ch.number,
                providerId = "librivox",
                providerLabel = "LibriVox",
            )
        }
        playFromList(tracks, startChapterIndex.coerceIn(0, tracks.lastIndex), contextTitle = book.title)
    }

    fun openMusicVideoForTrack(track: Track) {
        scope.launch {
            showToast("Поиск клипа для «${track.title}»…")
            val videoId = youtubeResolver.resolveMusicVideoId(track)
            if (videoId.isNullOrBlank()) {
                showToast("Не удалось найти клип на YouTube")
                return@launch
            }
            val sec = (audioEngine.snapshot.value.positionMs / 1000L).coerceAtLeast(0L)
            val url = "https://www.youtube.com/watch?v=$videoId&t=${sec}s"
            audioEngine.setPlaying(false)
            val browser = SpotifyBrowserLoginHelper.findSupportedBrowser()
            val opened = if (browser != null) {
                runCatching {
                    ProcessBuilder(browser.absolutePath, "--app=$url", "--window-size=1024,620").start()
                }.isSuccess
            } else false
            if (!opened) {
                runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
            }
        }
    }

    suspend fun generateVibePlaylist(
        seedQuery: String,
        targetCount: Int = 20,
    ): Result<List<Track>> = runCatching {
        val searchRes = spotifyCatalog.search(seedQuery, limit = 15).getOrThrow()
        val baseTracks = searchRes.tracks?.items.orEmpty()
            .filter { it.id.isNotBlank() }
            .map { it.toDesktopTrack() }
        val pool = LinkedHashMap<String, Track>()
        baseTracks.forEach { pool[it.id] = it }
        val seeds = baseTracks.mapNotNull { it.spotifyTrackId }.take(2)
        for (sid in seeds) {
            spotifyCatalog.getRecommendedTracks(sid).getOrNull()?.forEach { pool.putIfAbsent(it.id, it) }
            if (pool.size < targetCount) {
                spotifyCatalog.getTrackRadio(sid, limit = 25).getOrNull()?.forEach { pool.putIfAbsent(it.id, it) }
            }
        }
        pool.values.toList().shuffled().take(targetCount.coerceIn(5, 40))
    }

    private fun loadPodcastProgress() {
        if (!podcastProgressFile.isFile) return
        runCatching {
            val loaded = sessionJson.decodeFromString<Map<String, Long>>(podcastProgressFile.readText(Charsets.UTF_8))
            podcastProgress.putAll(loaded)
        }
    }

    private fun savePodcastProgressAsync() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                podcastProgressFile.parentFile?.mkdirs()
                podcastProgressFile.writeText(sessionJson.encodeToString(podcastProgress.toMap()), Charsets.UTF_8)
            }
        }
    }

    fun selectHomeFacet(facet: String) {
        if (_selectedHomeFacet.value == facet && _spotifyHomeFeed.value != null) return
        _selectedHomeFacet.value = facet
        if (!spotifySession.isSignedIn) return
        scope.launch {
            _homeLoading.value = true
            try {
                spotifyCatalog.getHomeFeed(facet).onSuccess { _spotifyHomeFeed.value = it }
            } finally {
                _homeLoading.value = false
            }
        }
    }

    fun refreshSpotifyLibrary() {
        if (!spotifySession.isSignedIn) return
        scope.launch {
            _homeLoading.value = true
            try {
                coroutineScope {
                    launch { spotifyCatalog.getHomeFeed(_selectedHomeFacet.value, forceRefresh = true).onSuccess { _spotifyHomeFeed.value = it } }
                    launch { spotifyCatalog.getMyPlaylists().onSuccess { _spotifyPlaylists.value = it } }
                    launch { refreshLikedSongsFirstPage() }
                    launch { spotifyCatalog.getMyAlbums().onSuccess { _spotifyAlbums.value = it } }
                    launch { spotifyCatalog.getMyArtists().onSuccess { _spotifyArtists.value = it } }
                }
                saveSpotifySnapshotAsync()
            } finally {
                _homeLoading.value = false
            }
        }
    }

    fun clearArtworkAndCatalogCaches() {
        scope.launch(Dispatchers.IO) {
            DesktopArtworkLoader.clearCache()
            spotifyCatalog.clearCaches()
            runCatching { spotifySnapshotFile.delete() }
            showToast("Кэш обложек и каталога очищен")
        }
    }

    private fun loadSpotifySnapshot() {
        if (!spotifySnapshotFile.isFile) return
        runCatching {
            val snap = sessionJson.decodeFromString<SpotifyLibrarySnapshot>(spotifySnapshotFile.readText(Charsets.UTF_8))
            if (snap.playlists.isNotEmpty()) _spotifyPlaylists.value = snap.playlists
            if (snap.likedTracks.isNotEmpty()) {
                _spotifyLikedTracks.value = snap.likedTracks
                _spotifyLikedTotal.value = maxOf(snap.likedTotal, snap.likedTracks.size)
                likedNextOffset = snap.likedTracks.size
                _spotifyLikedHasMore.value = snap.likedTracks.size < snap.likedTotal
            }
            if (snap.albums.isNotEmpty()) _spotifyAlbums.value = snap.albums
            if (snap.artists.isNotEmpty()) _spotifyArtists.value = snap.artists
        }
    }

    private fun saveSpotifySnapshotAsync() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val snap = SpotifyLibrarySnapshot(
                    playlists = _spotifyPlaylists.value,
                    likedTracks = _spotifyLikedTracks.value.take(100),
                    likedTotal = _spotifyLikedTotal.value,
                    albums = _spotifyAlbums.value,
                    artists = _spotifyArtists.value,
                )
                spotifySnapshotFile.parentFile?.mkdirs()
                val tmp = File(spotifySnapshotFile.parentFile, "${spotifySnapshotFile.name}.tmp")
                tmp.writeText(sessionJson.encodeToString(snap), Charsets.UTF_8)
                if (spotifySnapshotFile.exists()) spotifySnapshotFile.delete()
                tmp.renameTo(spotifySnapshotFile)
            }
        }
    }

    private suspend fun refreshLikedSongsFirstPage() {
        spotifyCatalog.getLikedSongsPage(limit = 50, offset = 0).onSuccess { page ->
            _spotifyLikedTracks.value = page.tracks
            _spotifyLikedTotal.value = page.total
            likedNextOffset = page.nextOffset
            _spotifyLikedHasMore.value = page.hasMore
        }
    }

    fun loadMoreSpotifyLikedSongs() {
        if (_loadingMoreLiked.value || !_spotifyLikedHasMore.value || !spotifySession.isSignedIn) return
        scope.launch {
            _loadingMoreLiked.value = true
            try {
                spotifyCatalog.getLikedSongsPage(limit = 50, offset = likedNextOffset).onSuccess { page ->
                    val merged = (_spotifyLikedTracks.value + page.tracks).distinctBy { it.id }
                    _spotifyLikedTracks.value = merged
                    _spotifyLikedTotal.value = page.total
                    likedNextOffset = page.nextOffset
                    _spotifyLikedHasMore.value = page.hasMore
                }
            } finally {
                _loadingMoreLiked.value = false
            }
        }
    }

    suspend fun createSpotifyPlaylist(name: String): Result<SpotifyPlaylist> {
        val res = spotifyCatalog.createSpotifyPlaylist(name)
        res.onSuccess { created ->
            showToast("Создан плейлист Spotify «${created.name}»")
            spotifyCatalog.getMyPlaylists().onSuccess { _spotifyPlaylists.value = it }
        }.onFailure { err ->
            showToast("Не удалось создать плейлист: ${err.message}")
        }
        return res
    }

    fun addTrackToSpotifyPlaylist(playlist: SpotifyPlaylist, track: Track) {
        val sid = track.spotifyTrackId ?: return
        scope.launch {
            spotifyCatalog.addTrackToSpotifyPlaylist(playlist.id, sid)
                .onSuccess { showToast("Добавлено «${track.title}» в «${playlist.name}»") }
                .onFailure { showToast("Не удалось добавить трек: ${it.message}") }
        }
    }

    suspend fun removeTrackFromSpotifyPlaylist(playlistId: String, spotifyTrackId: String, itemUid: String): Result<Unit> {
        val res = spotifyCatalog.removeTrackFromSpotifyPlaylist(playlistId, spotifyTrackId, itemUid)
        res.onSuccess { showToast("Трек удалён из плейлиста") }
            .onFailure { showToast("Не удалось удалить трек: ${it.message}") }
        return res
    }

    suspend fun renameSpotifyPlaylist(playlistId: String, newName: String): Result<Unit> {
        val res = spotifyCatalog.renameSpotifyPlaylist(playlistId, newName)
        res.onSuccess {
            showToast("Плейлист переименован в «$newName»")
            spotifyCatalog.getMyPlaylists().onSuccess { _spotifyPlaylists.value = it }
        }.onFailure { showToast("Ошибка переименования: ${it.message}") }
        return res
    }

    suspend fun editSpotifyPlaylist(playlistId: String, name: String, description: String): Result<Unit> {
        val res = spotifyCatalog.editPlaylistDetails(playlistId, name, description)
        res.onSuccess {
            showToast("Плейлист «$name» обновлён")
            spotifyCatalog.getMyPlaylists().onSuccess { _spotifyPlaylists.value = it }
        }.onFailure { showToast("Ошибка сохранения плейлиста: ${it.message}") }
        return res
    }

    suspend fun updateSpotifyPlaylistCover(playlistId: String, imageFile: File): Result<Unit> {
        val jpegBytes = runCatching { encodePlaylistCoverJpeg(imageFile) }
            .getOrElse { return Result.failure(it) }
        val res = spotifyCatalog.setPlaylistCover(playlistId, jpegBytes)
        res.onSuccess {
            showToast("Обложка плейлиста обновлена")
            spotifyCatalog.getMyPlaylists().onSuccess { _spotifyPlaylists.value = it }
        }.onFailure { showToast("Ошибка загрузки обложки: ${it.message}") }
        return res
    }

    suspend fun reorderSpotifyPlaylistTrack(playlistId: String, itemUid: String, beforeUid: String?): Result<Unit> {
        val res = spotifyCatalog.movePlaylistItem(playlistId, itemUid, beforeUid)
        res.onFailure { showToast("Не удалось переместить трек: ${it.message}") }
        return res
    }

    suspend fun addTracksToSpotifyPlaylist(playlistId: String, spotifyTrackIds: List<String>): Result<Unit> {
        val res = spotifyCatalog.addTracksToSpotifyPlaylist(playlistId, spotifyTrackIds)
        res.onSuccess { showToast("Добавлено треков: ${spotifyTrackIds.size}") }
            .onFailure { showToast("Ошибка добавления треков: ${it.message}") }
        return res
    }

    private fun encodePlaylistCoverJpeg(source: File): ByteArray {
        val img = javax.imageio.ImageIO.read(source) ?: error("Не удалось прочитать изображение")
        val side = minOf(img.width, img.height)
        val sx = (img.width - side) / 2
        val sy = (img.height - side) / 2
        val targetSize = minOf(side, 640)
        val out = java.awt.image.BufferedImage(targetSize, targetSize, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.drawImage(img, 0, 0, targetSize, targetSize, sx, sy, sx + side, sy + side, null)
        g.dispose()
        val baos = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(out, "jpg", baos)
        return baos.toByteArray()
    }

    suspend fun deleteSpotifyPlaylist(playlistId: String): Result<Unit> {
        val res = spotifyCatalog.deleteOrUnfollowSpotifyPlaylist(playlistId)
        res.onSuccess {
            showToast("Плейлист удалён из медиатеки")
            spotifyCatalog.getMyPlaylists().onSuccess { _spotifyPlaylists.value = it }
        }.onFailure { showToast("Ошибка удаления: ${it.message}") }
        return res
    }

    fun playSpotifyPlaylist(playlistId: String, title: String) {
        scope.launch {
            spotifyCatalog.getPlaylistDetails(playlistId)
                .onSuccess { details ->
                    if (details.tracks.isNotEmpty()) {
                        playFromList(details.tracks, 0, contextTitle = title)
                    } else {
                        showToast("Плейлист «$title» пуст")
                    }
                }
                .onFailure { err ->
                    showToast("Не удалось загрузить «$title»: ${err.message}")
                }
        }
    }

    fun playSpotifyAlbum(albumId: String, title: String) {
        scope.launch {
            spotifyCatalog.getAlbumDetails(albumId)
                .onSuccess { (_, albumTracks) ->
                    if (albumTracks.isNotEmpty()) {
                        playFromList(albumTracks, 0, contextTitle = title)
                    } else {
                        showToast("Альбом «$title» пуст")
                    }
                }
                .onFailure { err ->
                    showToast("Не удалось загрузить «$title»: ${err.message}")
                }
        }
    }

    fun playFromList(tracks: List<Track>, startIndex: Int, contextTitle: String? = null) {
        pendingResumePositionMs = 0L
        if (contextTitle != null) {
            _currentContextTitle.value = contextTitle
        }
        val first = queueController.setQueue(tracks, startIndex) ?: return
        persistPlaybackSessionAsync()
        launchStartTrack(first)
    }

    fun playTrack(track: Track) {
        val all = libraryRepository.tracks.value
        val idx = all.indexOfFirst { it.id == track.id }
        if (idx >= 0) playFromList(all, idx) else playFromList(listOf(track), 0)
    }

    fun startSongRadio(track: Track) {
        val sid = track.spotifyTrackId ?: return
        showToast("Загрузка радио для '${track.title}'…")
        scope.launch {
            spotifyCatalog.getTrackRadio(sid)
                .onSuccess { tracks ->
                    if (tracks.isNotEmpty()) playFromList(tracks, 0, contextTitle = "${track.displayArtist}: радио")
                    else showToast("Радио не найдено для '${track.title}'")
                }
                .onFailure { showToast("Ошибка радио: ${it.message}") }
        }
    }

    fun shareTrack(track: Track) {
        val link = ShareLinkBuilder.forTrack(track)
        if (ShareLinkBuilder.copyToClipboard(link.url)) {
            val msg = if (link.isDirect) {
                "Ссылка на трек скопирована: «${track.title}»"
            } else {
                "Ссылка для поиска трека скопирована: «${track.title}»"
            }
            showToast(msg)
        } else {
            showToast("Не удалось скопировать ссылку")
        }
    }

    fun shareAlbum(albumId: String, title: String) {
        if (albumId.isBlank()) return
        if (ShareLinkBuilder.copyToClipboard(ShareLinkBuilder.forAlbum(albumId))) {
            showToast("Ссылка на альбом скопирована: «$title»")
        } else {
            showToast("Не удалось скопировать ссылку")
        }
    }

    fun shareArtist(artistId: String, name: String) {
        if (artistId.isBlank()) return
        if (ShareLinkBuilder.copyToClipboard(ShareLinkBuilder.forArtist(artistId))) {
            showToast("Ссылка на исполнителя скопирована: $name")
        } else {
            showToast("Не удалось скопировать ссылку")
        }
    }

    fun sharePlaylist(playlistId: String, name: String) {
        if (playlistId.isBlank()) return
        if (ShareLinkBuilder.copyToClipboard(ShareLinkBuilder.forPlaylist(playlistId))) {
            showToast("Ссылка на плейлист скопирована: «$name»")
        } else {
            showToast("Не удалось скопировать ссылку")
        }
    }

    fun jumpToQueueIndex(index: Int) {
        pendingResumePositionMs = 0L
        val target = queueController.jumpTo(index) ?: return
        persistPlaybackSessionAsync()
        launchStartTrack(target)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        queueController.moveItem(fromIndex, toIndex)
        persistPlaybackSessionAsync()
    }

    fun removeQueueItem(index: Int) {
        queueController.removeItemAt(index)
        persistPlaybackSessionAsync()
    }

    fun removeManualQueueItem(index: Int) {
        queueController.removeManualAt(index)
        persistPlaybackSessionAsync()
    }

    fun togglePlayPause() {
        val snap = audioEngine.snapshot.value
        val restored = queueState.value.currentTrack
        when {
            snap.currentTrack == null || snap.activeSourceLabel == "Restored session" -> {
                val target = restored ?: libraryRepository.tracks.value.firstOrNull() ?: return
                val resumeAt = pendingResumePositionMs
                pendingResumePositionMs = 0L
                launchStartTrack(target, seekOnStartMs = resumeAt)
            }
            else -> {
                audioEngine.setPlaying(!snap.isPlaying)
                persistPlaybackSessionAsync()
            }
        }
    }

    fun adjustVolumeBy(delta: Float) {
        val cur = settingsRepository.settings.value.audio.masterVolume
        val next = (cur + delta).coerceIn(0f, 1f)
        updateAudioConfig { it.copy(masterVolume = next) }
    }

    fun toggleMute() {
        val cur = settingsRepository.settings.value.audio.masterVolume
        val next = if (cur > 0.01f) 0f else lastNonZeroVolume.coerceIn(0.15f, 1f)
        updateAudioConfig { it.copy(masterVolume = next) }
    }

    fun skipNext() {
        pendingResumePositionMs = 0L
        scope.launch {
            val next = queueController.advanceNext(manualSkip = true) ?: return@launch
            persistPlaybackSessionAsync()
            startTrack(next)
        }
    }

    fun skipPrevious() {
        pendingResumePositionMs = 0L
        val pos = audioEngine.snapshot.value.positionMs
        if (pos > 3_500L) {
            audioEngine.seekToMs(0L)
            return
        }
        scope.launch {
            val prev = queueController.stepPrevious() ?: return@launch
            persistPlaybackSessionAsync()
            startTrack(prev)
        }
    }

    fun seekToMs(ms: Long) = audioEngine.seekToMs(ms)

    fun seekRelativeMs(deltaMs: Long) {
        val snap = audioEngine.snapshot.value
        if (snap.currentTrack == null) return
        val maxDur = snap.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        audioEngine.seekToMs((snap.positionMs + deltaMs).coerceIn(0L, maxDur))
    }

    fun updateAudioConfig(transform: (AudioPipelineConfig) -> AudioPipelineConfig) {
        scope.launch {
            settingsRepository.update { it.copy(audio = transform(it.audio)) }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        scope.launch { settingsRepository.update(transform) }
    }

    fun toggleLike(track: Track) {
        val isCurrentlyLiked = track.id in _likedTrackIds.value || track.liked
        val nextLiked = !isCurrentlyLiked
        val prevIds = _likedTrackIds.value
        _likedTrackIds.value = if (nextLiked) prevIds + track.id else prevIds - track.id

        scope.launch {
            if (track.sourceType == TrackSourceType.LOCAL) {
                libraryRepository.setLiked(track.id, nextLiked)
                showToast(if (nextLiked) "Добавлено в любимые треки" else "Удалено из любимых треков")
            } else if (!track.spotifyTrackId.isNullOrBlank() && spotifySession.isSignedIn) {
                spotifyCatalog.setTrackLiked(track.spotifyTrackId!!, nextLiked)
                    .onSuccess {
                        showToast(if (nextLiked) "Добавлено в любимые треки" else "Удалено из любимых треков")
                        refreshLikedSongsFirstPage()
                    }
                    .onFailure {
                        _likedTrackIds.value = prevIds
                        showToast("Не удалось обновить лайк в Spotify: ${it.message}")
                    }
            } else {
                _likedTrackIds.value = prevIds
                showToast("Войдите в Spotify, чтобы сохранять треки")
            }
        }
    }

    fun addMusicFolderAndScan(folder: File) {
        if (!folder.isDirectory) return
        val path = folder.canonicalPath
        scope.launch {
            settingsRepository.update { s ->
                if (path in s.musicFolders) s else s.copy(musicFolders = s.musicFolders + path)
            }
            rescanLibrary()
        }
    }

    fun removeMusicFolder(path: String) {
        scope.launch {
            settingsRepository.update { s -> s.copy(musicFolders = s.musicFolders.filterNot { it == path }) }
        }
    }

    fun rescanLibrary() {
        if (_scanning.value) return
        scope.launch {
            _scanning.value = true
            try {
                val folders = settingsRepository.settings.value.musicFolders.map(::File)
                val tracks = localScanner.scanFolders(folders)
                libraryRepository.upsertTracks(tracks)
                showToast("Библиотека обновлена: ${tracks.size} трек.")
            } catch (t: Throwable) {
                showToast("Ошибка сканирования: ${t.message}")
            } finally {
                _scanning.value = false
            }
        }
    }

    fun refreshListeningStats(sinceMs: Long = activeStatsSinceMs) {
        activeStatsSinceMs = sinceMs
        scope.launch {
            runCatching { libraryRepository.getListeningStats(sinceMs = sinceMs, limit = 25) }
                .onSuccess { _listeningStats.value = it }
        }
    }

    fun nudgeLyricsOffsetMs(deltaMs: Long) {
        _lyricsOffsetNudgeMs.value = (_lyricsOffsetNudgeMs.value + deltaMs).coerceIn(-5_000L, 5_000L)
    }

    fun reloadCurrentLyrics() {
        val track = audioEngine.snapshot.value.currentTrack ?: return
        loadLyricsFor(track, forceRefresh = true)
    }

    fun showToast(message: String) {
        _toastMessage.value = message
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    private fun launchStartTrack(track: Track, seekOnStartMs: Long = 0L) {
        playJob?.cancel()
        playJob = scope.launch { startTrack(track, seekOnStartMs) }
    }

    private suspend fun startTrack(track: Track, seekOnStartMs: Long = 0L) {
        standbyJob?.cancel()
        audioEngine.clearStandby()
        audioEngine.setBuffering(
            track = track,
            sourceLabel = if (track.sourceType == TrackSourceType.LOCAL) "Загрузка файла…" else "Поиск потока…",
        )
        loadLyricsFor(track)

        val (deck, errMsg) = buildDeck(track)
        if (deck == null) {
            val reason = errMsg ?: "Не удалось найти аудиопоток для «${track.title}»"
            audioEngine.setError(track, reason)
            showToast(reason)
            return
        }
        if (seekOnStartMs > 1_000L) {
            deck.source.seekToMs(seekOnStartMs)
        }
        audioEngine.playDeck(deck, autoPlay = true)
        onActiveTrackChanged(track, reloadLyrics = false)
        persistPlaybackSessionAsync()
    }

    private fun prepareNextTrackStandby() {
        val outgoing = audioEngine.snapshot.value.currentTrack
        val next = queueController.peekNext(manualSkip = false) ?: return
        standbyJob?.cancel()
        standbyJob = scope.launch {
            val plan = if (settingsRepository.settings.value.audio.automixEnabled && outgoing != null) {
                computeAutomixPlan(outgoing, next)
            } else null
            val (deck, _) = buildDeck(next)
            if (deck != null) {
                audioEngine.loadStandby(if (plan != null) deck.copy(automixPlan = plan) else deck)
            }
        }
    }

    private suspend fun computeAutomixPlan(outgoing: Track, incoming: Track): AutomixTransitionPlan {
        val outAnalysis = outgoing.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { sid ->
            kotlinx.coroutines.withTimeoutOrNull(2_500L) { spotifyCatalog.getAudioAnalysis(sid).getOrNull() }
        }
        val inAnalysis = incoming.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { sid ->
            kotlinx.coroutines.withTimeoutOrNull(2_500L) { spotifyCatalog.getAudioAnalysis(sid).getOrNull() }
        }
        return AutomixPlanner.planTransition(
            outgoingDurationMs = outgoing.durationMs,
            outgoingBpm = outAnalysis?.track?.tempo,
            incomingBpm = inAnalysis?.track?.tempo,
            outgoingFadeOutSec = outAnalysis?.track?.startOfFadeOut,
            incomingFadeInSec = inAnalysis?.track?.endOfFadeIn,
        )
    }

    private suspend fun resolveStreamChain(track: Track, quality: AudioQualityTier): ResolvedStream? {
        runCatching { extensionHost.resolveStream(track, quality) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()?.let { return it }
        return try {
            youtubeResolver.resolveStream(track, quality)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            System.err.println("[YouTubeResolver] ${t.message}")
            null
        }
    }

    val karaokeState: StateFlow<KaraokeState>
        get() = audioEngine.karaoke.state

    fun toggleKaraoke() {
        if (audioEngine.snapshot.value.currentTrack == null) {
            showToast("Сначала включите трек")
            return
        }
        audioEngine.karaoke.toggle()
    }

    fun setKaraokeVocalLevel(level: Float) {
        audioEngine.karaoke.setVocalLevel(level)
    }

    fun prefetchKaraokeModel() {
        audioEngine.karaoke.prefetchModel { result ->
            result.onSuccess {
                showToast("Модель AI-караоке (UVR-MDX-NET) загружена")
            }.onFailure { err ->
                showToast("Не удалось загрузить модель: ${err.message}")
            }
        }
    }

    fun deleteKaraokeModel() {
        audioEngine.karaoke.deleteModel()
        showToast("Модель AI-караоке удалена")
    }

    fun listAudioOutputDevices(): List<String> =
        JavaSoundAudioSink.listOutputDevices(settingsRepository.settings.value.audio.outputSampleRateHz)

    private suspend fun buildDeck(track: Track): Pair<DualDeckAudioEngine.Deck?, String?> {
        val trackLufs = libraryRepository.getMeasuredLoudness(track.id)
        val albumLufs = libraryRepository.getAlbumLoudness(track.album)
        val quality = settingsRepository.settings.value.preferredQuality

        // 0. Offline Downloads hit (works 100% offline!)
        downloadManager.getOfflineFile(track.id)?.let { offlineFile ->
            val src = runCatching {
                decoderFactory.open(offlineFile.toURI().toString(), fallbackDurationMs = track.durationMs)
            }.getOrNull()
            if (src != null) {
                val opener = { decoderFactory.open(offlineFile.toURI().toString(), fallbackDurationMs = track.durationMs) }
                return DualDeckAudioEngine.Deck(track, src, "Офлайн · Загружено", trackLufs, albumLufs, openKaraokeSource = opener) to null
            }
        }

        // 1. Smart Cache hit
        smartCache.getCachedFile(track.id)?.let { cachedFile ->
            val src = runCatching {
                decoderFactory.open(cachedFile.toURI().toString(), fallbackDurationMs = track.durationMs)
            }.getOrNull()
            if (src != null) {
                val opener = { decoderFactory.open(cachedFile.toURI().toString(), fallbackDurationMs = track.durationMs) }
                return DualDeckAudioEngine.Deck(track, src, "Умный кэш", trackLufs, albumLufs, openKaraokeSource = opener) to null
            }
        }

        // 2. Local file direct decode
        if (track.sourceType == TrackSourceType.LOCAL && track.sourceUri.isNotBlank()) {
            val result = runCatching {
                decoderFactory.open(track.sourceUri, fallbackDurationMs = track.durationMs)
            }
            result.getOrNull()?.let { src ->
                val opener = { decoderFactory.open(track.sourceUri, fallbackDurationMs = track.durationMs) }
                return DualDeckAudioEngine.Deck(track, src, "Локальный · ${track.codec.ifBlank { "Аудио" }}", trackLufs, albumLufs, openKaraokeSource = opener) to null
            }
            return null to "Ошибка декодирования файла: ${result.exceptionOrNull()?.message}"
        }

        // Offline mode guard: never initiate network calls for uncached streaming tracks
        if (settingsRepository.settings.value.offlineMode) {
            return null to "Офлайн-режим: трек «${track.title}» не сохранён в кэше или загрузках"
        }

        // 2.5 Direct HTTP/HTTPS media URLs (Podcasts, LibriVox audiobooks)
        if (track.sourceType == TrackSourceType.STREAM &&
            (track.sourceUri.startsWith("https://", true) || track.sourceUri.startsWith("http://", true))
        ) {
            val result = runCatching {
                decoderFactory.open(track.sourceUri, fallbackDurationMs = track.durationMs)
            }
            result.getOrNull()?.let { src ->
                val opener = {
                    smartCache.getCachedFile(track.id)?.let {
                        decoderFactory.open(it.toURI().toString(), fallbackDurationMs = track.durationMs)
                    } ?: decoderFactory.open(track.sourceUri, fallbackDurationMs = track.durationMs)
                }
                return DualDeckAudioEngine.Deck(track, src, track.providerLabel ?: "Аудиопоток", trackLufs, albumLufs, openKaraokeSource = opener) to null
            }
            return null to "Ошибка открытия потока: ${result.exceptionOrNull()?.message}"
        }

        // 3. Orpheon JS extension -> built-in YouTube Music resolver
        val resolved = resolveStreamChain(track, quality)
        if (resolved != null) {
            // Cache ALL stream sources (built-in YouTube AND Orpheon extensions) in the background
            if (settingsRepository.settings.value.prefetchNextTrack) {
                scope.launch(Dispatchers.IO) { smartCache.prefetch(track, resolved.uri, resolved.headers) }
            }
            val src = runCatching {
                decoderFactory.open(resolved.uri, resolved.headers, fallbackDurationMs = track.durationMs)
            }
            src.getOrNull()?.let { opened ->
                val detail = (opened as? FfmpegPcmSource)?.recentStderr
                if (!detail.isNullOrBlank()) System.err.println("[FFmpeg] $detail")
                val opener = {
                    smartCache.getCachedFile(track.id)?.let {
                        decoderFactory.open(it.toURI().toString(), fallbackDurationMs = track.durationMs)
                    } ?: decoderFactory.open(resolved.uri, resolved.headers, fallbackDurationMs = track.durationMs)
                }
                return DualDeckAudioEngine.Deck(track, opened, resolved.providerLabel, trackLufs, albumLufs, openKaraokeSource = opener) to null
            }
            return null to "Ошибка декодера потока (проверьте FFmpeg): ${src.exceptionOrNull()?.message}"
        }

        return null to "Не найден источник звука для «${track.title}» — ${track.displayArtist}"
    }

    private fun onActiveTrackChanged(track: Track, reloadLyrics: Boolean = true) {
        scope.launch {
            if (track.sourceType == TrackSourceType.LOCAL) {
                libraryRepository.incrementPlayCount(track.id, track.durationMs)
            }
        }
        extensionHost.notifyTrackChanged(track)
        if (reloadLyrics) loadLyricsFor(track)
        loadAlbumDetailsFor(track)
        loadArtistOverviewFor(track)
        loadHeatmapFor(track)
        scheduleSpeculativeNextPrefetch()
    }

    private fun loadHeatmapFor(track: Track) {
        heatmapJob?.cancel()
        _currentTrackHeatmap.value = null
        if (track.sourceType == TrackSourceType.LOCAL) return
        heatmapJob = scope.launch(Dispatchers.IO) {
            val videoId = youtubeResolver.peekVideoId(track.id) ?: youtubeResolver.resolveVideoId(track) ?: return@launch
            val heat = bestPartService.getHeatmap(videoId)
            if (audioEngine.snapshot.value.currentTrack?.id == track.id) {
                _currentTrackHeatmap.value = heat
            }
        }
    }

    /**
     * Speculatively warms the next queued track's audio (in Smart Cache), lyrics, and cover art
     * 2 seconds after playback begins so skipping/gapless transitions start instantaneously.
     */
    private fun scheduleSpeculativeNextPrefetch() {
        speculativePrefetchJob?.cancel()
        if (!settingsRepository.settings.value.prefetchNextTrack) return
        speculativePrefetchJob = scope.launch(Dispatchers.IO) {
            delay(2_000L)
            val next = queueController.peekNext(manualSkip = false) ?: return@launch
            val quality = settingsRepository.settings.value.preferredQuality
            coroutineScope {
                launch {
                    if (next.sourceType == TrackSourceType.STREAM &&
                        downloadManager.getOfflineFile(next.id) == null &&
                        smartCache.getCachedFile(next.id) == null
                    ) {
                        val resolved = resolveStreamChain(next, quality)
                        if (resolved != null) {
                            smartCache.prefetch(next, resolved.uri, resolved.headers)
                        }
                    }
                }
                launch { runCatching { lyricsResolver.resolveLyrics(next) } }
                launch { runCatching { DesktopArtworkLoader.load(next.artworkPath, next.artworkUrl) } }
            }
        }
    }

    private fun loadAlbumDetailsFor(track: Track, fallbackAlbumId: String? = null) {
        albumDetailsJob?.cancel()
        val albumId = track.spotifyAlbumId?.takeIf { it.isNotBlank() }
            ?: fallbackAlbumId?.takeIf { it.isNotBlank() }
        if (albumId == null) {
            _currentAlbumDetails.value = null
            return
        }
        val cached = albumDetailsCache[albumId] ?: spotifyCatalog.peekAlbumDetails(albumId)?.first
        if (cached != null) {
            albumDetailsCache[albumId] = cached
            _currentAlbumDetails.value = cached
            return
        }
        _currentAlbumDetails.value = null
        albumDetailsJob = scope.launch {
            spotifyCatalog.getAlbumDetails(albumId).onSuccess { (album, _) ->
                albumDetailsCache[albumId] = album
                val active = audioEngine.snapshot.value.currentTrack
                if (active?.id == track.id || active?.spotifyAlbumId == albumId) {
                    _currentAlbumDetails.value = album
                }
            }
        }
    }

    private fun tryBackfillAlbumFromArtist(track: Track, overview: SpotifyArtistOverview) {
        if (!track.spotifyAlbumId.isNullOrBlank() || _currentAlbumDetails.value != null || track.album.isBlank()) return
        val matched = overview.popularReleases.firstOrNull {
            it.name.equals(track.album, ignoreCase = true)
        } ?: return
        loadAlbumDetailsFor(track, fallbackAlbumId = matched.id)
    }

    private fun loadArtistOverviewFor(track: Track) {
        artistOverviewJob?.cancel()
        val artistId = track.spotifyArtistId?.takeIf { it.isNotBlank() }
        if (artistId == null) {
            _currentArtistOverview.value = null
            return
        }
        artistOverviewCache[artistId]?.let { cached ->
            _currentArtistOverview.value = cached
            tryBackfillAlbumFromArtist(track, cached)
            return
        }
        _currentArtistOverview.value = null
        artistOverviewJob = scope.launch {
            spotifyCatalog.getArtistOverview(artistId).onSuccess { overview ->
                artistOverviewCache[artistId] = overview
                val active = audioEngine.snapshot.value.currentTrack
                if (active?.spotifyArtistId == artistId) {
                    _currentArtistOverview.value = overview
                    tryBackfillAlbumFromArtist(active, overview)
                }
            }
        }
    }

    private fun loadLyricsFor(track: Track, forceRefresh: Boolean = false) {
        lyricsJob?.cancel()
        _lyricsOffsetNudgeMs.value = 0L
        _currentLyrics.value = null
        _lyricsLoading.value = true
        lyricsJob = scope.launch {
            try {
                _currentLyrics.value = lyricsResolver.resolveLyrics(track, forceRefresh = forceRefresh)
            } finally {
                _lyricsLoading.value = false
            }
        }
    }

    private fun restorePlaybackSession() {
        if (!playbackSessionFile.isFile) return
        runCatching {
            val saved = sessionJson.decodeFromString<PersistedPlaybackSession>(playbackSessionFile.readText(Charsets.UTF_8))
            val active = queueController.restoreSession(saved) ?: return
            pendingResumePositionMs = saved.positionMs.coerceAtLeast(0L)
            audioEngine.setRestoredPreview(active, pendingResumePositionMs)
            loadLyricsFor(active)
            loadAlbumDetailsFor(active)
            loadArtistOverviewFor(active)
        }.onFailure {
            System.err.println("[Session] Failed to restore playback session: ${it.message}")
        }
    }

    private fun persistPlaybackSessionAsync() {
        scope.launch(Dispatchers.IO) { persistPlaybackSessionSync() }
    }

    private fun persistPlaybackSessionSync() {
        runCatching {
            val pos = audioEngine.snapshot.value.positionMs.takeIf { it > 0L } ?: pendingResumePositionMs
            val exported = queueController.exportSession(pos)
            val tmp = File(playbackSessionFile.parentFile, "${playbackSessionFile.name}.tmp")
            tmp.writeText(sessionJson.encodeToString(exported), Charsets.UTF_8)
            if (playbackSessionFile.exists()) playbackSessionFile.delete()
            tmp.renameTo(playbackSessionFile)
        }
    }

    override fun close() {
        sleepTimer.cancel(silent = true)
        runCatching { lanServer.stop() }
        persistPlaybackSessionSync()
        runCatching { scrobbler.close() }
        runCatching { platform.clearNowPlayingToast() }
        runCatching { platform.close() }
        runCatching { audioEngine.close() }
        runCatching { extensionHost.close() }
        runCatching { libraryRepository.close() }
        scope.cancel()
    }

    companion object {
        fun defaultAppDataDir(): File {
            val appData = System.getenv("LOCALAPPDATA")
                ?: System.getProperty("user.home", ".")
            return File(appData, "SpotishitDesktop").apply { mkdirs() }
        }
    }
}
