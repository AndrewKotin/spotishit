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

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YouTubeClient
import com.metrolist.innertube.models.response.PlayerResponse
import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.ports.ResolvedStream
import com.music.spotui.desktop.domain.ports.StreamResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Built-in YouTube Music / InnerTube stream resolver for Spotishit Desktop.
 * Matches Spotify catalog tracks to their corresponding YouTube audio upload and resolves direct
 * playable URLs using Spotishit's proven SONG_CLIENTS order (`VISIONOS` -> `ANDROID_VR_*`),
 * with NewPipe fallback for ciphered streams.
 */
class YouTubeStreamResolver(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
) : StreamResolver {

    private data class CachedStream(
        val stream: ResolvedStream,
        val expiresAtMs: Long,
    )

    private val videoIdCache = ConcurrentHashMap<String, String>()
    private val streamCache = ConcurrentHashMap<String, CachedStream>()

    @Volatile
    private var visitorInitAttempted = false

    override suspend fun resolveStream(track: Track, quality: AudioQualityTier): ResolvedStream? =
        withContext(Dispatchers.IO) {
            ensureVisitorData()

            val videoId = videoIdCache[track.id] ?: matchVideoId(track)?.also { videoIdCache[track.id] = it }
                ?: return@withContext null

            val lowData = quality == AudioQualityTier.LOW_128
            val cacheKey = "$videoId:${if (lowData) "low" else "high"}"
            val now = System.currentTimeMillis()
            streamCache[cacheKey]?.takeIf { it.expiresAtMs - now > EXPIRY_MARGIN_MS }?.let {
                return@withContext it.stream
            }

            for (client in SONG_CLIENTS) {
                val response = runCatching {
                    YouTube.player(videoId = videoId, client = client).getOrNull()
                }.getOrNull() ?: continue

                if (response.playabilityStatus.status != "OK") continue
                val returnedId = response.videoDetails?.videoId
                if (returnedId != null && returnedId != videoId) continue

                val hasDirect = response.streamingData?.adaptiveFormats.orEmpty()
                    .any { it.isAudio && !it.url.isNullOrEmpty() }
                val usable = if (hasDirect) {
                    response
                } else {
                    runCatching { YouTube.newPipePlayer(videoId, response) }.getOrNull() ?: response
                }
                val streaming = usable.streamingData ?: continue
                val format = pickAudioFormat(streaming.adaptiveFormats, lowData) ?: continue
                val url = format.url?.takeIf { it.isNotBlank() } ?: continue
                val headers = streamHeadersFor(client)

                if (!probeRange(url, headers)) continue

                val opus = format.mimeType.contains("opus", ignoreCase = true)
                val codec = if (opus) "Opus" else "AAC"
                val kbps = ((format.averageBitrate ?: format.bitrate) / 1000).coerceAtLeast(0)
                val resolved = ResolvedStream(
                    uri = url,
                    headers = headers,
                    providerId = "builtin.youtube",
                    providerLabel = "YouTube · $codec ${kbps}k",
                    mimeType = format.mimeType.substringBefore(';').trim(),
                    bitrateKbps = kbps,
                    lossless = false,
                )
                val expiresAt = now + streaming.expiresInSeconds.coerceAtLeast(600) * 1000L
                streamCache[cacheKey] = CachedStream(resolved, expiresAt)
                return@withContext resolved
            }
            null
        }

    private suspend fun ensureVisitorData() {
        if (visitorInitAttempted || !YouTube.visitorData.isNullOrBlank()) return
        visitorInitAttempted = true
        runCatching {
            YouTube.visitorData = YouTube.visitorData().getOrNull()
        }
    }

    private suspend fun matchVideoId(track: Track): String? {
        val leadArtist = track.artist.split(ARTIST_SEP).firstOrNull()?.trim().orEmpty()
        val query = "${withoutFeatures(track.title)} $leadArtist".trim()
        if (query.isBlank()) return null

        val songResults = runCatching {
            YouTube.search(query, YouTube.SearchFilter.FILTER_SONG).getOrNull()?.items?.filterIsInstance<SongItem>().orEmpty()
        }.getOrDefault(emptyList())

        pickBestMatch(track, songResults)?.let { return it.id }

        val videoResults = runCatching {
            YouTube.search(query, YouTube.SearchFilter.FILTER_VIDEO).getOrNull()?.items?.filterIsInstance<SongItem>().orEmpty()
        }.getOrDefault(emptyList())

        return pickBestMatch(track, videoResults)?.id
            ?: songResults.firstOrNull()?.id
            ?: videoResults.firstOrNull()?.id
    }

    private fun probeRange(url: String, headers: Map<String, String>): Boolean {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-1")
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            httpClient.newCall(req).execute().use { resp ->
                resp.code == 206 || resp.code == 200
            }
        }.getOrDefault(true) // Accept optimistically on transient IO hiccup
    }

    companion object {
        private const val EXPIRY_MARGIN_MS = 15L * 60_000L
        private const val LOW_DATA_BITRATE = 45_000
        private const val OPUS_LEAD = 10_240

        private val SONG_CLIENTS = listOf(
            YouTubeClient.VISIONOS,
            YouTubeClient.ANDROID_VR_1_43_32,
            YouTubeClient.ANDROID_VR_1_61_48,
            YouTubeClient.ANDROID_VR_NO_AUTH,
        )

        private val ARTIST_SEP = Regex(",|&| feat\\.? | ft\\.? | with ", RegexOption.IGNORE_CASE)
        private val BRACKETS = Regex("\\([^)]*\\)|\\[[^]]*]")
        private val FEATURE_TAG = Regex("[(\\[]\\s*(feat|ft|featuring|with)\\.?\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
        private val ACCENTS = Regex("\\p{M}+")
        private val PENALTY_WORDS = setOf("cover", "karaoke", "tribute", "reaction", "tutorial", "nightcore", "slowed", "8d", "remix")

        internal fun streamHeadersFor(client: YouTubeClient): Map<String, String> = mapOf(
            "User-Agent" to client.userAgent,
        )

        internal fun pickAudioFormat(
            formats: List<PlayerResponse.StreamingData.Format>,
            lowData: Boolean,
        ): PlayerResponse.StreamingData.Format? {
            val audio = formats.filter { it.isAudio && it.isOriginal && !it.url.isNullOrBlank() }
            if (audio.isEmpty()) return null
            return if (lowData) {
                audio.filter { it.bitrate >= LOW_DATA_BITRATE }.ifEmpty { audio }.minByOrNull { it.bitrate }
            } else {
                audio.maxByOrNull { it.bitrate + if (it.mimeType.startsWith("audio/webm")) OPUS_LEAD else 0 }
            }
        }

        internal fun pickBestMatch(track: Track, candidates: List<SongItem>): SongItem? {
            if (candidates.isEmpty()) return null
            return candidates
                .mapNotNull { c -> scoreCandidate(track, c)?.let { c to it } }
                .maxByOrNull { it.second }
                ?.first
        }

        internal fun scoreCandidate(track: Track, candidate: SongItem): Double? {
            val targetTitleWords = words(withoutBrackets(track.title))
            val candTitleWords = words(withoutBrackets(candidate.title))
            if (targetTitleWords.isEmpty() || candTitleWords.isEmpty()) return null

            val sharedTitle = targetTitleWords.intersect(candTitleWords).size.toDouble()
            val titleRatio = (sharedTitle / targetTitleWords.size) * 0.7 + (sharedTitle / candTitleWords.size) * 0.3
            if (titleRatio < 0.35) return null

            val targetArtistWords = words(track.artist)
            val candArtistWords = words(candidate.artists.joinToString(" ") { it.name })
            val artistMatch = if (targetArtistWords.isEmpty()) 0.5 else {
                targetArtistWords.intersect(candArtistWords).size.toDouble() / targetArtistWords.size
            }

            // Duration proximity check
            val candMs = (candidate.duration ?: 0) * 1000L
            val durationScore = if (track.durationMs > 0 && candMs > 0) {
                val diffSec = abs(candMs - track.durationMs) / 1000.0
                when {
                    diffSec <= 3.0 -> 1.0
                    diffSec <= 8.0 -> 0.85
                    diffSec <= 20.0 -> 0.55
                    diffSec <= 45.0 -> 0.2
                    else -> -0.35
                }
            } else 0.5

            // Penalize unwanted covers/remixes unless the target track itself asks for them
            val targetAllWords = words(track.title)
            val candAllWords = words(candidate.title + " " + candidate.artists.joinToString(" ") { it.name })
            val badWordPenalty = PENALTY_WORDS.count { it in candAllWords && it !in targetAllWords } * 0.35

            // Prefer official ATV song uploads slightly over music videos
            val atvBonus = if (!candidate.isVideoSong) 0.12 else 0.0

            val total = titleRatio * 0.45 + artistMatch * 0.30 + durationScore * 0.25 + atvBonus - badWordPenalty
            return total.takeIf { it >= 0.35 }
        }

        private fun withoutFeatures(title: String): String =
            title.replace(FEATURE_TAG, " ").replace(Regex("\\s+"), " ").trim()

        private fun withoutBrackets(title: String): String =
            withoutFeatures(title).replace(BRACKETS, " ").substringBefore(" - ").trim()

        private fun words(text: String): Set<String> {
            val plain = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(ACCENTS, "")
            return plain.split(NON_WORD).filter { it.isNotBlank() }.toSet()
        }
    }
}
