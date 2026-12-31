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

import com.music.spotui.desktop.domain.match.TrackMatchScorer
import com.music.spotui.desktop.domain.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class EnrichedTrackMetadata(
    val artworkUrl: String? = null,
    val releaseDate: String? = null,
    val isrc: String? = null,
    val album: String? = null,
    val source: String = "",
)

/**
 * Guest metadata enricher querying public iTunes Search, Deezer API, and MusicBrainz
 * to fill missing artwork URLs, release dates, and ISRCs on local or sparse tracks.
 */
class CatalogMetadataEnricher(
    private val httpClient: OkHttpClient = defaultClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = TtlLruCache<String, EnrichedTrackMetadata>(maxEntries = 1_500, ttlMs = 7L * 86_400_000L)

    suspend fun enrich(track: Track): EnrichedTrackMetadata? = withContext(Dispatchers.IO) {
        val cacheKey = "${TrackMatchScorer.cleanTitle(track.title).lowercase()}|${track.displayArtist.lowercase()}"
        cache.get(cacheKey)?.let { return@withContext it }

        val query = "${TrackMatchScorer.withoutFeatures(track.title)} ${track.displayArtist}".trim()
        if (query.isBlank()) return@withContext null

        val deezer = runCatching { queryDeezer(track, query) }.getOrNull()
        val itunes = if (deezer?.artworkUrl.isNullOrBlank() || deezer?.releaseDate.isNullOrBlank()) {
            runCatching { queryItunes(track, query) }.getOrNull()
        } else null
        val mb = if (deezer?.isrc.isNullOrBlank() && (deezer?.releaseDate.isNullOrBlank() && itunes?.releaseDate.isNullOrBlank())) {
            runCatching { queryMusicBrainz(track) }.getOrNull()
        } else null

        val merged = EnrichedTrackMetadata(
            artworkUrl = deezer?.artworkUrl ?: itunes?.artworkUrl,
            releaseDate = deezer?.releaseDate ?: itunes?.releaseDate ?: mb?.releaseDate,
            isrc = deezer?.isrc ?: mb?.isrc,
            album = deezer?.album ?: itunes?.album ?: mb?.album,
            source = listOfNotNull(
                deezer?.source?.takeIf { it.isNotBlank() },
                itunes?.source?.takeIf { it.isNotBlank() },
                mb?.source?.takeIf { it.isNotBlank() },
            ).joinToString(" + "),
        )
        if (merged.artworkUrl == null && merged.releaseDate == null && merged.isrc == null) {
            return@withContext null
        }
        cache.put(cacheKey, merged)
        merged
    }

    private fun queryDeezer(track: Track, query: String): EnrichedTrackMetadata? {
        val body = fetch("https://api.deezer.com/search/track?limit=5&q=${enc(query)}") ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val data = root["data"] as? JsonArray ?: return null
        var best: JsonObject? = null
        var bestScore = -1.0
        for (el in data) {
            val obj = el as? JsonObject ?: continue
            val title = obj.str("title").orEmpty()
            val artist = (obj["artist"] as? JsonObject)?.str("name").orEmpty()
            val durMs = ((obj["duration"] as? JsonPrimitive)?.longOrNull ?: 0L) * 1000L
            val s = TrackMatchScorer.score(track.title, track.artist, track.durationMs, title, artist, durMs, true) ?: continue
            if (s > bestScore) {
                bestScore = s
                best = obj
            }
        }
        val hit = best ?: return null
        val album = hit["album"] as? JsonObject
        val cover = album?.str("cover_xl") ?: album?.str("cover_big") ?: album?.str("cover_medium")
        return EnrichedTrackMetadata(
            artworkUrl = cover,
            releaseDate = album?.str("release_date"),
            isrc = hit.str("isrc"),
            album = album?.str("title"),
            source = "Deezer",
        )
    }

    private fun queryItunes(track: Track, query: String): EnrichedTrackMetadata? {
        val body = fetch("https://itunes.apple.com/search?media=music&entity=song&limit=5&term=${enc(query)}") ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val results = root["results"] as? JsonArray ?: return null
        var best: JsonObject? = null
        var bestScore = -1.0
        for (el in results) {
            val obj = el as? JsonObject ?: continue
            val title = obj.str("trackName").orEmpty()
            val artist = obj.str("artistName").orEmpty()
            val durMs = (obj["trackTimeMillis"] as? JsonPrimitive)?.longOrNull ?: 0L
            val s = TrackMatchScorer.score(track.title, track.artist, track.durationMs, title, artist, durMs, true) ?: continue
            if (s > bestScore) {
                bestScore = s
                best = obj
            }
        }
        val hit = best ?: return null
        val art = hit.str("artworkUrl100")?.replace("100x100bb", "600x600bb")
        val release = hit.str("releaseDate")?.take(10)
        return EnrichedTrackMetadata(
            artworkUrl = art,
            releaseDate = release,
            album = hit.str("collectionName"),
            source = "iTunes",
        )
    }

    private fun queryMusicBrainz(track: Track): EnrichedTrackMetadata? {
        val q = """recording:"${TrackMatchScorer.cleanTitle(track.title)}" AND artist:"${track.displayArtist}""""
        val body = fetch(
            "https://musicbrainz.org/ws/2/recording/?fmt=json&limit=3&query=${enc(q)}",
            userAgent = "SpotishitDesktop/1.4 (https://github.com/AndrewKotin/spotishit)",
        ) ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val recs = root["recordings"] as? JsonArray ?: return null
        val hit = recs.firstOrNull() as? JsonObject ?: return null
        val isrc = (hit["isrcs"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
        val firstRelease = (hit["releases"] as? JsonArray)?.firstOrNull() as? JsonObject
        val relDate = firstRelease?.str("date") ?: hit.str("first-release-date")
        return EnrichedTrackMetadata(
            releaseDate = relDate,
            isrc = isrc,
            album = firstRelease?.str("title"),
            source = "MusicBrainz",
        )
    }

    private fun fetch(url: String, userAgent: String = "SpotishitDesktop/1.4"): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", userAgent)
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
