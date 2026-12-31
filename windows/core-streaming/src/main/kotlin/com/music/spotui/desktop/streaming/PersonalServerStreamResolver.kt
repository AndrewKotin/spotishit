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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Resolves tracks directly from the user's connected personal media servers
 * (Jellyfin, Subsonic / Navidrome, Plex). Mirrors `mediadeka`'s Jellyfin original
 * stream/download logic so lossless files are streamed directly whenever available.
 */
class PersonalServerStreamResolver(
    private val httpClient: OkHttpClient = defaultClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val plexEndpointCache = TtlLruCache<String, PlexEndpoint>(maxEntries = 16, ttlMs = 30L * 60_000L)

    internal data class PlexEndpoint(
        val baseUrl: String,
        val accessToken: String,
    )

    suspend fun resolveBest(
        track: Track,
        quality: AudioQualityTier,
        sessions: Map<StreamingServiceId, StoredServiceSession>,
        failedProviders: Set<String> = emptySet(),
    ): ResolvedStream? = coroutineScope {
        val jobs = buildList {
            sessions[StreamingServiceId.JELLYFIN]?.takeIf { "server.jellyfin" !in failedProviders }?.let { s ->
                add(async { runCatching { resolveFromJellyfin(track, s) }.getOrNull() })
            }
            sessions[StreamingServiceId.SUBSONIC]?.takeIf { "server.subsonic" !in failedProviders }?.let { s ->
                add(async { runCatching { resolveFromSubsonic(track, quality, s) }.getOrNull() })
            }
            sessions[StreamingServiceId.PLEX]?.takeIf { "server.plex" !in failedProviders }?.let { s ->
                add(async { runCatching { resolveFromPlex(track, s) }.getOrNull() })
            }
        }
        if (jobs.isEmpty()) return@coroutineScope null
        val results = jobs.awaitAll().filterNotNull()
        // Prefer lossless streams, then higher bitrate.
        results.maxWithOrNull(compareBy<ResolvedStream> { it.lossless }.thenBy { it.bitrateKbps })
    }

    suspend fun resolveFromJellyfin(
        track: Track,
        session: StoredServiceSession,
    ): ResolvedStream? = withContext(Dispatchers.IO) {
        val base = session.serverUrl.trimEnd('/')
        if (base.isBlank() || session.token.isBlank() || session.userId.isBlank()) return@withContext null

        val authHeader = """MediaBrowser Client="Spotishit", Device="Desktop", DeviceId="spotishit-win", Version="1.4.0", Token="${session.token}""""
        if (track.id.startsWith("jf:")) {
            val itemId = track.id.removePrefix("jf:").trim()
            if (itemId.isNotBlank()) {
                val codec = track.codec.uppercase().ifBlank { "Audio" }
                return@withContext ResolvedStream(
                    uri = "$base/Items/${enc(itemId)}/Download",
                    headers = mapOf("Authorization" to authHeader),
                    providerId = "server.jellyfin",
                    providerLabel = buildLabel("Jellyfin", codec, track.bitrateKbps, track.lossless),
                    bitrateKbps = track.bitrateKbps.coerceAtLeast(0),
                    lossless = track.lossless,
                )
            }
        }
        val query = "${TrackMatchScorer.withoutFeatures(track.title)} ${track.displayArtist}".trim()
        if (query.isBlank()) return@withContext null

        val url = "$base/Users/${enc(session.userId)}/Items" +
            "?IncludeItemTypes=Audio&Recursive=true&Limit=10&SearchTerm=${enc(query)}&Fields=MediaSources,MediaStreams"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", authHeader)
            .header("Accept", "application/json")
            .get()
            .build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            resp.body?.string().orEmpty()
        }
        parseJellyfinMatch(body, base, authHeader, track)
    }

    internal fun parseJellyfinMatch(
        rawJson: String,
        serverBase: String,
        authHeader: String,
        track: Track,
    ): ResolvedStream? {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val items = root["Items"] as? JsonArray ?: return null

        var bestItem: JsonObject? = null
        var bestScore = -1.0
        for (el in items) {
            val obj = el as? JsonObject ?: continue
            if (obj.str("Type") != "Audio") continue
            val id = obj.str("Id")?.takeIf { it.isNotBlank() } ?: continue
            val title = obj.str("Name").orEmpty()
            val artists = (obj["Artists"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.joinToString(" ")
                .orEmpty()
                .ifBlank { obj.str("AlbumArtist").orEmpty() }
            val runTimeTicks = (obj["RunTimeTicks"] as? JsonPrimitive)?.longOrNull ?: 0L
            val durMs = runTimeTicks / 10_000L
            val score = TrackMatchScorer.score(
                targetTitle = track.title,
                targetArtist = track.artist,
                targetDurationMs = track.durationMs,
                candidateTitle = title,
                candidateArtist = artists,
                candidateDurationMs = durMs,
                isOfficialAudio = true,
            ) ?: continue
            if (score > bestScore && id.isNotBlank()) {
                bestScore = score
                bestItem = obj
            }
        }
        val winner = bestItem ?: return null
        val itemId = winner.str("Id") ?: return null
        val media = (winner["MediaSources"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { it.str("Id").equals(itemId, ignoreCase = true) }
            ?: (winner["MediaSources"] as? JsonArray)?.firstOrNull() as? JsonObject
        val container = media?.str("Container")?.substringBefore(',')?.uppercase().orEmpty()
        val streams = (media?.get("MediaStreams") as? JsonArray) ?: (winner["MediaStreams"] as? JsonArray)
        val audioStream = streams?.mapNotNull { it as? JsonObject }?.firstOrNull { it.str("Type") == "Audio" }
        val codec = audioStream?.str("Codec")?.uppercase()?.ifBlank { container } ?: container.ifBlank { "Audio" }
        val bitrateKbps = ((audioStream?.get("BitRate") as? JsonPrimitive)?.longOrNull ?: 0L) / 1000L
        val lossless = codec in LOSSLESS_CODECS

        return ResolvedStream(
            uri = "$serverBase/Items/${enc(itemId)}/Download",
            headers = mapOf("Authorization" to authHeader),
            providerId = "server.jellyfin",
            providerLabel = buildLabel("Jellyfin", codec, bitrateKbps.toInt(), lossless),
            bitrateKbps = bitrateKbps.toInt().coerceAtLeast(0),
            lossless = lossless,
        )
    }

    suspend fun resolveFromSubsonic(
        track: Track,
        quality: AudioQualityTier,
        session: StoredServiceSession,
    ): ResolvedStream? = withContext(Dispatchers.IO) {
        val base = session.serverUrl.trimEnd('/')
        val parts = session.token.split(':', limit = 2)
        if (base.isBlank() || session.userId.isBlank() || parts.size != 2) return@withContext null
        val (token, salt) = parts
        val authParams = "u=${enc(session.userId)}&t=${enc(token)}&s=${enc(salt)}&v=1.16.1&c=spotishit&f=json"
        if (track.id.startsWith("sub:")) {
            val id = track.id.removePrefix("sub:").trim()
            if (id.isNotBlank()) {
                val lowData = quality == AudioQualityTier.LOW_128
                val streamUrl = buildString {
                    append("$base/rest/stream.view?$authParams&id=${enc(id)}")
                    if (lowData) append("&maxBitRate=128")
                }
                val lossless = !lowData && track.lossless
                val codec = if (lowData) "MP3" else track.codec.uppercase().ifBlank { "Audio" }
                val kbps = if (lowData) 128 else track.bitrateKbps
                return@withContext ResolvedStream(
                    uri = streamUrl,
                    headers = emptyMap(),
                    providerId = "server.subsonic",
                    providerLabel = buildLabel("Subsonic", codec, kbps, lossless),
                    bitrateKbps = kbps.coerceAtLeast(0),
                    lossless = lossless,
                )
            }
        }
        val query = "${TrackMatchScorer.withoutFeatures(track.title)} ${track.displayArtist}".trim()
        if (query.isBlank()) return@withContext null

        val url = "$base/rest/search3.view?$authParams&query=${enc(query)}&songCount=10&artistCount=0&albumCount=0"
        val req = Request.Builder().url(url).header("Accept", "application/json").get().build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            resp.body?.string().orEmpty()
        }
        parseSubsonicMatch(body, base, authParams, quality, track)
    }

    internal fun parseSubsonicMatch(
        rawJson: String,
        serverBase: String,
        authParams: String,
        quality: AudioQualityTier,
        track: Track,
    ): ResolvedStream? {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val sub = root["subsonic-response"] as? JsonObject ?: return null
        if (sub.str("status") != "ok") return null
        val songs = (sub["searchResult3"] as? JsonObject)?.get("song") as? JsonArray ?: return null

        var bestSong: JsonObject? = null
        var bestScore = -1.0
        for (el in songs) {
            val obj = el as? JsonObject ?: continue
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: continue
            val title = obj.str("title").orEmpty()
            val artist = obj.str("artist").orEmpty()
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
            if (score > bestScore && id.isNotBlank()) {
                bestScore = score
                bestSong = obj
            }
        }
        val winner = bestSong ?: return null
        val id = winner.str("id") ?: return null
        val suffix = winner.str("suffix")?.uppercase().orEmpty()
        val bitrate = (winner["bitRate"] as? JsonPrimitive)?.intOrNull ?: 0
        val lowData = quality == AudioQualityTier.LOW_128
        val streamUrl = buildString {
            append("$serverBase/rest/stream.view?$authParams&id=${enc(id)}")
            if (lowData) append("&maxBitRate=128")
        }
        val lossless = !lowData && suffix in LOSSLESS_CODECS
        val codec = if (lowData) "MP3" else suffix.ifBlank { "Audio" }
        val kbps = if (lowData) 128 else bitrate

        return ResolvedStream(
            uri = streamUrl,
            headers = emptyMap(),
            providerId = "server.subsonic",
            providerLabel = buildLabel("Subsonic", codec, kbps, lossless),
            bitrateKbps = kbps.coerceAtLeast(0),
            lossless = lossless,
        )
    }

    suspend fun resolveFromPlex(
        track: Track,
        session: StoredServiceSession,
    ): ResolvedStream? = withContext(Dispatchers.IO) {
        val endpoint = resolvePlexServerEndpoint(session) ?: return@withContext null
        val base = endpoint.baseUrl.trimEnd('/')
        val token = endpoint.accessToken
        if (base.isBlank() || token.isBlank()) return@withContext null
        if (track.id.startsWith("plex:")) {
            val partKey = when {
                track.sourceUri.startsWith("plex-part:") -> track.sourceUri.removePrefix("plex-part:")
                track.sourceUri.startsWith("/") -> track.sourceUri
                else -> ""
            }.trim()
            if (partKey.startsWith("/")) {
                val codec = track.codec.uppercase().ifBlank { "Audio" }
                return@withContext ResolvedStream(
                    uri = "$base$partKey?X-Plex-Token=${enc(token)}",
                    headers = emptyMap(),
                    providerId = "server.plex",
                    providerLabel = buildLabel("Plex", codec, track.bitrateKbps, track.lossless),
                    bitrateKbps = track.bitrateKbps.coerceAtLeast(0),
                    lossless = track.lossless,
                )
            }
        }
        val query = "${TrackMatchScorer.withoutFeatures(track.title)} ${track.displayArtist}".trim()
        if (query.isBlank()) return@withContext null

        val url = "$base/hubs/search?query=${enc(query)}&limit=10&X-Plex-Token=${enc(token)}"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            resp.body?.string().orEmpty()
        }
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return@withContext null
        val hubs = (root["MediaContainer"] as? JsonObject)?.get("Hub") as? JsonArray ?: return@withContext null

        var bestPartUrl: String? = null
        var bestCodec = "Audio"
        var bestBitrate = 0
        var bestLossless = false
        var bestScore = -1.0

        for (hubEl in hubs) {
            val hub = hubEl as? JsonObject ?: continue
            val metas = hub["Metadata"] as? JsonArray ?: continue
            for (metaEl in metas) {
                val meta = metaEl as? JsonObject ?: continue
                if (meta.str("type") != "track") continue
                val title = meta.str("title").orEmpty()
                val artist = meta.str("originalTitle")?.ifBlank { null }
                    ?: meta.str("grandparentTitle").orEmpty()
                val durMs = (meta["duration"] as? JsonPrimitive)?.longOrNull ?: 0L
                val score = TrackMatchScorer.score(
                    targetTitle = track.title,
                    targetArtist = track.artist,
                    targetDurationMs = track.durationMs,
                    candidateTitle = title,
                    candidateArtist = artist,
                    candidateDurationMs = durMs,
                    isOfficialAudio = true,
                ) ?: continue
                val media = (meta["Media"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
                val part = (media["Part"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
                val key = part.str("key")?.takeIf { it.startsWith("/") } ?: continue
                if (score > bestScore) {
                    bestScore = score
                    bestCodec = media.str("audioCodec")?.uppercase()?.ifBlank { "Audio" } ?: "Audio"
                    bestBitrate = (media["bitrate"] as? JsonPrimitive)?.intOrNull ?: 0
                    bestLossless = bestCodec in LOSSLESS_CODECS
                    bestPartUrl = "$base$key?X-Plex-Token=${enc(token)}"
                }
            }
        }
        val finalUrl = bestPartUrl ?: return@withContext null
        ResolvedStream(
            uri = finalUrl,
            headers = emptyMap(),
            providerId = "server.plex",
            providerLabel = buildLabel("Plex", bestCodec, bestBitrate, bestLossless),
            bitrateKbps = bestBitrate.coerceAtLeast(0),
            lossless = bestLossless,
        )
    }

    internal fun resolvePlexServerEndpoint(session: StoredServiceSession): PlexEndpoint? {
        val rawBase = session.serverUrl.trimEnd('/')
        if (rawBase.isBlank() || session.token.isBlank()) return null
        val host = runCatching { URI(rawBase).host.orEmpty().lowercase() }.getOrDefault("")
        if (host != "plex.tv" && host != "app.plex.tv") {
            return PlexEndpoint(baseUrl = rawBase, accessToken = session.token)
        }
        plexEndpointCache.get(session.token)?.let { return it }

        val clientId = session.userId.ifBlank { "spotishit-win" }
        val req = Request.Builder()
            .url("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1")
            .header("Accept", "application/json")
            .header("X-Plex-Token", session.token)
            .header("X-Plex-Client-Identifier", clientId)
            .get()
            .build()
        val body = runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull() ?: return null
        val resolved = parsePlexServerEndpoint(body, fallbackToken = session.token) ?: return null
        plexEndpointCache.put(session.token, resolved)
        return resolved
    }

    internal fun parsePlexServerEndpoint(rawJson: String, fallbackToken: String): PlexEndpoint? {
        val resources = runCatching { json.parseToJsonElement(rawJson) as? JsonArray }.getOrNull() ?: return null
        data class Candidate(
            val ownedRank: Int,
            val connRank: Int,
            val endpoint: PlexEndpoint,
        )
        val candidates = ArrayList<Candidate>()
        for (el in resources) {
            val res = el as? JsonObject ?: continue
            val provides = res.str("provides").orEmpty()
            if (!provides.contains("server", ignoreCase = true)) continue
            val owned = (res["owned"] as? JsonPrimitive)?.booleanOrNull == true
            val accessToken = res.str("accessToken")?.takeIf { it.isNotBlank() } ?: fallbackToken
            val conns = res["connections"] as? JsonArray ?: continue
            for (cEl in conns) {
                val conn = cEl as? JsonObject ?: continue
                val uri = conn.str("uri")?.trimEnd('/')?.takeIf {
                    it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
                } ?: continue
                val relay = (conn["relay"] as? JsonPrimitive)?.booleanOrNull == true
                val local = (conn["local"] as? JsonPrimitive)?.booleanOrNull == true
                val protocol = conn.str("protocol").orEmpty().lowercase()
                val connRank = when {
                    !relay && local -> 4
                    !relay && protocol == "https" -> 3
                    !relay -> 2
                    else -> 1
                }
                candidates += Candidate(
                    ownedRank = if (owned) 1 else 0,
                    connRank = connRank,
                    endpoint = PlexEndpoint(baseUrl = uri, accessToken = accessToken),
                )
            }
        }
        return candidates
            .maxWithOrNull(compareBy<Candidate> { it.ownedRank }.thenBy { it.connRank })
            ?.endpoint
    }

    private fun buildLabel(server: String, codec: String, kbps: Int, lossless: Boolean): String = buildString {
        append(server)
        append(" · ")
        append(codec.ifBlank { "Audio" })
        if (!lossless && kbps > 0) append(" ${kbps}k")
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    companion object {
        private val LOSSLESS_CODECS = setOf("FLAC", "ALAC", "WAV", "AIFF", "APE", "WV", "DSD")
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
