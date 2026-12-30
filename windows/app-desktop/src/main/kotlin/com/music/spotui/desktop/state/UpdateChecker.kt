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

package com.music.spotui.desktop.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

const val CURRENT_APP_VERSION = "1.1.0"
const val GITHUB_RELEASES_API = "https://api.github.com/repos/AndrewKotin/spotishit/releases?per_page=10"
const val GITHUB_REPO_URL = "https://github.com/AndrewKotin/spotishit"

sealed interface UpdateCheckState {
    data object Idle : UpdateCheckState
    data object Checking : UpdateCheckState
    data class UpToDate(val currentVersion: String) : UpdateCheckState
    data class UpdateAvailable(
        val currentVersion: String,
        val latestVersion: String,
        val tagName: String,
        val releaseNotes: String,
        val downloadUrl: String,
        val releaseUrl: String,
    ) : UpdateCheckState
    data class Error(val message: String) : UpdateCheckState
}

@Serializable
private data class CachedUpdateCheck(
    val checkedAtMs: Long,
    val tagName: String = "",
    val releaseNotes: String = "",
    val downloadUrl: String = "",
    val releaseUrl: String = "",
)

/**
 * Checks GitHub Releases (`windows-v*` tags) for newer versions of Spotishit Desktop,
 * caching results for 12 hours to stay friendly to GitHub rate limits.
 */
