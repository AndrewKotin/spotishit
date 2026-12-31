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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.text.Normalizer
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Built-in YouTube Music / InnerTube stream resolver for Spotishit Desktop.
 *
 * Performance & caching upgrades:
 * - Persists `trackId -> videoId` mappings on disk (`cache/yt-video-map.json`, up to 4,000 LRU entries)
 *   so restarts skip `YouTube.search` completely.
 * - Coalesces concurrent resolves for the same `(track.id, quality)` via `CompletableDeferred`.
 * - Remembers the last working InnerTube client to avoid re-probing slow/blocked clients.
 * - Skips the blocking HTTP `probeRange` round-trip for direct un-ciphered URLs (`-250..450 ms/track`).
 */
class YouTubeStreamResolver(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
    private val videoMapFile: File? = null,
) : StreamResolver {

    private data class CachedStream(
        val stream: ResolvedStream,
        val expiresAtMs: Long,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val mapLock = Any()
    private val videoIdCache: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                size > MAX_VIDEO_MAP_ENTRIES
        }
    )
    private val streamCache = ConcurrentHashMap<String, CachedStream>()
    private val inflightResolves = ConcurrentHashMap<String, CompletableDeferred<ResolvedStream?>>()

    @Volatile
    private var preferredClient: YouTubeClient? = null

    @Volatile
    private var visitorInitAttempted = false

    init {
        loadVideoMap()
    }

    override suspend fun resolveStream(track: Track, quality: AudioQualityTier): ResolvedStream? {
        val lowData = quality == AudioQualityTier.LOW_128
        val inflightKey = "${track.id}:${if (lowData) "low" else "high"}"

        // Coalesce concurrent requests for the same track & quality (e.g., playback + prefetch/download)
        inflightResolves[inflightKey]?.let { return it.await() }

        val deferred = CompletableDeferred<ResolvedStream?>()
        val existing = inflightResolves.putIfAbsent(inflightKey, deferred)
        if (existing != null) return existing.await()

        return try {
            val result = resolveStreamInternal(track, lowData)
            deferred.complete(result)
            result
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            inflightResolves.remove(inflightKey, deferred)
        }
    }

    private suspend fun resolveStreamInternal(track: Track, lowData: Boolean): ResolvedStream? =
        withContext(Dispatchers.IO) {
            ensureVisitorData()

            val videoId = videoIdCache[track.id] ?: matchVideoId(track)?.also { found ->
                putVideoIdMapping(track.id, found)
            } ?: return@withContext null

            val cacheKey = "$videoId:${if (lowData) "low" else "high"}"
            val now = System.currentTimeMillis()
            streamCache[cacheKey]?.takeIf { it.expiresAtMs - now > EXPIRY_MARGIN_MS }?.let {
                return@withContext it.stream
            }

            val orderedClients = buildClientOrder()
            for (client in orderedClients) {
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

                // Direct un-ciphered URLs from VISIONOS/ANDROID_VR are valid when playabilityStatus == OK;
                // only run the extra HTTP round-trip when NewPipe deciphering was needed.
                if (!hasDirect && !probeRange(url, headers)) continue

                preferredClient = client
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

    internal fun putVideoIdMapping(trackId: String, videoId: String) {
        if (trackId.isBlank() || videoId.isBlank()) return
        videoIdCache[trackId] = videoId
        persistVideoMap()
    }

    fun peekVideoId(trackId: String): String? = videoIdCache[trackId]

    suspend fun resolveVideoId(track: Track): String? = withContext(Dispatchers.IO) {
        ensureVisitorData()
        videoIdCache[track.id] ?: matchVideoId(track)?.also { found ->
            putVideoIdMapping(track.id, found)
        }
    }

    suspend fun resolveMusicVideoId(track: Track): String? = withContext(Dispatchers.IO) {
        ensureVisitorData()
        val leadArtist = track.artist.split(ARTIST_SEP).firstOrNull()?.trim().orEmpty()
        val query = "${withoutFeatures(track.title)} $leadArtist official music video".trim()
        val videoResults = runCatching {
            YouTube.search(query, YouTube.SearchFilter.FILTER_VIDEO).getOrNull()?.items?.filterIsInstance<SongItem>().orEmpty()
        }.getOrDefault(emptyList())
        videoResults.firstOrNull()?.id ?: resolveVideoId(track)
    }

    internal fun getMappedVideoId(trackId: String): String? = videoIdCache[trackId]

    private fun buildClientOrder(): List<YouTubeClient> {
        val pref = preferredClient ?: return SONG_CLIENTS
        return buildList(SONG_CLIENTS.size) {
            add(pref)
            for (c in SONG_CLIENTS) {
                if (c != pref) add(c)
            }
        }
    }

    private fun loadVideoMap() {
        val file = videoMapFile ?: return
        if (!file.isFile) return
        runCatching {
            val loaded = json.decodeFromString<Map<String, String>>(file.readText(Charsets.UTF_8))
            synchronized(videoIdCache) {
                loaded.entries.take(MAX_VIDEO_MAP_ENTRIES).forEach { (k, v) ->
                    if (k.isNotBlank() && v.isNotBlank()) videoIdCache[k] = v
                }
            }
        }
    }

    private fun persistVideoMap() {
        val file = videoMapFile ?: return
        synchronized(mapLock) {
            runCatching {
                file.parentFile?.mkdirs()
                val snapshot = synchronized(videoIdCache) { LinkedHashMap(videoIdCache) }
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
                if (file.exists()) file.delete()
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        }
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
        }.getOrDefault(true)
    }

    companion object {
        private const val MAX_VIDEO_MAP_ENTRIES = 4_000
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

            val targetAllWords = words(track.title)
            val candAllWords = words(candidate.title + " " + candidate.artists.joinToString(" ") { it.name })
            val badWordPenalty = PENALTY_WORDS.count { it in candAllWords && it !in targetAllWords } * 0.35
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
