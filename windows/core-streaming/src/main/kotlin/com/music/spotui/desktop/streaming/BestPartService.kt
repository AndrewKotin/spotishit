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
import com.metrolist.innertube.models.YouTubeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Serializable
data class TrackHeatmap(
    val segmentMs: Long,
    val intensity: List<Float>,
    val peakStartMs: Long,
)

@Serializable
private data class CachedHeatEntry(
    val savedAtMs: Long,
    val heatmap: TrackHeatmap? = null,
)

/**
 * Fetches and caches YouTube's "Most Replayed" heatmap curve for a video ID so users can
 * jump straight to the track's most popular moment (chorus/drop).
 */
class BestPartService(
    private val cacheFile: File,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(8, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val cache = ConcurrentHashMap<String, CachedHeatEntry>()

    init {
        loadCache()
    }

    suspend fun getHeatmap(videoId: String): TrackHeatmap? = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext null
        val now = System.currentTimeMillis()
        cache[videoId]?.let { entry ->
            val ttl = if (entry.heatmap != null) MONTH_MS else WEEK_MS
            if (now - entry.savedAtMs in 0 until ttl) return@withContext entry.heatmap
        }

        val fetched = runCatching { fetchNextPayload(videoId) }.getOrNull() ?: return@withContext null
        val parsed = parseHeatmap(fetched)
        cache[videoId] = CachedHeatEntry(savedAtMs = now, heatmap = parsed)
        saveCache()
        parsed
    }

    private fun fetchNextPayload(videoId: String): JsonObject? {
        val web = YouTubeClient.WEB
        val locale = YouTube.locale
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", web.clientName)
                    put("clientVersion", web.clientVersion)
                    put("hl", locale.hl)
                    put("gl", locale.gl)
                }
            }
            put("videoId", videoId)
        }.toString()

        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/next?prettyPrint=false")
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("User-Agent", web.userAgent)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .header("X-YouTube-Client-Name", web.clientId)
            .header("X-YouTube-Client-Version", web.clientVersion)
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val text = resp.body.string()
            return json.parseToJsonElement(text) as? JsonObject
        }
    }

    private fun loadCache() {
        if (!cacheFile.isFile) return
        runCatching {
            val loaded = json.decodeFromString<Map<String, CachedHeatEntry>>(cacheFile.readText(Charsets.UTF_8))
            cache.putAll(loaded)
        }
    }

    private fun saveCache() {
        synchronized(lock) {
            runCatching {
                cacheFile.parentFile?.mkdirs()
                val trimmed = cache.entries
                    .sortedByDescending { it.value.savedAtMs }
                    .take(MAX_ENTRIES)
                    .associate { it.key to it.value }
                val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                tmp.writeText(json.encodeToString(trimmed), Charsets.UTF_8)
                if (cacheFile.exists()) cacheFile.delete()
                tmp.renameTo(cacheFile)
            }
        }
    }

    companion object {
        private const val MAX_ENTRIES = 500
        private const val MONTH_MS = 30L * 24L * 3600L * 1000L
        private const val WEEK_MS = 7L * 24L * 3600L * 1000L

        internal fun parseHeatmap(root: JsonObject): TrackHeatmap? {
            val markers = mutableListOf<Triple<Long, Long, Float>>()
            collectHeatMarkers(root, markers)
            if (markers.size < 5) return null

            val sorted = markers.sortedBy { it.first }
            val segmentMs = sorted.firstNotNullOfOrNull { it.second.takeIf { d -> d > 0L } } ?: return null
            val intensities = sorted.map { it.third.coerceIn(0f, 1f) }
            val margin = (intensities.size * 0.08).toInt().coerceIn(1, intensities.size / 3)
            val searchRange = margin until (intensities.size - margin).coerceAtLeast(margin + 1)
            val peakIdx = searchRange.maxByOrNull { intensities[it] } ?: return null
            val peakStartMs = sorted[peakIdx].first.coerceAtLeast(0L)
            return TrackHeatmap(
                segmentMs = segmentMs,
                intensity = intensities,
                peakStartMs = peakStartMs,
            )
        }

        private fun collectHeatMarkers(
            elem: JsonElement,
            out: MutableList<Triple<Long, Long, Float>>,
        ) {
            when (elem) {
                is JsonObject -> {
                    val marker = elem["heatMarkerRenderer"] as? JsonObject
                    if (marker != null) {
                        val start = marker["timeRangeStartMillis"]?.jsonPrimitive?.longOrNull
                        val dur = marker["markerDurationMillis"]?.jsonPrimitive?.longOrNull
                        val score = marker["heatMarkerIntensityScoreNormalized"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                        if (start != null && dur != null && score != null) {
                            out += Triple(start, dur, score)
                        }
                    } else {
                        for (v in elem.values) collectHeatMarkers(v, out)
                    }
                }
                is JsonArray -> {
                    for (item in elem) collectHeatMarkers(item, out)
                }
                else -> Unit
            }
        }
    }
}
