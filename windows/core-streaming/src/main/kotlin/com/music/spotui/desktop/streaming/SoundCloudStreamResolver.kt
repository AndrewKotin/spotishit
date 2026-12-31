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
 * SoundCloud resolver backed by the user's connected session from `StreamingServicesManager`.
 * Mirrors `mediadeka/providers/soundcloud/stream.rs`: strictly rejects `BLOCK`, `SNIP`,
 * `snipped == true`, `abr_*` presets, and `/preview/` URLs so 30s previews never replace full tracks.
 */
class SoundCloudStreamResolver(
    private val apiBaseUrl: String = "https://api-v2.soundcloud.com",
    private val httpClient: OkHttpClient = defaultClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedClientId: String? = null

    @Volatile
    private var lastClientIdFailureMs: Long = 0L

    private val clientIdCooldownMs: Long = 60_000L

    data class TranscodingCandidate(
        val url: String,
        val protocol: String,
        val codec: String,
        val bitrateKbps: Int,
    )

    suspend fun resolveStream(
        track: Track,
        quality: AudioQualityTier,
        session: StoredServiceSession?,
    ): ResolvedStream? = withContext(Dispatchers.IO) {
        if (session == null) return@withContext null
        val oauthToken = extractOAuthToken(session)
        if (oauthToken.isBlank()) return@withContext null
        val clientId = ensureClientId(oauthToken) ?: return@withContext null
        val query = "${TrackMatchScorer.withoutFeatures(track.title)} ${track.displayArtist}".trim()
        if (query.isBlank()) return@withContext null

        val searchUrl = "${apiBaseUrl.trimEnd('/')}/search/tracks?q=${enc(query)}&client_id=${enc(clientId)}&limit=8"
        val req = Request.Builder()
            .url(searchUrl)
            .header("Authorization", "OAuth $oauthToken")
            .header("Accept", "application/json")
            .get()
            .build()
        val body = runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    cachedClientId = null
                    return@use null
                }
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull() ?: return@withContext null

        val bestTrack = parseBestFullTrack(body, track) ?: return@withContext null
        val trackAuth = bestTrack.str("track_authorization")
        val transcodings = (bestTrack["media"] as? JsonObject)?.get("transcodings") as? JsonArray ?: return@withContext null
        val chosenList = pickTranscodings(transcodings, lowData = quality == AudioQualityTier.LOW_128)
        if (chosenList.isEmpty()) return@withContext null

        for (tc in chosenList) {
            val resolveUrl = buildString {
                append(tc.url)
                append(if (tc.url.contains('?')) '&' else '?')
                append("client_id=${enc(clientId)}")
                if (!trackAuth.isNullOrBlank()) append("&track_authorization=${enc(trackAuth)}")
            }
            val tcReq = Request.Builder()
                .url(resolveUrl)
                .header("Authorization", "OAuth $oauthToken")
                .header("Accept", "application/json")
                .get()
                .build()
            val cdnUrl = runCatching {
                httpClient.newCall(tcReq).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    obj.str("url")
                }
            }.getOrNull() ?: continue

            if (cdnUrl.contains("/preview/", ignoreCase = true)) continue
            val labelCodec = tc.codec.ifBlank { "Stream" }
            val label = buildString {
                append("SoundCloud · ")
                append(labelCodec)
                if (tc.bitrateKbps > 0) append(" ${tc.bitrateKbps}k")
            }
            return@withContext ResolvedStream(
                uri = cdnUrl,
                headers = emptyMap(),
                providerId = "builtin.soundcloud",
                providerLabel = label,
                bitrateKbps = tc.bitrateKbps,
                lossless = false,
            )
        }
        null
    }

    internal fun parseBestFullTrack(rawJson: String, target: Track): JsonObject? {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val collection = root["collection"] as? JsonArray ?: return null

        var best: JsonObject? = null
        var bestScore = -1.0
        for (el in collection) {
            val obj = el as? JsonObject ?: continue
            if (obj.str("kind") != "track") continue
            val policy = obj.str("policy").orEmpty()
            if (policy.equals("BLOCK", true) || policy.equals("SNIP", true)) continue
            if ((obj["streamable"] as? JsonPrimitive)?.booleanOrNull == false) continue

            val transcodings = (obj["media"] as? JsonObject)?.get("transcodings") as? JsonArray ?: continue
            if (pickTranscodings(transcodings, lowData = false).isEmpty()) continue

            val title = obj.str("title").orEmpty()
            val user = obj["user"] as? JsonObject
            val artist = user?.str("username").orEmpty()
            val durMs = (obj["full_duration"] as? JsonPrimitive)?.longOrNull
                ?: (obj["duration"] as? JsonPrimitive)?.longOrNull
                ?: 0L
            val score = TrackMatchScorer.score(
                targetTitle = target.title,
                targetArtist = target.artist,
                targetDurationMs = target.durationMs,
                candidateTitle = title,
                candidateArtist = artist,
                candidateDurationMs = durMs,
                isOfficialAudio = true,
            ) ?: continue
            if (score > bestScore) {
                bestScore = score
                best = obj
            }
        }
        return best
    }

    internal fun pickTranscodings(
        transcodings: JsonArray,
        lowData: Boolean,
    ): List<TranscodingCandidate> {
        val valid = ArrayList<TranscodingCandidate>()
        for (el in transcodings) {
            val obj = el as? JsonObject ?: continue
            if ((obj["snipped"] as? JsonPrimitive)?.booleanOrNull == true) continue
            val preset = obj.str("preset").orEmpty()
            if (preset.startsWith("abr_", ignoreCase = true)) continue
            val url = obj.str("url")?.takeIf { it.startsWith("https://", true) } ?: continue
            val format = obj["format"] as? JsonObject ?: continue
            val protocol = format.str("protocol").orEmpty().lowercase()
            val mime = format.str("mime_type").orEmpty().lowercase()
            if (protocol != "progressive" && protocol != "hls") continue
            val codec = when {
                mime.contains("opus") -> "Opus"
                mime.contains("mp4") || mime.contains("aac") -> "AAC"
                mime.contains("mpeg") || mime.contains("mp3") -> "MP3"
                else -> "Audio"
            }
            val bitrate = when {
                preset.contains("256") -> 256
                preset.contains("160") -> 160
                preset.contains("128") -> 128
                codec == "Opus" -> 64
                else -> 128
            }
            valid.add(TranscodingCandidate(url, protocol, codec, bitrate))
        }
        return if (lowData) {
            valid.sortedWith(compareBy<TranscodingCandidate> { it.bitrateKbps }.thenByDescending { it.protocol == "progressive" })
        } else {
            valid.sortedWith(
                compareByDescending<TranscodingCandidate> { it.protocol == "progressive" }
                    .thenByDescending { it.bitrateKbps }
                    .thenByDescending { it.codec == "Opus" },
            )
        }
    }

    private fun extractOAuthToken(session: StoredServiceSession): String {
        if (session.token.isNotBlank()) return session.token.trim()
        val cookie = session.cookieHeader
        val match = OAUTH_COOKIE_REGEX.find(cookie)
        return match?.groupValues?.get(1)?.trim().orEmpty()
    }

    private fun ensureClientId(oauthToken: String): String? {
        cachedClientId?.let { return it }
        if (System.currentTimeMillis() - lastClientIdFailureMs < clientIdCooldownMs) {
            return null
        }
        // Try fetching the SoundCloud homepage and scanning for client_id in JS bundles.
        val html = runCatching {
            val req = Request.Builder()
                .url("https://soundcloud.com/")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Authorization", "OAuth $oauthToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp -> if (resp.isSuccessful) resp.body?.string() else null }
        }.getOrNull()
        if (html == null) {
            lastClientIdFailureMs = System.currentTimeMillis()
            return null
        }
        val scriptUrls = SCRIPT_URL_REGEX.findAll(html).map { it.groupValues[1] }.toList().takeLast(4).reversed()
        for (sUrl in scriptUrls) {
            val js = runCatching {
                val req = Request.Builder().url(sUrl).get().build()
                httpClient.newCall(req).execute().use { resp -> if (resp.isSuccessful) resp.body?.string() else null }
            }.getOrNull() ?: continue
            val cid = CLIENT_ID_REGEX.find(js)?.groupValues?.get(1)
            if (!cid.isNullOrBlank()) {
                cachedClientId = cid
                return cid
            }
        }
        lastClientIdFailureMs = System.currentTimeMillis()
        return null
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    companion object {
        private val OAUTH_COOKIE_REGEX = Regex("""oauth_token=([^;\s]+)""")
        private val SCRIPT_URL_REGEX = Regex("""src="(https://a-v2\.sndcdn\.com/assets/[^"]+\.js)"""")
        private val CLIENT_ID_REGEX = Regex("""client_id:"([A-Za-z0-9]{20,40})"""")
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