class UpdateChecker(
    appDataDir: File,
    private val scope: CoroutineScope,
    private val currentVersion: String = CURRENT_APP_VERSION,
) {
    private val cacheFile = File(appDataDir, "cache/update-check.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<UpdateCheckState>(UpdateCheckState.Idle)
    val state: StateFlow<UpdateCheckState> = _state.asStateFlow()

    fun checkForUpdatesAsync(force: Boolean = false, initialDelayMs: Long = 0L) {
        scope.launch(Dispatchers.IO) {
            if (initialDelayMs > 0L) delay(initialDelayMs)
            checkForUpdates(force)
        }
    }

    suspend fun checkForUpdates(force: Boolean = false): UpdateCheckState = withContext(Dispatchers.IO) {
        if (!force) {
            loadCached()?.let { cached ->
                val state = stateFromRelease(
                    tagName = cached.tagName,
                    releaseNotes = cached.releaseNotes,
                    downloadUrl = cached.downloadUrl,
                    releaseUrl = cached.releaseUrl,
                )
                _state.value = state
                return@withContext state
            }
        }

        _state.value = UpdateCheckState.Checking
        val result = runCatching {
            val req = Request.Builder()
                .url(GITHUB_RELEASES_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "SpotishitDesktop/$currentVersion")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body.string()
                val releases = json.parseToJsonElement(body).jsonArray
                var bestTag = ""
                var bestNotes = ""
                var bestDownloadUrl = ""
                var bestReleaseUrl = ""

                for (elem in releases) {
                    val obj = elem.jsonObject
                    val draft = obj["draft"]?.jsonPrimitive?.booleanOrNull == true
                    val prerelease = obj["prerelease"]?.jsonPrimitive?.booleanOrNull == true
                    if (draft || prerelease) continue
                    val tag = obj["tag_name"]?.jsonPrimitive?.content.orEmpty()
                    if (!tag.startsWith("windows-v", ignoreCase = true)) continue

                    if (bestTag.isBlank() || compareVersions(tag, bestTag) > 0) {
                        bestTag = tag
                        bestNotes = obj["body"]?.jsonPrimitive?.content.orEmpty().trim()
                        bestReleaseUrl = obj["html_url"]?.jsonPrimitive?.content.orEmpty()
                        val assets = obj["assets"]?.jsonArray.orEmpty()
                        var setupUrl = ""
                        var portableUrl = ""
                        for (assetElem in assets) {
                            val asset = assetElem.jsonObject
                            val name = asset["name"]?.jsonPrimitive?.content.orEmpty()
                            val url = asset["browser_download_url"]?.jsonPrimitive?.content.orEmpty()
                            if (url.isBlank()) continue
                            if (name.contains("Setup", ignoreCase = true) && name.endsWith(".exe", ignoreCase = true)) {
                                setupUrl = url
                            } else if (name.contains("portable", ignoreCase = true) && name.endsWith(".zip", ignoreCase = true)) {
                                portableUrl = url
                            }
                        }
                        bestDownloadUrl = setupUrl.ifBlank { portableUrl }.ifBlank { bestReleaseUrl }
                    }
                }
                CachedUpdateCheck(
                    checkedAtMs = System.currentTimeMillis(),
                    tagName = bestTag,
                    releaseNotes = bestNotes,
                    downloadUrl = bestDownloadUrl,
                    releaseUrl = bestReleaseUrl.ifBlank { "$GITHUB_REPO_URL/releases" },
                )
            }
        }

        val next = result.fold(
            onSuccess = { cached ->
                saveCached(cached)
                stateFromRelease(cached.tagName, cached.releaseNotes, cached.downloadUrl, cached.releaseUrl)
            },
            onFailure = { err ->
                UpdateCheckState.Error(err.message ?: "Не удалось проверить обновления")
            },
        )
        _state.value = next
        next
    }

    private fun stateFromRelease(
        tagName: String,
        releaseNotes: String,
        downloadUrl: String,
        releaseUrl: String,
    ): UpdateCheckState {
        if (tagName.isBlank()) return UpdateCheckState.UpToDate(currentVersion)
        return if (compareVersions(tagName, currentVersion) > 0) {
            UpdateCheckState.UpdateAvailable(
                currentVersion = currentVersion,
                latestVersion = normalizeVersionString(tagName),
                tagName = tagName,
                releaseNotes = releaseNotes,
                downloadUrl = downloadUrl.ifBlank { releaseUrl },
                releaseUrl = releaseUrl.ifBlank { "$GITHUB_REPO_URL/releases" },
            )
        } else {
            UpdateCheckState.UpToDate(currentVersion)
        }
    }

    private fun loadCached(): CachedUpdateCheck? {
        if (!cacheFile.isFile) return null
        return runCatching {
            val cached = json.decodeFromString<CachedUpdateCheck>(cacheFile.readText(Charsets.UTF_8))
            if (System.currentTimeMillis() - cached.checkedAtMs <= CACHE_TTL_MS) cached else null
        }.getOrNull()
    }

    private fun saveCached(cached: CachedUpdateCheck) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(json.encodeToString(cached), Charsets.UTF_8)
        }
    }

    companion object {
        private const val CACHE_TTL_MS = 12L * 60L * 60L * 1000L

        /** Strips prefixes such as `windows-v` or `v` and suffixes such as `-beta.1` for display. */
        fun normalizeVersionString(raw: String): String {
            val stripped = raw.trim()
                .removePrefix("windows-")
                .removePrefix("WINDOWS-")
                .removePrefix("v")
                .removePrefix("V")
            return stripped.substringBefore('-').trim()
        }

        /**
         * Compares two semantic version strings (e.g. `windows-v1.2.0` vs `1.1.0`).
         * Returns `> 0` if `a > b`, `< 0` if `a < b`, `0` if equal.
         */
        fun compareVersions(a: String, b: String): Int {
            val pa = parseParts(a)
            val pb = parseParts(b)
            val maxLen = maxOf(pa.size, pb.size)
            for (i in 0 until maxLen) {
                val va = pa.getOrElse(i) { 0 }
                val vb = pb.getOrElse(i) { 0 }
                if (va != vb) return va.compareTo(vb)
            }
            return 0
        }

        private fun parseParts(raw: String): List<Int> {
            val norm = normalizeVersionString(raw)
            if (norm.isBlank()) return listOf(0)
            return norm.split('.').map { part ->
                part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            }
        }
    }
}
