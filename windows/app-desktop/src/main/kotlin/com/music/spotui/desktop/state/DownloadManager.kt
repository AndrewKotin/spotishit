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

import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.net.DesktopProxyManager
import com.music.spotui.desktop.domain.ports.ResolvedStream
import com.music.spotui.desktop.domain.ports.StreamResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Serializable
data class DownloadedEntry(
    val track: Track,
    val filePath: String,
    val downloadedAtMs: Long,
    val sizeBytes: Long,
)

sealed interface DownloadTaskState {
    data object Queued : DownloadTaskState
    data object Downloading : DownloadTaskState
    data class Completed(val filePath: String) : DownloadTaskState
    data class Failed(val error: String) : DownloadTaskState
}

/**
 * Offline Downloads Manager for Spotishit Desktop.
 * Resolves streams through the configured resolvers (Orpheon -> built-in YouTube),
 * transcodes to high-quality AAC M4A (256 kbps) with embedded metadata & cover art via FFmpeg,
 * and maintains an atomic JSON index under `<appDataDir>/downloads/index.json`.
 */
class DownloadManager(
    private val downloadsDir: File,
    private val scope: CoroutineScope,
    private val ffmpegPathProvider: () -> String,
    private val streamResolverChain: suspend (Track, AudioQualityTier, Set<String>) -> ResolvedStream?,
    private val qualityProvider: () -> AudioQualityTier,
    private val onToast: (String) -> Unit = {},
) {
    private val indexFile = File(downloadsDir, "index.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val lock = Any()
    private val downloadDispatcher = Dispatchers.IO.limitedParallelism(2)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val entriesMap = LinkedHashMap<String, DownloadedEntry>()

    private val _downloadedEntries = MutableStateFlow<List<DownloadedEntry>>(emptyList())
    val downloadedEntries: StateFlow<List<DownloadedEntry>> = _downloadedEntries.asStateFlow()

    private val _taskStates = MutableStateFlow<Map<String, DownloadTaskState>>(emptyMap())
    val taskStates: StateFlow<Map<String, DownloadTaskState>> = _taskStates.asStateFlow()

    init {
        downloadsDir.mkdirs()
        loadIndex()
    }

    fun getOfflineFile(trackId: String): File? = synchronized(lock) {
        val entry = entriesMap[trackId] ?: return null
        val file = File(entry.filePath)
        if (file.isFile && file.length() > 0L) file else null
    }

    fun isDownloaded(trackId: String): Boolean = getOfflineFile(trackId) != null

    fun enqueueDownload(track: Track) {
        if (isDownloaded(track.id)) {
            onToast("'${track.title}' is already downloaded")
            return
        }
        val currentState = _taskStates.value[track.id]
        if (currentState is DownloadTaskState.Queued || currentState is DownloadTaskState.Downloading) return

        updateTaskState(track.id, DownloadTaskState.Queued)
        scope.launch(downloadDispatcher) {
            runDownload(track)
        }
    }

    fun enqueuePlaylistDownload(tracks: List<Track>) {
        val pending = tracks.filterNot { isDownloaded(it.id) }
        if (pending.isEmpty()) {
            onToast("All tracks in this playlist are already downloaded")
            return
        }
        onToast("Queued ${pending.size} track(s) for offline download")
        pending.forEach(::enqueueDownload)
    }

    fun deleteDownload(trackId: String) {
        val removed = synchronized(lock) {
            val entry = entriesMap.remove(trackId) ?: return
            runCatching { File(entry.filePath).delete() }
            saveIndexLocked()
            publishEntriesLocked()
            entry
        }
        _taskStates.value = _taskStates.value - trackId
        onToast("Removed offline copy of '${removed.track.title}'")
    }

    private suspend fun runDownload(track: Track) {
        updateTaskState(track.id, DownloadTaskState.Downloading)
        val baseName = "${sanitizeFileName(track.displayArtist)} - ${sanitizeFileName(track.title)}-${sha1Short(track.id)}"
        val finalFile = File(downloadsDir, "$baseName.m4a")
        val tmpFile = File(downloadsDir, "$baseName.tmp.m4a")
        val failedProviders = LinkedHashSet<String>()
        var coverTmp: File? = null

        try {
            coverTmp = downloadTempArtwork(track.artworkUrl)
            var saved = false
            var attemptedAny = false

            repeat(3) {
                val resolved = runCatching {
                    streamResolverChain(track, qualityProvider(), failedProviders)
                }.getOrNull() ?: return@repeat
                attemptedAny = true

                if (tmpFile.exists()) tmpFile.delete()
                val okWithArt = if (coverTmp != null) {
                    runFfmpegMux(resolved, track, tmpFile, coverTmp)
                } else {
                    false
                }
                val ok = if (okWithArt && tmpFile.isFile && tmpFile.length() > 1024L) {
                    true
                } else {
                    if (tmpFile.exists()) tmpFile.delete()
                    runFfmpegMux(resolved, track, tmpFile, coverFile = null)
                }

                if (ok && tmpFile.isFile && tmpFile.length() > 1024L) {
                    saved = true
                    return@repeat
                }

                tmpFile.delete()
                failedProviders.add(resolved.providerId)
                if (!resolved.providerId.startsWith("builtin.") && !resolved.providerId.startsWith("server.")) {
                    failedProviders.add("extension")
                }
            }

            if (!attemptedAny) {
                val msg = "No stream found for '${track.title}'"
                updateTaskState(track.id, DownloadTaskState.Failed(msg))
                onToast("Download failed: $msg")
                return
            }

            if (!saved || !tmpFile.isFile || tmpFile.length() <= 1024L) {
                tmpFile.delete()
                val msg = "FFmpeg failed to save '${track.title}'"
                updateTaskState(track.id, DownloadTaskState.Failed(msg))
                onToast(msg)
                return
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }

            val entry = DownloadedEntry(
                track = track,
                filePath = finalFile.absolutePath,
                downloadedAtMs = System.currentTimeMillis(),
                sizeBytes = finalFile.length(),
            )
            synchronized(lock) {
                entriesMap[track.id] = entry
                saveIndexLocked()
                publishEntriesLocked()
            }
            updateTaskState(track.id, DownloadTaskState.Completed(finalFile.absolutePath))
            onToast("Downloaded '${track.title}' for offline listening")
        } catch (t: Throwable) {
            tmpFile.delete()
            val msg = t.message ?: "Download error"
            updateTaskState(track.id, DownloadTaskState.Failed(msg))
            onToast("Download failed: $msg")
        } finally {
            runCatching { coverTmp?.delete() }
        }
    }

    private fun runFfmpegMux(
        resolved: ResolvedStream,
        track: Track,
        outputFile: File,
        coverFile: File?,
    ): Boolean {
        val ffmpeg = ffmpegPathProvider().ifBlank { "ffmpeg" }
        val userAgent = resolved.headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
        val otherHeaders = resolved.headers.entries.filterNot { it.key.equals("user-agent", ignoreCase = true) }

        val cmd = buildList {
            add(ffmpeg)
            add("-y")
            add("-hide_banner")
            add("-loglevel")
            add("warning")
            if (resolved.uri.startsWith("http://", true) || resolved.uri.startsWith("https://", true)) {
                add("-reconnect")
                add("1")
                add("-reconnect_streamed")
                add("1")
                add("-reconnect_delay_max")
                add("5")
            }
            if (!userAgent.isNullOrBlank()) {
                add("-user_agent")
                add(userAgent)
            }
            if (otherHeaders.isNotEmpty()) {
                add("-headers")
                add(otherHeaders.joinToString("\r\n") { "${it.key}: ${it.value}" } + "\r\n")
            }
            add("-i")
            add(resolved.uri)
            if (coverFile != null) {
                add("-i")
                add(coverFile.absolutePath)
                add("-map")
                add("0:a:0")
                add("-map")
                add("1:0")
                add("-c:v")
                add("mjpeg")
                add("-disposition:v:0")
                add("attached_pic")
            } else {
                add("-vn")
            }
            add("-c:a")
            add("aac")
            add("-b:a")
            add("256k")
            add("-movflags")
            add("+faststart")
            add("-metadata")
            add("title=${track.title}")
            add("-metadata")
            add("artist=${track.displayArtist}")
            if (track.album.isNotBlank()) {
                add("-metadata")
                add("album=${track.album}")
            }
            add(outputFile.absolutePath)
        }

        val pb = ProcessBuilder(cmd)
            .redirectError(ProcessBuilder.Redirect.PIPE)
        DesktopProxyManager.applyToProcessBuilder(pb, resolved.uri)
        val proc = pb.start()

        val stderr = StringBuilder()
        val drain = Thread({
            runCatching {
                proc.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (stderr.length < 2000) stderr.append(line).append('\n')
                    }
                }
            }
        }, "spotishit-dl-stderr").apply { isDaemon = true; start() }

        val exit = proc.waitFor()
        drain.join(1000)
        if (exit != 0) {
            System.err.println("[Download] FFmpeg exit=$exit: $stderr")
        }
        return exit == 0
    }

    private fun downloadTempArtwork(url: String?): File? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body.bytes()
                if (bytes.isEmpty()) return null
                val tmp = File.createTempFile("spotishit-cover-", ".img", downloadsDir)
                tmp.writeBytes(bytes)
                tmp
            }
        }.getOrNull()
    }

    private fun updateTaskState(trackId: String, state: DownloadTaskState) {
        _taskStates.value = _taskStates.value + (trackId to state)
    }

    private fun loadIndex() {
        synchronized(lock) {
            if (!indexFile.isFile) return
            runCatching {
                val map = json.decodeFromString<Map<String, DownloadedEntry>>(indexFile.readText(Charsets.UTF_8))
                map.forEach { (id, entry) ->
                    if (File(entry.filePath).isFile) {
                        entriesMap[id] = entry
                    }
                }
            }
            publishEntriesLocked()
        }
    }

    private fun saveIndexLocked() {
        runCatching {
            val tmp = File(downloadsDir, "index.json.tmp")
            tmp.writeText(json.encodeToString(entriesMap.toMap()), Charsets.UTF_8)
            if (indexFile.exists()) indexFile.delete()
            tmp.renameTo(indexFile)
        }
    }

    private fun publishEntriesLocked() {
        _downloadedEntries.value = entriesMap.values.sortedByDescending { it.downloadedAtMs }
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("""[<>:"/\\|?*\x00-\x1F]"""), "_").trim().take(48).ifBlank { "track" }

    private fun sha1Short(input: String): String =
        MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
            .take(4).joinToString("") { "%02x".format(it) }
}
