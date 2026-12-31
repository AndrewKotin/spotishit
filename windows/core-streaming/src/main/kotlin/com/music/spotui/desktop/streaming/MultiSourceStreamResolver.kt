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

package com.music.spotui.desktop.streaming

import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.AudioSourceSettings
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.ports.ResolvedStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Parallel multi-source stream orchestrator inspired by `starsinc1708/mediadeka`'s `discover_direct`:
 *
 * - **Tier 1 (Priority):** user's connected personal media servers (Jellyfin, Subsonic, Plex)
 *   and installed Orpheon JS extensions.
 * - **Tier 2 (Parallel Race — first valid wins & cancels losers):** YouTube / YT Music,
 *   SoundCloud (if connected), Audius (open API), and Internet Archive (open CC catalog).
 * - **Tier 3 (Last-resort fallback):** local `yt-dlp` binary when available.
 */
class MultiSourceStreamResolver(
    private val personalServerResolver: PersonalServerStreamResolver,
    private val youtubeResolver: YouTubeStreamResolver,
    private val soundCloudResolver: SoundCloudStreamResolver,
    private val audiusResolver: AudiusStreamResolver,
    private val internetArchiveResolver: InternetArchiveStreamResolver,
    private val ytDlpResolver: YtDlpFallbackResolver,
    private val perSourceTimeoutMs: Long = 8_000L,
    private val yandexMusicResolver: YandexMusicStreamResolver = YandexMusicStreamResolver(),
) {
    /**
     * Resolves the best available stream for [track], skipping any provider ID in [failedProviders].
     */
    suspend fun resolveStream(
        track: Track,
        quality: AudioQualityTier,
        settings: AudioSourceSettings,
        sessions: Map<StreamingServiceId, StoredServiceSession>,
        failedProviders: Set<String> = emptySet(),
        extensionResolver: suspend (Track, AudioQualityTier) -> ResolvedStream? = { _, _ -> null },
    ): ResolvedStream? {
        // Tier 1a: Connected personal servers (lossless prioritized)
        if (settings.personalServersEnabled) {
            val personal = runCatching {
                personalServerResolver.resolveBest(track, quality, sessions, failedProviders)
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (personal != null) return personal
        }

        // Tier 1a.5: Direct Yandex Music track IDs go straight to Yandex Music first
        val ymSession = sessions[StreamingServiceId.YANDEX_MUSIC]
        if (track.id.startsWith("ym:") && settings.yandexMusicEnabled && ymSession != null && "builtin.yandex" !in failedProviders) {
            val ym = runCatching {
                yandexMusicResolver.resolveStream(track, quality, ymSession)
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (ym != null) return ym
        }

        // Tier 1b: Installed Orpheon JS extensions
        if (settings.orpheonEnabled && "extension" !in failedProviders) {
            val ext = runCatching {
                extensionResolver(track, quality)
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (ext != null && ext.providerId !in failedProviders) return ext
        }

        // Tier 2: Direct & open sources
        val tier2Candidates = buildList<suspend () -> ResolvedStream?> {
            if (settings.youtubeEnabled && "builtin.youtube" !in failedProviders) {
                add { youtubeResolver.resolveStream(track, quality) }
            }
            if (settings.yandexMusicEnabled && ymSession != null && "builtin.yandex" !in failedProviders && !track.id.startsWith("ym:")) {
                add { yandexMusicResolver.resolveStream(track, quality, ymSession) }
            }
            val scSession = sessions[StreamingServiceId.SOUNDCLOUD]
            if (settings.soundcloudEnabled && scSession != null && "builtin.soundcloud" !in failedProviders) {
                add { soundCloudResolver.resolveStream(track, quality, scSession) }
            }
            if (settings.audiusEnabled && "builtin.audius" !in failedProviders) {
                add { audiusResolver.resolveStream(track, quality) }
            }
            if (settings.internetArchiveEnabled && "builtin.archive" !in failedProviders) {
                add { internetArchiveResolver.resolveStream(track, quality) }
            }
        }

        if (tier2Candidates.isNotEmpty()) {
            val winner = when {
                settings.parallelDiscoveryEnabled && settings.preferLosslessSources && quality == AudioQualityTier.LOSSLESS && tier2Candidates.size > 1 ->
                    racePreferringLossless(tier2Candidates, perSourceTimeoutMs)
                settings.parallelDiscoveryEnabled && tier2Candidates.size > 1 ->
                    raceFirstValid(tier2Candidates, perSourceTimeoutMs)
                else ->
                    sequentialFirstValid(tier2Candidates, perSourceTimeoutMs)
            }
            if (winner != null) return winner
        }

        // Tier 3: Optional yt-dlp binary fallback
        if (settings.ytDlpFallbackEnabled && "builtin.ytdlp" !in failedProviders && ytDlpResolver.isAvailable()) {
            return runCatching {
                ytDlpResolver.resolveStream(track, quality)
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        }

        return null
    }

    internal suspend fun raceFirstValid(
        tasks: List<suspend () -> ResolvedStream?>,
        timeoutMs: Long,
    ): ResolvedStream? = coroutineScope {
        val resultChannel = Channel<ResolvedStream>(capacity = tasks.size)
        val remaining = AtomicInteger(tasks.size)
        val jobs = ArrayList<Job>(tasks.size)

        for (task in tasks) {
            jobs += launch {
                val found = try {
                    withTimeoutOrNull(timeoutMs) { task() }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
                if (found != null) {
                    resultChannel.trySend(found)
                } else if (remaining.decrementAndGet() == 0) {
                    resultChannel.close()
                }
            }
        }

        val winner = resultChannel.receiveCatching().getOrNull()
        resultChannel.close()
        jobs.forEach { it.cancel() }
        winner
    }

    /**
     * Races [tasks] concurrently and immediately accepts the first lossless result.
     * If a lossy result arrives first, holds up to [losslessGraceMs] for a lossless winner
     * before returning the lossy fallback and cancelling remaining tasks.
     */
    internal suspend fun racePreferringLossless(
        tasks: List<suspend () -> ResolvedStream?>,
        timeoutMs: Long,
        losslessGraceMs: Long = 1_500L,
    ): ResolvedStream? = coroutineScope {
        val resultChannel = Channel<ResolvedStream>(capacity = tasks.size)
        val remaining = AtomicInteger(tasks.size)
        val jobs = ArrayList<Job>(tasks.size)

        for (task in tasks) {
            jobs += launch {
                val found = try {
                    withTimeoutOrNull(timeoutMs) { task() }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
                if (found != null) {
                    resultChannel.trySend(found)
                }
                if (remaining.decrementAndGet() == 0) {
                    resultChannel.close()
                }
            }
        }

        var firstLossy: ResolvedStream? = null
        var winner: ResolvedStream? = null
        try {
            while (true) {
                val next = if (firstLossy == null) {
                    resultChannel.receiveCatching().getOrNull() ?: break
                } else {
                    withTimeoutOrNull(losslessGraceMs) {
                        resultChannel.receiveCatching().getOrNull()
                    } ?: break
                }
                if (next.lossless) {
                    winner = next
                    break
                } else if (firstLossy == null) {
                    firstLossy = next
                }
            }
        } finally {
            resultChannel.close()
            jobs.forEach { it.cancel() }
        }
        winner ?: firstLossy
    }

    private suspend fun sequentialFirstValid(
        tasks: List<suspend () -> ResolvedStream?>,
        timeoutMs: Long,
    ): ResolvedStream? {
        for (task in tasks) {
            val found = try {
                withTimeoutOrNull(timeoutMs) { task() }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (found != null) return found
        }
        return null
    }
}
