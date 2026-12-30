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

package com.music.spotui.desktop.extensions.orpheon

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Downloads Orpheon extension `.zip` packages from GitHub, GitLab (including nested groups),
 * Codeberg repositories, or direct HTTPS `.zip` URLs (mirrors Android's `OrpheonInstaller.kt`).
 */
class OrpheonUrlInstaller(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun downloadPackage(address: String, targetZip: File): File = withContext(Dispatchers.IO) {
        val trimmed = address.trim()
        require(trimmed.isNotBlank()) { "Введите URL расширения или репозитория" }
        targetZip.parentFile?.mkdirs()

        val github = parseGithub(trimmed)
        val gitlab = if (github == null) parseGitLab(trimmed) else null
        val codeberg = if (github == null && gitlab == null) parseCodeberg(trimmed) else null

        when {
            github != null -> {
                val (owner, repo) = github
                val releaseUrl = runCatching { latestGithubReleaseUrl(owner, repo) }.getOrNull()
                if (releaseUrl != null) {
                    downloadToFile(releaseUrl, targetZip)
                } else {
                    val ok = listOf("main", "master").any { branch ->
                        downloadIfOk("https://github.com/$owner/$repo/archive/refs/heads/$branch.zip", targetZip)
                    }
                    require(ok) { "Не найден релиз или архив ветки main/master для $owner/$repo" }
                }
            }
            gitlab != null -> {
                val (groupPath, repo) = gitlab
                val ok = listOf("main", "master").any { branch ->
                    downloadIfOk("https://gitlab.com/$groupPath/$repo/-/archive/$branch/$repo-$branch.zip", targetZip)
                }
                require(ok) { "Не найден архив GitLab для $groupPath/$repo" }
            }
            codeberg != null -> {
                val (owner, repo) = codeberg
                val ok = listOf("main", "master").any { branch ->
                    downloadIfOk("https://codeberg.org/$owner/$repo/archive/$branch.zip", targetZip)
                }
                require(ok) { "Не найден архив Codeberg для $owner/$repo" }
            }
            else -> {
                val url = if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
                    trimmed
                } else {
                    "https://$trimmed"
                }
                downloadToFile(url, targetZip)
            }
        }
        targetZip
    }

    private fun latestGithubReleaseUrl(owner: String, repo: String): String? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val obj = json.parseToJsonElement(resp.body.string()).jsonObject
            val assets = obj["assets"] as? JsonArray
            if (assets != null) {
                for (el in assets) {
                    val asset = el as? JsonObject ?: continue
                    val name = asset["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (!name.endsWith(".zip", ignoreCase = true)) continue
                    val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull
                    if (!url.isNullOrBlank()) return url
                }
            }
            return obj["zipball_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }
    }

    private fun downloadIfOk(url: String, target: File): Boolean = runCatching {
        downloadToFile(url, target)
        true
    }.getOrDefault(false)

    private fun downloadToFile(url: String, target: File) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            require(resp.isSuccessful) { "Сервер вернул HTTP ${resp.code}" }
            val contentLength = resp.body.contentLength()
            if (contentLength > MAX_PACKAGE_BYTES) {
                throw IllegalArgumentException("Архив превышает лимит 20 МБ")
            }
            target.outputStream().use { out ->
                resp.body.byteStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_PACKAGE_BYTES) {
                            throw IllegalArgumentException("Архив превышает лимит 20 МБ")
                        }
                        out.write(buffer, 0, read)
                    }
                }
            }
            require(target.length() > 0L) { "Скачан пустой файл" }
        }
    }

    companion object {
        private const val USER_AGENT = "Spotishit-Desktop/1.0"
        private const val MAX_PACKAGE_BYTES = 20L * 1024L * 1024L
        private val GITHUB_REGEX = Regex("""github\.com/([^/\s]+)/([^/#?\s]+)""", RegexOption.IGNORE_CASE)
        private val GITLAB_REGEX = Regex("""gitlab\.com/([^#?\s]+)""", RegexOption.IGNORE_CASE)
        private val CODEBERG_REGEX = Regex("""codeberg\.org/([^/\s]+)/([^/#?\s]+)""", RegexOption.IGNORE_CASE)

        internal fun parseGithub(address: String): Pair<String, String>? {
            val m = GITHUB_REGEX.find(address) ?: return null
            val owner = m.groupValues[1].trim()
            val repo = m.groupValues[2].trim().removeSuffix(".git")
            return if (owner.isNotBlank() && repo.isNotBlank()) owner to repo else null
        }

        internal fun parseGitLab(address: String): Pair<String, String>? {
            val m = GITLAB_REGEX.find(address) ?: return null
            val path = m.groupValues[1].substringBefore("/-/").trim('/').removeSuffix(".git")
            val parts = path.split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            return parts.dropLast(1).joinToString("/") to parts.last()
        }

        internal fun parseCodeberg(address: String): Pair<String, String>? {
            val m = CODEBERG_REGEX.find(address) ?: return null
            val owner = m.groupValues[1].trim()
            val repo = m.groupValues[2].trim().removeSuffix(".git")
            return if (owner.isNotBlank() && repo.isNotBlank()) owner to repo else null
        }
    }
}
