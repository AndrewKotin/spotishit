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
import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.ports.ResolvedStream
import com.music.spotui.desktop.domain.ports.StreamResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Official public Audius API resolver (`https://api.audius.co/v1`).
 * Requires no authentication and provides direct MP3 streams (up to 320 kbps) for
 * electronic, phonk, hip-hop, and independent releases.
 */
class AudiusStreamResolver(
    private val baseUrl: String = "https://api.audius.co/v1",
    private val appName: String = "SpotishitDesktop",
    private val httpClient: OkHttpClient = defaultClient,
    private val verifyStreamReachable: Boolean = true,
) : StreamResolver {

    private val json = Json { ignoreUnknownKeys = true }
    private val matchCache = TtlLruCache<String, String>(maxEntries = 1_000, ttlMs = 6L * 3600_000L)

    fun invalidateStream(trackId: String) {
        matchCache.remove(trackId)
    }

    override suspend fun resolveStream(track: Track, quality: AudioQualityTier): ResolvedStream? =
        withContext(Dispatchers.IO) {
            val base = baseUrl.trimEnd('/')
            val cachedId = matchCache.get(track.id)
            if (!cachedId.isNullOrBlank()) {
                val cachedStream = streamFor(base, cachedId)
                if (!verifyStreamReachable || isStreamReachable(cachedStream.uri)) {
                    return@withContext cachedStream
                }
                matchCache.remove(track.id)
                return@withContext null
            }

            val query = "${TrackMatchScorer.withoutFeatures(track.title)} ${track.displayArtist}".trim()
            if (query.isBlank()) return@withContext null
            val url = "$base/tracks/search?query=${enc(query)}&app_name=${enc(appName)}"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "SpotishitDesktop/1.4")
                .get()
                .build()
            val body = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    resp.body?.string()
                }
            }.getOrNull() ?: return@withContext null

            val audiusId = parseBestTrackId(body, track) ?: return@withContext null
            val candidate = streamFor(base, audiusId)
            if (verifyStreamReachable && !isStreamReachable(candidate.uri)) {
                matchCache.remove(track.id)
                return@withContext null
            }
            matchCache.put(track.id, audiusId)
            candidate
        }

    private fun isStreamReachable(url: String): Boolean = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-0")
            .header("User-Agent", "SpotishitDesktop/1.4")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            resp.code in 200..299 || resp.code == 416
        }
    }.getOrDefault(false)

    internal fun parseBestTrackId(rawJson: String, track: Track): String? {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val data = root["data"] as? JsonArray ?: return null

        var bestId: String? = null
        var bestScore = -1.0
        for (el in data) {
            val obj = el as? JsonObject ?: continue
            val isStreamable = (obj["is_streamable"] as? JsonPrimitive)?.booleanOrNull ?: true
            val isUnlisted = (obj["is_unlisted"] as? JsonPrimitive)?.booleanOrNull ?: false
            if (!isStreamable || isUnlisted) continue

            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: continue
            val title = obj.str("title").orEmpty()
            val user = obj["user"] as? JsonObject
            val artist = user?.str("name").orEmpty()
            val durMs = ((obj["duration"] as? JsonPrimitive)?.longOrNull ?: 0L) * 1000L

            val score = TrackMatchScorer.score(
                targetTitle = track.title,
                targetArtist = track.artist,
                targetDurationMs = track.durationMs,
                candidateTitle = title,
                candidateArtist = artist,
                candidateDurationMs = durMs,
                isOfficialAudio = true,
            ) ?: continue
            if (score > bestScore) {
                bestScore = score
                bestId = id
            }
        }
        return bestId
    }

    private fun streamFor(base: String, id: String): ResolvedStream = ResolvedStream(
        uri = "$base/tracks/${enc(id)}/stream?app_name=${enc(appName)}",
        headers = mapOf("User-Agent" to "SpotishitDesktop/1.4"),
        providerId = "builtin.audius",
        providerLabel = "Audius · 320k",
        mimeType = "audio/mpeg",
        bitrateKbps = 320,
        lossless = false,
    )

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
