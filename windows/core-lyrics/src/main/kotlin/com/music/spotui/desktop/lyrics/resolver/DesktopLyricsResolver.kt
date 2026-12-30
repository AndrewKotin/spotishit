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

package com.music.spotui.desktop.lyrics.resolver

import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.LyricsSourceSettings
import com.music.spotui.desktop.domain.model.LyricsSyncType
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.domain.ports.ExtensionLyricsProvider
import com.music.spotui.desktop.domain.ports.LyricsResolver
import com.music.spotui.desktop.lyrics.parser.LyricsParser
import com.music.spotui.desktop.lyrics.providers.WordSyncedLyricsProviders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Multi-tier desktop lyrics resolver with parallel racing & offline disk caching:
 * 1. Disk cache (`.v2.lyrics.json` so older line-only cache auto-upgrades to word-synced)
 * 2. Local `.ttml` sidecar (word-synced)
 * 3. Parallel race across enabled word-synced providers (LyricsPlus, BetterLyrics, PaxSenix,
 *    NetEase YRC), Orpheon JS extensions, Spotify native color-lyrics, and LRCLIB
 * 4. Local `.lrc` / embedded tags fallback when online providers miss
 *
 * Mirrors Spotishit Android's ranking: returns immediately on a word-synced (`SYLLABLE`) hit,
 * or holds a line-synced (`LINE`) hit for up to 1.8 s waiting for a word-synced upgrade.
 */
