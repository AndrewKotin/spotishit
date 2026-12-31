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
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.domain.ports.ResolvedStream
import kotlinx.coroutines.Dispatchers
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
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Official Yandex Music API resolver & liked-tracks fetcher backed by the user's
 * connected OAuth token or session cookie from [StreamingServicesManager].
 */
class YandexMusicStreamResolver(
    private val apiBaseUrl: String = "https://api.music.yandex.net",
    private val httpClient: OkHttpClient = defaultClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun resolveStream(
        track: Track,
        quality: AudioQualityTier,
        session: StoredServiceSession?,
    ): ResolvedStream? = withContext(Dispatchers.IO) {
        if (session == null || (session.token.isBlank() && session.cookieHeader.isBlank())) return@withContext null
        val base = apiBaseUrl.trimEnd('/')

        val ymId = if (track.id.startsWith("ym:")) {
            track.id.removePrefix("ym:").trim().takeIf { it.isNotBlank() }
        } else {
            val query = "${TrackMatchScorer.withoutFeatures(track.title)} ${track.displayArtist}".trim()
            if (query.isBlank()) return@withContext null
            val searchBody = fetchText(
                url = "$base/search?type=track&page=0&text=${enc(query)}",
                session = session,
            ) ?: return@withContext null
            parseSearchBestTrackId(searchBody, track)
        } ?: return@withContext null

        val dlInfoBody = fetchText(
            url = "$base/tracks/${enc(ymId)}/download-info",
            session = session,
        ) ?: return@withContext null
        val entry = pickDownloadInfo(dlInfoBody, lowData = quality == AudioQualityTier.LOW_128) ?: return@withContext null
        val xmlBody = fetchText(entry.downloadInfoUrl, session = session, accept = "application/xml,text/xml,*/*")
            ?: return@withContext null
        val signedUrl = buildSignedDownloadUrl(xmlBody, entry.codec) ?: return@withContext null
        val isLossless = entry.codec.equals("flac", ignoreCase = true)
        val label = buildString {
            append("Яндекс Музыка · ")
            append(entry.codec.uppercase())
            if (!isLossless && entry.bitrateKbps > 0) append(" ${entry.bitrateKbps}k")
        }
        ResolvedStream(
            uri = signedUrl,
            headers = emptyMap(),
            providerId = "builtin.yandex",
            providerLabel = label,
            bitrateKbps = entry.bitrateKbps,
            lossless = isLossless,
        )
    }

    suspend fun fetchLikedTracks(
        session: StoredServiceSession,
        limit: Int = 100,
    ): List<Track> = withContext(Dispatchers.IO) {
        if (session.token.isBlank() && session.cookieHeader.isBlank()) return@withContext emptyList()
        val base = apiBaseUrl.trimEnd('/')
        val uid = session.userId.ifBlank {
            val statusBody = fetchText("$base/account/status", session) ?: return@withContext emptyList()
            val root = runCatching { json.parseToJsonElement(statusBody).jsonObject }.getOrNull() ?: return@withContext emptyList()
            val account = (root["result"] as? JsonObject)?.get("account") as? JsonObject
            account?.str("uid").orEmpty()
        }
        if (uid.isBlank()) return@withContext emptyList()

        val likesBody = fetchText("$base/users/${enc(uid)}/likes/tracks", session) ?: return@withContext emptyList()
        val ids = parseLikedTrackIds(likesBody, limit)
        if (ids.isEmpty()) return@withContext emptyList()

        val form = FormBody.Builder().add("track-ids", ids.joinToString(",")).build()
        val reqBuilder = Request.Builder()
            .url("$base/tracks")
            .header("Accept", "application/json")
            .header("User-Agent", "SpotishitDesktop/1.4")
            .post(form)
        applyAuth(reqBuilder, session)
        val tracksBody = runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull() ?: return@withContext emptyList()
        parseTracksResponse(tracksBody)
    }

    internal data class DownloadInfoEntry(
        val codec: String,
        val bitrateKbps: Int,
        val downloadInfoUrl: String,
    )

    internal fun parseSearchBestTrackId(rawJson: String, target: Track): String? {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val results = (((root["result"] as? JsonObject)?.get("tracks") as? JsonObject)?.get("results") as? JsonArray)
            ?: return null

        var bestId: String? = null
        var bestScore = -1.0
        for (el in results) {
            val obj = el as? JsonObject ?: continue
            val available = (obj["available"] as? JsonPrimitive)?.booleanOrNull ?: true
            if (!available) continue
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: continue
            val title = obj.str("title").orEmpty()
            val artists = (obj["artists"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.str("name") }
                ?.joinToString(" ")
                .orEmpty()
            val durMs = (obj["durationMs"] as? JsonPrimitive)?.longOrNull ?: 0L
            val score = TrackMatchScorer.score(
                targetTitle = target.title,
                targetArtist = target.artist,
                targetDurationMs = target.durationMs,
                candidateTitle = title,
                candidateArtist = artists,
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

    internal fun pickDownloadInfo(rawJson: String, lowData: Boolean): DownloadInfoEntry? {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val list = root["result"] as? JsonArray ?: return null
        val entries = list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val url = obj.str("downloadInfoUrl")?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: return@mapNotNull null
            val codec = obj.str("codec")?.lowercase()?.ifBlank { "mp3" } ?: "mp3"
            val bitrate = (obj["bitrateInKbps"] as? JsonPrimitive)?.intOrNull ?: 0
            val direct = (obj["direct"] as? JsonPrimitive)?.booleanOrNull ?: true
            if (!direct && list.size > 1) return@mapNotNull null
            DownloadInfoEntry(codec = codec, bitrateKbps = bitrate, downloadInfoUrl = url)
        }
        if (entries.isEmpty()) return null
        return if (lowData) {
            entries.filter { it.bitrateKbps in 1..192 }.maxByOrNull { it.bitrateKbps }
                ?: entries.minByOrNull { it.bitrateKbps }
        } else {
            entries.maxWithOrNull(
                compareBy<DownloadInfoEntry> { it.codec == "flac" }
                    .thenBy { it.bitrateKbps }
                    .thenBy { it.codec == "aac" || it.codec == "mp3" },
            )
        }
    }

    internal fun parseLikedTrackIds(rawJson: String, limit: Int): List<String> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val tracks = ((root["result"] as? JsonObject)?.get("library") as? JsonObject)?.get("tracks") as? JsonArray
            ?: return emptyList()
        return tracks.mapNotNull { (it as? JsonObject)?.str("id")?.takeIf(String::isNotBlank) }
            .distinct()
            .take(limit)
    }

    internal fun parseTracksResponse(rawJson: String): List<Track> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val arr = root["result"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = obj.str("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artists = (obj["artists"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.str("name") }
                ?.joinToString(", ")
                .orEmpty()
                .ifBlank { "Неизвестный исполнитель" }
            val albumObj = (obj["albums"] as? JsonArray)?.firstOrNull() as? JsonObject
            val albumTitle = albumObj?.str("title").orEmpty()
            val year = (albumObj?.get("year") as? JsonPrimitive)?.intOrNull ?: 0
            val coverUri = (albumObj?.str("coverUri") ?: obj.str("coverUri"))
                ?.takeIf { it.isNotBlank() }
                ?.let { raw ->
                    val normalized = raw.replace("%%", "400x400")
                    if (normalized.startsWith("http", true)) normalized else "https://$normalized"
                }
            val durMs = (obj["durationMs"] as? JsonPrimitive)?.longOrNull ?: 0L
            Track(
                id = "ym:$id",
                title = title,
                artist = artists,
                album = albumTitle,
                durationMs = durMs,
                year = year,
                sourceType = TrackSourceType.STREAM,
                sourceUri = "",
                artworkUrl = coverUri,
                providerLabel = "Яндекс Музыка",
            )
        }
    }

    private fun fetchText(
        url: String,
        session: StoredServiceSession,
        accept: String = "application/json",
    ): String? = runCatching {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("User-Agent", "SpotishitDesktop/1.4")
            .get()
        applyAuth(builder, session)
        httpClient.newCall(builder.build()).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    private fun applyAuth(builder: Request.Builder, session: StoredServiceSession) {
        if (session.token.isNotBlank()) {
            builder.header("Authorization", "OAuth ${session.token.trim()}")
        } else if (session.cookieHeader.isNotBlank()) {
            builder.header("Cookie", session.cookieHeader.trim())
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    companion object {
        internal const val SIGN_SALT = "XGRlBW9FXlekgbPrRHuSiA"

        private val XML_HOST = Regex("""<host>([^<]+)</host>""")
        private val XML_PATH = Regex("""<path>([^<]+)</path>""")
        private val XML_TS = Regex("""<ts>([^<]+)</ts>""")
        private val XML_S = Regex("""<s>([^<]+)</s>""")

        /** Builds a signed direct download URL from Yandex Music `download-info` XML. */
        internal fun buildSignedDownloadUrl(xml: String, codec: String = "mp3"): String? {
            val host = XML_HOST.find(xml)?.groupValues?.get(1)?.trim().orEmpty()
            val pathRaw = XML_PATH.find(xml)?.groupValues?.get(1)?.trim().orEmpty()
            val ts = XML_TS.find(xml)?.groupValues?.get(1)?.trim().orEmpty()
            val s = XML_S.find(xml)?.groupValues?.get(1)?.trim().orEmpty()
            if (host.isBlank() || pathRaw.isBlank() || ts.isBlank() || s.isBlank()) return null

            val path = if (pathRaw.startsWith("/")) pathRaw else "/$pathRaw"
            val signInput = SIGN_SALT + path.removePrefix("/") + s
            val sign = MessageDigest.getInstance("MD5")
                .digest(signInput.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val safeCodec = codec.lowercase().ifBlank { "mp3" }
            return "https://$host/get-$safeCodec/$sign/$ts$path"
        }

        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
