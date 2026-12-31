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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Open Creative Commons Internet Archive resolver (`https://archive.org`),
 * ported from `starsinc1708/mediadeka`'s `app2/src/acquisition/sources/network/archive_discovery.rs`.
 *
 * Strictly enforces open CC licenses (`CC0 1.0`, `CC BY 3.0/4.0`, `CC BY-SA 3.0/4.0`),
 * excludes `access-restricted-item: true` items and `private` files, and streams public
 * original FLAC/OGG/MP3 recordings directly.
 */
class InternetArchiveStreamResolver(
    private val baseUrl: String = "https://archive.org",
    private val httpClient: OkHttpClient = defaultClient,
) : StreamResolver {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun resolveStream(track: Track, quality: AudioQualityTier): ResolvedStream? =
        withContext(Dispatchers.IO) {
            val base = baseUrl.trimEnd('/')
            val searchUrl = buildSearchUrl(base, track) ?: return@withContext null
            val searchBody = fetchText(searchUrl) ?: return@withContext null
            val ids = parseIdentifiers(searchBody)
            if (ids.isEmpty()) return@withContext null

            val lowData = quality == AudioQualityTier.LOW_128
            for (id in ids) {
                val metaBody = fetchText("$base/metadata/${enc(id)}") ?: continue
                pickAudioStream(metaBody, base, id, track, lowData)?.let { return@withContext it }
            }
            null
        }

    internal fun buildSearchUrl(base: String, track: Track): String? {
        val cleanTitle = TrackMatchScorer.cleanTitle(track.title).replace(NON_ALNUM, " ").trim()
        val cleanArtist = track.artist.split(ARTIST_SEP).firstOrNull().orEmpty().replace(NON_ALNUM, " ").trim()
        if (cleanTitle.isBlank()) return null

        val expr = buildString {
            append("mediatype:audio AND licenseurl:* AND -access-restricted-item:true")
            if (cleanArtist.isNotBlank()) append(""" AND creator:"$cleanArtist"""")
            append(""" AND title:"$cleanTitle"""")
        }
        return "$base/advancedsearch.php?q=${enc(expr)}&fl[]=identifier&rows=8&page=1&output=json"
    }

    internal fun parseIdentifiers(rawJson: String): List<String> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val status = (root["responseHeader"] as? JsonObject)?.get("status") as? JsonPrimitive
        if (status?.contentOrNull != "0") return emptyList()
        val docs = (root["response"] as? JsonObject)?.get("docs") as? JsonArray ?: return emptyList()
        return docs.mapNotNull { (it as? JsonObject)?.str("identifier") }
            .filter { VALID_ID.matches(it) }
            .distinct()
            .take(3)
    }

    internal fun pickAudioStream(
        metadataJson: String,
        base: String,
        identifier: String,
        track: Track,
        lowData: Boolean,
    ): ResolvedStream? {
        val root = runCatching { json.parseToJsonElement(metadataJson).jsonObject }.getOrNull() ?: return null
        val metadata = root["metadata"] as? JsonObject ?: return null
        val files = root["files"] as? JsonArray ?: return null

        if (metadata.str("mediatype")?.equals("audio", true) != true) return null
        if (isRestricted(metadata["access-restricted-item"])) return null

        val licenseUrl = extractLicenseUrl(metadata["licenseurl"]) ?: return null
        val licenseName = parseLicense(licenseUrl) ?: return null

        val itemTitle = extractText(metadata["title"]).orEmpty()
        val itemCreator = extractText(metadata["creator"]).orEmpty()

        var bestFile: String? = null
        var bestFormat = ""
        var bestLossless = false
        var bestScore = -1.0

        for (el in files) {
            val f = el as? JsonObject ?: continue
            if (isRestricted(f["private"])) continue
            val name = f.str("name")?.takeIf { it.isNotBlank() && !it.contains("..") } ?: continue
            val lower = name.lowercase()
            val (extCodec, isLossless, fmtBonus) = when {
                lower.endsWith(".flac") -> Triple("FLAC", true, if (lowData) -0.10 else 0.16)
                lower.endsWith(".ogg") || lower.endsWith(".opus") -> Triple("OGG", false, if (lowData) 0.14 else 0.08)
                lower.endsWith(".mp3") -> Triple("MP3", false, if (lowData) 0.12 else 0.05)
                lower.endsWith(".m4a") -> Triple("AAC", false, 0.04)
                else -> continue
            }
            val fileTitle = f.str("title").orEmpty().ifBlank {
                name.substringAfterLast('/').substringBeforeLast('.')
            }
            val fileArtist = f.str("creator").orEmpty().ifBlank { itemCreator }
            val durMs = ((f.str("length")?.toDoubleOrNull() ?: 0.0) * 1000.0).toLong()

            val titleScore = TrackMatchScorer.score(
                targetTitle = track.title,
                targetArtist = track.artist,
                targetDurationMs = track.durationMs,
                candidateTitle = fileTitle.ifBlank { itemTitle },
                candidateArtist = fileArtist,
                candidateDurationMs = durMs,
                isOfficialAudio = true,
            ) ?: TrackMatchScorer.score(
                targetTitle = track.title,
                targetArtist = track.artist,
                targetDurationMs = track.durationMs,
                candidateTitle = itemTitle,
                candidateArtist = itemCreator,
                candidateDurationMs = durMs,
                isOfficialAudio = false,
            ) ?: continue

            val total = titleScore + fmtBonus
            if (total > bestScore) {
                bestScore = total
                bestFile = name
                bestFormat = extCodec
                bestLossless = isLossless
            }
        }

        val winner = bestFile ?: return null
        val encodedPath = winner.split('/').joinToString("/") { seg -> enc(seg).replace("+", "%20") }
        return ResolvedStream(
            uri = "$base/download/${enc(identifier)}/$encodedPath",
            headers = mapOf("User-Agent" to "SpotishitDesktop/1.4"),
            providerId = "builtin.archive",
            providerLabel = "Archive.org · $bestFormat ($licenseName)",
            bitrateKbps = if (bestLossless) 900 else 192,
            lossless = bestLossless,
        )
    }

    private fun fetchText(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "SpotishitDesktop/1.4")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    private fun isRestricted(el: JsonElement?): Boolean = when (el) {
        null, JsonNull -> false
        is JsonPrimitive -> when {
            el.isString -> el.content != "false" && el.content != "0"
            else -> el.booleanOrNull ?: true
        }
        else -> true
    }

    private fun extractLicenseUrl(el: JsonElement?): String? = when (el) {
        is JsonPrimitive -> el.contentOrNull
        is JsonArray -> (el.firstOrNull() as? JsonPrimitive)?.contentOrNull
        else -> null
    }

    private fun extractText(el: JsonElement?): String? = when (el) {
        is JsonPrimitive -> el.contentOrNull
        is JsonArray -> el.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(" ")
        else -> null
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    companion object {
        private val VALID_ID = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,99}$")
        private val NON_ALNUM = Regex("[^\\p{L}\\p{N}\\s]+")
        private val ARTIST_SEP = Regex(",|&| feat\\.? | ft\\.? | with ", RegexOption.IGNORE_CASE)

        /** Exact open-license whitelist from `mediadeka/archive_discovery.rs`. */
        internal fun parseLicense(raw: String): String? {
            val trimmed = raw.trim()
            val canonical = when {
                trimmed.startsWith("https://creativecommons.org/") -> trimmed.removePrefix("https://creativecommons.org/")
                trimmed.startsWith("http://creativecommons.org/") -> trimmed.removePrefix("http://creativecommons.org/")
                else -> return null
            }.trimEnd('/')
            return when (canonical) {
                "publicdomain/zero/1.0" -> "CC0 1.0"
                "licenses/by/3.0" -> "CC BY 3.0"
                "licenses/by/4.0" -> "CC BY 4.0"
                "licenses/by-sa/3.0" -> "CC BY-SA 3.0"
                "licenses/by-sa/4.0" -> "CC BY-SA 4.0"
                else -> null
            }
        }

        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
