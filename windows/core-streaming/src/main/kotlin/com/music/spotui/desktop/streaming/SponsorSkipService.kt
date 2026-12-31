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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Serializable
data class SponsorSegment(
    val startMs: Long,
    val endMs: Long,
    val category: String,
)

@Serializable
private data class CachedSponsorEntry(
    val savedAtMs: Long,
    val segments: List<SponsorSegment>,
)

/**
 * Pure JVM SponsorBlock client for Spotify podcast episodes (`service=Spotify`).
 * Uses privacy-preserving 4-char SHA-256 hash prefix lookup and caches answers on disk.
 */
class SponsorSkipService(
    private val cacheFile: File,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val cache = ConcurrentHashMap<String, CachedSponsorEntry>()

    init {
        loadCache()
    }

    suspend fun getSegments(episodeId: String): List<SponsorSegment> = withContext(Dispatchers.IO) {
        if (episodeId.isBlank()) return@withContext emptyList()
        val now = System.currentTimeMillis()
        cache[episodeId]?.let { entry ->
            val ttl = if (entry.segments.isEmpty()) EMPTY_TTL_MS else FOUND_TTL_MS
            if (now - entry.savedAtMs in 0 until ttl) return@withContext entry.segments
        }

        val fetched = runCatching { fetchSegments(episodeId) }.getOrNull() ?: return@withContext emptyList()
        cache[episodeId] = CachedSponsorEntry(now, fetched)
        saveCache()
        fetched
    }

    private fun fetchSegments(episodeId: String): List<SponsorSegment> {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("sponsor.ajay.app")
            .addPathSegments("api/skipSegments")
            .addPathSegment(hashPrefix(episodeId))
            .addQueryParameter("service", "Spotify")
            .addQueryParameter("categories", """["sponsor","selfpromo","intro","outro","interaction"]""")
            .addQueryParameter("actionTypes", """["skip"]""")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("X-CLIENT-NAME", "Spotishit")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) return emptyList()
            if (!resp.isSuccessful) error("SponsorBlock HTTP ${resp.code}")
            return parseSegments(resp.body.string(), episodeId)
        }
    }

    private fun loadCache() {
        if (!cacheFile.isFile) return
        runCatching {
            val loaded = json.decodeFromString<Map<String, CachedSponsorEntry>>(cacheFile.readText(Charsets.UTF_8))
            cache.putAll(loaded)
        }
    }

    private fun saveCache() {
        synchronized(lock) {
            runCatching {
                cacheFile.parentFile?.mkdirs()
                val trimmed = cache.entries
                    .sortedByDescending { it.value.savedAtMs }
                    .take(300)
                    .associate { it.key to it.value }
                val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                tmp.writeText(json.encodeToString(trimmed), Charsets.UTF_8)
                if (cacheFile.exists()) cacheFile.delete()
                tmp.renameTo(cacheFile)
            }
        }
    }

    companion object {
        private const val FOUND_TTL_MS = 72L * 3600L * 1000L
        private const val EMPTY_TTL_MS = 12L * 3600L * 1000L
        private val parserJson = Json { ignoreUnknownKeys = true }

        internal fun hashPrefix(episodeId: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(episodeId.toByteArray(Charsets.UTF_8))
            return digest.take(2).joinToString("") { "%02x".format(it) }
        }

        internal fun parseSegments(rawJson: String, episodeId: String): List<SponsorSegment> = runCatching {
            val arr = parserJson.parseToJsonElement(rawJson).jsonArray
            val out = mutableListOf<SponsorSegment>()
            for (item in arr) {
                val obj = item.jsonObject
                if (obj["videoID"]?.jsonPrimitive?.content != episodeId) continue
                val segs = obj["segments"]?.jsonArray ?: continue
                for (segElem in segs) {
                    val seg = segElem.jsonObject
                    val range = seg["segment"]?.jsonArray ?: continue
                    if (range.size < 2) continue
                    val startSec = range[0].jsonPrimitive.doubleOrNull ?: continue
                    val endSec = range[1].jsonPrimitive.doubleOrNull ?: continue
                    if (endSec <= startSec || startSec < 0.0) continue
                    val category = seg["category"]?.jsonPrimitive?.content.orEmpty().ifBlank { "sponsor" }
                    out += SponsorSegment(
                        startMs = (startSec * 1000.0).toLong(),
                        endMs = (endSec * 1000.0).toLong(),
                        category = category,
                    )
                }
            }
            out.sortedBy { it.startMs }
        }.getOrDefault(emptyList())
    }
}
