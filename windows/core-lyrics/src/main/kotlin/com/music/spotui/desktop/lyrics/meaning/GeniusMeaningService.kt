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

package com.music.spotui.desktop.lyrics.meaning

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Serializable
data class GeniusHit(
    val id: Long,
    val title: String,
    val artist: String,
    val url: String,
    val artUrl: String = "",
)

@Serializable
data class GeniusNote(
    val fragment: String,
    val body: String,
    val accepted: Boolean = false,
    val verified: Boolean = false,
    val votes: Int = 0,
)

@Serializable
data class SongMeaning(
    val hit: GeniusHit,
    val about: String,
    val notes: List<GeniusNote>,
    val url: String,
)

sealed interface MeaningResult {
    data class Found(val meaning: SongMeaning) : MeaningResult
    data object NotFound : MeaningResult
    data class Failed(val reason: String) : MeaningResult
}

@Serializable
private data class CachedMeaningEntry(
    val savedAtMs: Long,
    val meaning: SongMeaning,
)

/**
 * Pure JVM Genius song-meaning & line-annotation client backed by Genius's public web API.
 * No API key required. Results are cached in memory and on disk for 24 hours.
 */
class GeniusMeaningService(
    private val cacheDir: File,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val memCache = ConcurrentHashMap<String, SongMeaning>()

    init {
        cacheDir.mkdirs()
    }

    suspend fun lookup(title: String, artist: String): MeaningResult = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return@withContext MeaningResult.NotFound
        val cacheKey = "${artist.lowercase().trim()}|${cleanTitle.lowercase()}"

        memCache[cacheKey]?.let { return@withContext MeaningResult.Found(it) }
        loadDiskCache(cacheKey)?.let {
            memCache[cacheKey] = it
            return@withContext MeaningResult.Found(it)
        }

        val queries = buildList {
            val leadArtist = artist.split(ARTIST_SEP).firstOrNull()?.trim().orEmpty()
            val strippedTitle = cleanTitle.replace(BRACKETS, " ").replace(Regex("\\s+"), " ").trim()
            if (leadArtist.isNotBlank()) add("$strippedTitle $leadArtist")
            add(strippedTitle)
            if (artist.isNotBlank() && artist != leadArtist) add("$cleanTitle $artist")
        }.distinct()

        var bestHit: GeniusHit? = null
        var lastError: String? = null
        for (q in queries) {
            val body = runCatching {
                httpGet("$BASE/search/multi?q=" + URLEncoder.encode(q, "UTF-8"))
            }.onFailure { err ->
                lastError = err.message ?: "Ошибка сети"
            }.getOrNull() ?: continue

            val hits = parseSearch(body)
            bestHit = pickBestHit(hits, cleanTitle, artist)
            if (bestHit != null) break
        }

        val hit = bestHit ?: return@withContext lastError?.let { MeaningResult.Failed(it) } ?: MeaningResult.NotFound

        runCatching {
            val songBody = httpGet("$BASE/songs/${hit.id}?text_format=plain")
            val about = parseAbout(songBody)
            val notes = mutableListOf<GeniusNote>()
            for (page in 1..2) {
                val refBody = httpGet("$BASE/referents?song_id=${hit.id}&text_format=plain&per_page=50&page=$page")
                val (pageNotes, hasMore) = parseReferents(refBody)
                notes += pageNotes
                if (!hasMore || notes.size >= 100) break
            }
            SongMeaning(hit = hit, about = about, notes = notes.take(100), url = hit.url).also { meaning ->
                memCache[cacheKey] = meaning
                saveDiskCache(cacheKey, meaning)
            }
        }.fold(
            onSuccess = { MeaningResult.Found(it) },
            onFailure = { MeaningResult.Failed(it.message ?: "Ошибка загрузки аннотаций") },
        )
    }

    private fun httpGet(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Spotishit")
            .header("Accept", "application/json")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Genius ответил HTTP ${resp.code}")
            return resp.body.string()
        }
    }

    private fun loadDiskCache(key: String): SongMeaning? {
        val file = File(cacheDir, "${sha1(key)}.json")
        if (!file.isFile) return null
        return runCatching {
            val entry = json.decodeFromString<CachedMeaningEntry>(file.readText(Charsets.UTF_8))
            if (System.currentTimeMillis() - entry.savedAtMs <= CACHE_TTL_MS) entry.meaning else null
        }.getOrNull()
    }

    private fun saveDiskCache(key: String, meaning: SongMeaning) {
        runCatching {
            cacheDir.mkdirs()
            val file = File(cacheDir, "${sha1(key)}.json")
            file.writeText(
                json.encodeToString(CachedMeaningEntry(System.currentTimeMillis(), meaning)),
                Charsets.UTF_8,
            )
        }
    }

    private fun sha1(input: String): String =
        MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val BASE = "https://genius.com/api"
        private const val CACHE_TTL_MS = 24L * 60L * 60L * 1000L
        private val ARTIST_SEP = Regex(",|&| feat\\.? | ft\\.? ", RegexOption.IGNORE_CASE)
        private val BRACKETS = Regex("\\([^)]*\\)|\\[[^]]*]")
        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
        private val parserJson = Json { ignoreUnknownKeys = true }

        internal fun parseSearch(body: String): List<GeniusHit> = runCatching {
            val sections = parserJson.parseToJsonElement(body).jsonObject["response"]
                ?.jsonObject?.get("sections")?.jsonArray ?: return emptyList()
            val out = mutableListOf<GeniusHit>()
            for (secElem in sections) {
                val sec = secElem.jsonObject
                if (sec["type"]?.jsonPrimitive?.content != "song") continue
                val hits = sec["hits"]?.jsonArray ?: continue
                for (hitElem in hits) {
                    val result = hitElem.jsonObject["result"]?.jsonObject ?: continue
                    val id = result["id"]?.jsonPrimitive?.longOrNull ?: continue
                    if (id <= 0L) continue
                    val artist = result["artist_names"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                        ?: result["primary_artist"]?.jsonObject?.get("name")?.jsonPrimitive?.content.orEmpty()
                    out += GeniusHit(
                        id = id,
                        title = result["title"]?.jsonPrimitive?.content.orEmpty(),
                        artist = artist,
                        url = result["url"]?.jsonPrimitive?.content.orEmpty(),
                        artUrl = result["song_art_image_thumbnail_url"]?.jsonPrimitive?.content.orEmpty(),
                    )
                }
            }
            out
        }.getOrDefault(emptyList())

        internal fun parseAbout(body: String): String = runCatching {
            val text = parserJson.parseToJsonElement(body).jsonObject["response"]
                ?.jsonObject?.get("song")?.jsonObject?.get("description")
                ?.jsonObject?.get("plain")?.jsonPrimitive?.content.orEmpty().trim()
            if (text == "?" || text.isBlank()) "" else text
        }.getOrDefault("")

        internal fun parseReferents(body: String): Pair<List<GeniusNote>, Boolean> = runCatching {
            val response = parserJson.parseToJsonElement(body).jsonObject["response"]?.jsonObject
                ?: return emptyList<GeniusNote>() to false
            val referents = response["referents"]?.jsonArray ?: return emptyList<GeniusNote>() to false
            val out = mutableListOf<GeniusNote>()
            for (refElem in referents) {
                val ref = refElem.jsonObject
                if (ref["is_description"]?.jsonPrimitive?.booleanOrNull == true) continue
                val fragment = ref["fragment"]?.jsonPrimitive?.content.orEmpty()
                    .lines().joinToString("\n") { it.trim() }.trim()
                val ann = ref["annotations"]?.jsonArray?.firstOrNull()?.jsonObject ?: continue
                val state = ann["state"]?.jsonPrimitive?.content.orEmpty()
                if (state == "rejected" || ann["deleted"]?.jsonPrimitive?.booleanOrNull == true) continue
                val text = ann["body"]?.jsonObject?.get("plain")?.jsonPrimitive?.content.orEmpty().trim()
                if (fragment.isEmpty() || text.isEmpty() || text == "?") continue
                val classification = ref["classification"]?.jsonPrimitive?.content.orEmpty()
                out += GeniusNote(
                    fragment = fragment,
                    body = text,
                    accepted = classification == "accepted" || state == "accepted",
                    verified = ann["verified"]?.jsonPrimitive?.booleanOrNull == true || classification == "verified",
                    votes = ann["votes_total"]?.jsonPrimitive?.intOrNull ?: 0,
                )
            }
            val nextPage = (response["next_page"] as? JsonObject)?.let { 0 }
                ?: response["next_page"]?.jsonPrimitive?.intOrNull ?: 0
            val hasMore = nextPage > 0 || referents.size >= 50
            out to hasMore
        }.getOrDefault(emptyList<GeniusNote>() to false)

        private fun pickBestHit(hits: List<GeniusHit>, title: String, artist: String): GeniusHit? {
            if (hits.isEmpty()) return null
            val targetTitle = tokenize(title.replace(BRACKETS, " "))
            val targetArtist = tokenize(artist)
            if (targetTitle.isEmpty()) return hits.firstOrNull()

            return hits.mapNotNull { h ->
                val ht = tokenize(h.title.replace(BRACKETS, " "))
                val ha = tokenize(h.artist)
                val tScore = ht.intersect(targetTitle).size.toDouble() / targetTitle.size.coerceAtLeast(1)
                val aScore = if (targetArtist.isEmpty()) 0.5 else {
                    ha.intersect(targetArtist).size.toDouble() / targetArtist.size.coerceAtLeast(1)
                }
                val total = tScore * 0.6 + aScore * 0.4
                if (tScore >= 0.4) h to total else null
            }.maxByOrNull { it.second }?.first
        }

        private fun tokenize(text: String): Set<String> =
            text.lowercase().split(NON_WORD).filter { it.isNotBlank() }.toSet()
    }
}