class DesktopLyricsResolver(
    private val cacheDir: File,
    private val spotifyLyricsProvider: (suspend (Track) -> LyricsDocument?)? = null,
    private val extensionLyricsProvider: ExtensionLyricsProvider? = null,
    private val enableLrclibFallback: Boolean = true,
    private val settingsProvider: () -> LyricsSourceSettings = { LyricsSourceSettings() },
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build(),
) : LyricsResolver {

    private val json = Json { ignoreUnknownKeys = true }
    private val wordProviders = WordSyncedLyricsProviders(httpClient)

    init {
        cacheDir.mkdirs()
    }

    override suspend fun resolveLyrics(track: Track, forceRefresh: Boolean): LyricsDocument? = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            readCached(track.id)?.let { return@withContext it }
        }

        // 1. Local word-synced TTML sidecar wins instantly for local tracks
        var localFallback: LyricsDocument? = null
        if (track.sourceType == TrackSourceType.LOCAL) {
            resolveLocalSidecar(track, onlyExt = "ttml")?.let { doc ->
                writeCached(doc)
                return@withContext doc
            }
            localFallback = resolveLocalSidecar(track, onlyExt = null) ?: resolveEmbeddedTag(track)
            if (localFallback?.syncType == LyricsSyncType.SYLLABLE) {
                writeCached(localFallback)
                return@withContext localFallback
            }
        }

        val cfg = settingsProvider()
        val tasks = mutableListOf<Pair<Int, suspend () -> LyricsDocument?>>()

        if (cfg.wordSyncedEnabled) {
            if (cfg.lyricsPlusEnabled) tasks += 1 to { wordProviders.fetchLyricsPlus(track) }
            if (cfg.betterLyricsEnabled) tasks += 2 to { wordProviders.fetchBetterLyrics(track) }
            if (cfg.paxSenixEnabled) tasks += 3 to { wordProviders.fetchPaxSenix(track) }
            if (cfg.neteaseEnabled) tasks += 4 to { wordProviders.fetchNetEase(track) }
        }

        extensionLyricsProvider?.let { ext ->
            tasks += 0 to {
                ext.fetchLyrics(track)?.let { (raw, provider) -> LyricsParser.parse(raw, track.id, provider) }
            }
        }

        if (!track.spotifyTrackId.isNullOrBlank() && spotifyLyricsProvider != null) {
            tasks += 5 to { spotifyLyricsProvider.invoke(track) }
        }

        if (enableLrclibFallback && cfg.lrclibEnabled) {
            tasks += 6 to { wordProviders.fetchLrclib(track) }
        }

        val winner = if (tasks.isNotEmpty()) {
            raceProviders(tasks, initialBest = localFallback)
        } else {
            localFallback
        }

        if (winner != null && !winner.isEmpty) {
            writeCached(winner)
            winner
        } else {
            localFallback?.also { writeCached(it) }
        }
    }

    private suspend fun raceProviders(
        tasks: List<Pair<Int, suspend () -> LyricsDocument?>>,
        initialBest: LyricsDocument?,
    ): LyricsDocument? = coroutineScope {
        val channel = Channel<Pair<Int, LyricsDocument?>>(capacity = tasks.size)
        val jobs = tasks.map { (priority, block) ->
            launch(Dispatchers.IO) {
                val doc = runCatching { block() }.getOrNull()
                channel.trySend(priority to doc)
            }
        }

        var bestDoc: LyricsDocument? = initialBest
        var bestRank = rankOf(initialBest)
        var bestPriority = Int.MAX_VALUE
        var remaining = jobs.size
        val startMs = System.nanoTime() / 1_000_000L
        var lineHitAtMs: Long? = if (bestRank >= RANK_LINE) startMs else null

        while (remaining > 0) {
            val nowMs = System.nanoTime() / 1_000_000L
            val totalRemaining = (startMs + TOTAL_WAIT_MS - nowMs).coerceAtLeast(0L)
            val limit = if (lineHitAtMs != null) {
                minOf(totalRemaining, (lineHitAtMs + LINE_UPGRADE_WAIT_MS - nowMs).coerceAtLeast(0L))
            } else {
                totalRemaining
            }
            if (limit <= 0L) break

            val received = withTimeoutOrNull(limit) { channel.receive() } ?: break
            remaining--
            val (priority, doc) = received
            val r = rankOf(doc)
            if (doc != null && r > 0) {
                if (r > bestRank || (r == bestRank && priority < bestPriority)) {
                    bestDoc = doc
                    bestRank = r
                    bestPriority = priority
                }
                if (bestRank >= RANK_SYLLABLE) {
                    break
                }
                if (bestRank >= RANK_LINE && lineHitAtMs == null) {
                    lineHitAtMs = System.nanoTime() / 1_000_000L
                }
            }
        }

        jobs.forEach { it.cancel() }
        channel.close()
        bestDoc
    }

    private fun rankOf(doc: LyricsDocument?): Int {
        if (doc == null || doc.isEmpty) return 0
        return when (doc.syncType) {
            LyricsSyncType.SYLLABLE -> if (doc.lines.any { it.isWordSynced }) RANK_SYLLABLE else RANK_LINE
            LyricsSyncType.LINE -> RANK_LINE
            LyricsSyncType.PLAIN -> RANK_PLAIN
            LyricsSyncType.NONE -> 0
        }
    }

    private fun resolveLocalSidecar(track: Track, onlyExt: String?): LyricsDocument? {
        val file = runCatching {
            if (track.sourceUri.startsWith("file:", ignoreCase = true)) File(URI(track.sourceUri))
            else File(track.sourceUri)
        }.getOrNull() ?: return null
        val base = file.nameWithoutExtension
        val parent = file.parentFile ?: return null
        val exts = if (onlyExt != null) listOf(onlyExt) else listOf("ttml", "lrc", "txt")
        for (ext in exts) {
            val sidecar = File(parent, "$base.$ext")
            if (sidecar.isFile) {
                val text = runCatching { sidecar.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                LyricsParser.parse(text, track.id, "Local .$ext")?.let { return it }
            }
        }
        return null
    }

    private fun resolveEmbeddedTag(track: Track): LyricsDocument? {
        val file = runCatching {
            if (track.sourceUri.startsWith("file:", ignoreCase = true)) File(URI(track.sourceUri))
            else File(track.sourceUri)
        }.getOrNull()?.takeIf { it.isFile } ?: return null

        return runCatching {
            val raw = AudioFileIO.read(file).tag?.getFirst(FieldKey.LYRICS)?.trim().orEmpty()
            if (raw.isEmpty()) null else LyricsParser.parse(raw, track.id, "Embedded Tag")
        }.getOrNull()
    }

    private fun readCached(trackId: String): LyricsDocument? {
        val f = cacheFile(trackId)
        if (!f.isFile) return null
        return runCatching { json.decodeFromString<LyricsDocument>(f.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun writeCached(doc: LyricsDocument) {
        runCatching { cacheFile(doc.trackId).writeText(json.encodeToString(doc), Charsets.UTF_8) }
    }

    private fun cacheFile(trackId: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(trackId.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(cacheDir, "$hash.v2.lyrics.json")
    }

    companion object {
        private const val RANK_SYLLABLE = 300
        private const val RANK_LINE = 200
        private const val RANK_PLAIN = 100
        private const val LINE_UPGRADE_WAIT_MS = 1_800L
        private const val TOTAL_WAIT_MS = 5_000L
    }
}
