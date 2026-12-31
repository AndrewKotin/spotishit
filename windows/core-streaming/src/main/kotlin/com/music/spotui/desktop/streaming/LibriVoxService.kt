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

import com.metrolist.spotify.HtmlEntities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

@Serializable
data class LibriVoxAuthor(
    val first: String,
    val surname: String,
) {
    val name: String get() = listOf(first, surname).filter { it.isNotBlank() }.joinToString(" ")
}

@Serializable
data class LibriVoxChapter(
    val number: Int,
    val title: String,
    val url: String,
    val durationMs: Long,
    val readers: List<String> = emptyList(),
)

@Serializable
data class LibriVoxBook(
    val id: String,
    val title: String,
    val authors: List<LibriVoxAuthor>,
    val description: String,
    val language: String,
    val totalSeconds: Long,
    val archiveUrl: String,
    val pageUrl: String,
    val chapters: List<LibriVoxChapter> = emptyList(),
) {
    val archiveItem: String
        get() = LibriVoxService.archiveItem(archiveUrl)
            .ifBlank { chapters.firstNotNullOfOrNull { LibriVoxService.archiveItem(it.url).ifBlank { null } }.orEmpty() }

    val coverUrl: String
        get() = archiveItem.takeIf { it.isNotBlank() }?.let { "https://archive.org/services/img/$it" }.orEmpty()

    val authorLine: String get() = authors.joinToString(", ") { it.name }.ifBlank { "LibriVox" }
}

/**
 * Pure JVM client for the free public-domain LibriVox audiobook catalog.
 * No account or API key required.
 */
class LibriVoxService(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun getFeaturedBooks(): Result<List<LibriVoxBook>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$API?limit=24&format=json&fields=" + encode(SUMMARY_FIELDS)
            get(url)?.let(::parseBooks).orEmpty()
        }
    }

    suspend fun searchTitle(titlePrefix: String): Result<List<LibriVoxBook>> = withContext(Dispatchers.IO) {
        val clean = titlePrefix.trim()
        if (clean.isEmpty()) return@withContext Result.success(emptyList())
        runCatching {
            val url = "$API?title=" + encode("^$clean") + "&limit=40&format=json&fields=" + encode(SUMMARY_FIELDS)
            get(url)?.let(::parseBooks).orEmpty()
        }
    }

    suspend fun searchAuthor(surname: String): Result<List<LibriVoxBook>> = withContext(Dispatchers.IO) {
        val clean = surname.trim()
        if (clean.isEmpty()) return@withContext Result.success(emptyList())
        runCatching {
            val url = "$API?author=" + encode(clean) + "&limit=40&format=json&fields=" + encode(SUMMARY_FIELDS)
            get(url)?.let(::parseBooks).orEmpty()
        }
    }

    suspend fun getBookDetails(id: String): Result<LibriVoxBook?> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$API?id=" + encode(id) + "&format=json&extended=1"
            get(url)?.let { parseBooks(it).firstOrNull() }
        }
    }

    private fun get(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SpotishitDesktop/1.1 audiobook player")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null
            if (!resp.isSuccessful) error("LibriVox HTTP ${resp.code}")
            return resp.body.string()
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    companion object {
        private const val API = "https://librivox.org/api/feed/audiobooks/"
        private const val SUMMARY_FIELDS = "{id,title,description,language,totaltimesecs,authors,url_iarchive,url_zip_file,url_librivox}"
        private val parserJson = Json { ignoreUnknownKeys = true }

        internal fun parseBooks(rawJson: String): List<LibriVoxBook> = runCatching {
            val root = parserJson.parseToJsonElement(rawJson).jsonObject
            val books = root["books"] as? JsonArray ?: return emptyList()
            books.mapNotNull { (it as? JsonObject)?.let(::parseBook) }
        }.getOrDefault(emptyList())

        private fun parseBook(obj: JsonObject): LibriVoxBook? {
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return null
            val title = obj.str("title")?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val authors = (obj["authors"] as? JsonArray).orEmpty().mapNotNull { elem ->
                val a = elem as? JsonObject ?: return@mapNotNull null
                LibriVoxAuthor(a.str("first_name").orEmpty().trim(), a.str("last_name").orEmpty().trim())
            }
            val rawChapters = (obj["sections"] as? JsonArray).orEmpty().mapNotNull { elem ->
                val sec = elem as? JsonObject ?: return@mapNotNull null
                val url = secureUrl(sec.str("listen_url").orEmpty())
                if (url.isBlank()) return@mapNotNull null
                val readers = (sec["readers"] as? JsonArray).orEmpty().mapNotNull { r ->
                    (r as? JsonObject)?.str("display_name")?.trim()?.takeIf { it.isNotBlank() }
                }
                LibriVoxChapter(
                    number = sec.str("section_number")?.toIntOrNull() ?: 0,
                    title = sec.str("title").orEmpty().trim(),
                    url = url,
                    durationMs = (sec.str("playtime")?.toLongOrNull() ?: 0L) * 1000L,
                    readers = readers,
                )
            }.sortedBy { it.number }

            val chapters = if (rawChapters.mapTo(HashSet()) { it.number }.size == rawChapters.size) {
                rawChapters
            } else {
                rawChapters.mapIndexed { idx, ch -> ch.copy(number = idx + 1) }
            }

            val iarchive = secureUrl(obj.str("url_iarchive").orEmpty()).takeIf { archiveItem(it).isNotBlank() }
                ?: archiveItem(obj.str("url_zip_file").orEmpty()).takeIf { it.isNotBlank() }?.let { "https://archive.org/details/$it" }
                .orEmpty()

            return LibriVoxBook(
                id = id,
                title = title,
                authors = authors,
                description = plainText(obj.str("description").orEmpty()),
                language = obj.str("language").orEmpty().trim(),
                totalSeconds = obj["totaltimesecs"]?.jsonPrimitive?.longOrNull ?: 0L,
                archiveUrl = iarchive,
                pageUrl = secureUrl(obj.str("url_librivox").orEmpty()),
                chapters = chapters,
            )
        }

        internal fun archiveItem(url: String): String {
            val path = url.trim().substringAfter("archive.org/", "")
            for (prefix in listOf("details/", "download/", "compress/")) {
                if (path.startsWith(prefix)) {
                    return path.removePrefix(prefix).substringBefore('/').substringBefore('?').trim()
                }
            }
            return ""
        }

        internal fun secureUrl(url: String): String {
            val trimmed = url.trim()
            if (trimmed.isBlank() || trimmed == "null") return ""
            return trimmed.replaceFirst(Regex("^http://"), "https://")
                .replaceFirst("https://www.archive.org/", "https://archive.org/")
        }

        private fun plainText(html: String): String =
            HtmlEntities.decode(html.replace(Regex("(?i)<br\\s*/?>|</p>"), "\n").replace(Regex("<[^>]+>"), ""))
                .replace(Regex("[ \t]+"), " ")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()

        private fun JsonObject.str(key: String): String? =
            runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()?.takeUnless { it == "null" }
    }
}
