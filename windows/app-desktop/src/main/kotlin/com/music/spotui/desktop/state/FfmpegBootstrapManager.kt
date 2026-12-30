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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

sealed interface FfmpegStatus {
    data object Checking : FfmpegStatus
    data class Ready(val path: String, val version: String, val managed: Boolean) : FfmpegStatus
    data object Missing : FfmpegStatus
    data class Downloading(
        val progress: Float,
        val downloadedMb: Float,
        val totalMb: Float,
        val stage: String,
    ) : FfmpegStatus
    data class Error(val message: String) : FfmpegStatus
}

/**
 * Resolves FFmpeg automatically (configured path -> managed `%LOCALAPPDATA%\SpotishitDesktop\bin\ffmpeg.exe` -> PATH)
 * and bootstraps an official Windows x64 `ffmpeg.exe` build on demand so YouTube streaming and offline M4A downloads
 * work out of the box without manual setup.
 */
class FfmpegBootstrapManager(
    appDataDir: File,
    private val scope: CoroutineScope,
    private val onToast: (String) -> Unit = {},
) {
    private val binDir = File(appDataDir, "bin")
    val managedBinary: File = File(binDir, "ffmpeg.exe")

    private val _status = MutableStateFlow<FfmpegStatus>(FfmpegStatus.Checking)
    val status: StateFlow<FfmpegStatus> = _status.asStateFlow()

    private val installing = AtomicBoolean(false)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun resolveExecutable(configuredPath: String): String {
        val trimmed = configuredPath.trim()
        if (trimmed.isNotBlank() && trimmed != "ffmpeg" && File(trimmed).isFile) {
            return trimmed
        }
        if (managedBinary.isFile && managedBinary.length() > MIN_FFMPEG_BYTES) {
            return managedBinary.absolutePath
        }
        return trimmed.ifBlank { "ffmpeg" }
    }

    fun ensureAvailableAsync(configuredPath: String, autoDownload: Boolean = true) {
        scope.launch(Dispatchers.IO) {
            val ok = checkAvailability(configuredPath)
            val isWindows = System.getProperty("os.name", "").contains("Windows", ignoreCase = true)
            if (!ok && autoDownload && isWindows) {
                downloadAndInstallManaged()
            }
        }
    }

    suspend fun checkAvailability(configuredPath: String): Boolean = withContext(Dispatchers.IO) {
        val resolved = resolveExecutable(configuredPath)
        val probeOrder = buildList {
            add(resolved)
            if (resolved != "ffmpeg") add("ffmpeg")
        }
        for (candidate in probeOrder) {
            val version = probeVersion(candidate)
            if (version != null) {
                val managed = File(candidate).canonicalPathEquals(managedBinary)
                _status.value = FfmpegStatus.Ready(candidate, version, managed)
                return@withContext true
            }
        }
        _status.value = FfmpegStatus.Missing
        false
    }

    fun startDownloadAndInstall() {
        scope.launch(Dispatchers.IO) {
            downloadAndInstallManaged()
        }
    }

    suspend fun downloadAndInstallManaged(): Boolean = withContext(Dispatchers.IO) {
        if (!installing.compareAndSet(false, true)) return@withContext false
        binDir.mkdirs()
        val zipTmp = File(binDir, "ffmpeg-download.zip.tmp")
        val exeTmp = File(binDir, "ffmpeg.exe.tmp")
        try {
            var downloaded = false
            var lastErr = "Не удалось скачать FFmpeg"
            for (url in DOWNLOAD_URLS) {
                _status.value = FfmpegStatus.Downloading(0f, 0f, 0f, "Загрузка FFmpeg…")
                val res = downloadFile(url, zipTmp) { pct, doneMb, totalMb ->
                    _status.value = FfmpegStatus.Downloading(pct, doneMb, totalMb, "Загрузка FFmpeg…")
                }
                if (res.isSuccess) {
                    downloaded = true
                    break
                } else {
                    lastErr = res.exceptionOrNull()?.message ?: lastErr
                }
            }
            if (!downloaded) {
                _status.value = FfmpegStatus.Error(lastErr)
                onToast("Ошибка загрузки FFmpeg: $lastErr")
                return@withContext false
            }

            _status.value = FfmpegStatus.Downloading(0.95f, 0f, 0f, "Распаковка ffmpeg.exe…")
            val extracted = extractFfmpegExecutable(zipTmp, exeTmp)
            if (!extracted || !exeTmp.isFile || exeTmp.length() < MIN_FFMPEG_BYTES) {
                val msg = "Не удалось найти ffmpeg.exe в архиве"
                _status.value = FfmpegStatus.Error(msg)
                onToast(msg)
                return@withContext false
            }

            if (managedBinary.exists()) managedBinary.delete()
            if (!exeTmp.renameTo(managedBinary)) {
                exeTmp.copyTo(managedBinary, overwrite = true)
                exeTmp.delete()
            }

            val version = probeVersion(managedBinary.absolutePath)
            if (version != null) {
                _status.value = FfmpegStatus.Ready(managedBinary.absolutePath, version, managed = true)
                onToast("FFmpeg установлен — потоковое аудио и загрузки готовы!")
                true
            } else {
                val msg = "Установленный ffmpeg.exe не отвечает"
                _status.value = FfmpegStatus.Error(msg)
                false
            }
        } catch (t: Throwable) {
            val msg = t.message ?: "Ошибка установки FFmpeg"
            _status.value = FfmpegStatus.Error(msg)
            onToast("Ошибка установки FFmpeg: $msg")
            false
        } finally {
            runCatching { zipTmp.delete() }
            runCatching { exeTmp.delete() }
            installing.set(false)
        }
    }

    private fun downloadFile(
        url: String,
        target: File,
        onProgress: (progress: Float, downloadedMb: Float, totalMb: Float) -> Unit,
    ): Result<Unit> = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SpotishitDesktop/1.1")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body
            val total = body.contentLength()
            val buf = ByteArray(64 * 1024)
            var done = 0L
            var nextReport = 256L * 1024L
            FileOutputStream(target).use { out ->
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        done += read
                        if (done >= nextReport) {
                            nextReport = done + 256L * 1024L
                            val pct = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 0.94f) else 0f
                            val doneMb = done / (1024f * 1024f)
                            val totalMb = if (total > 0L) total / (1024f * 1024f) else 0f
                            onProgress(pct, doneMb, totalMb)
                        }
                    }
                }
            }
        }
    }

    private fun extractFfmpegExecutable(zipFile: File, targetExe: File): Boolean {
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val normalized = entry.name.replace('\\', '/')
                if (!entry.isDirectory && (normalized.equals("ffmpeg.exe", true) || normalized.endsWith("/bin/ffmpeg.exe", true))) {
                    FileOutputStream(targetExe).use { out ->
                        zis.copyTo(out, bufferSize = 64 * 1024)
                    }
                    return true
                }
            }
        }
        return false
    }

    private fun probeVersion(executable: String): String? = runCatching {
        val proc = ProcessBuilder(executable, "-version")
            .redirectErrorStream(true)
            .start()
        val finished = proc.waitFor(4, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return@runCatching null
        }
        if (proc.exitValue() != 0) return@runCatching null
        val firstLine = proc.inputStream.bufferedReader().use { it.readLine() }.orEmpty().trim()
        if (firstLine.contains("ffmpeg", ignoreCase = true)) {
            firstLine.substringBefore(" Copyright").trim().take(48)
        } else {
            null
        }
    }.getOrNull()

    private fun File.canonicalPathEquals(other: File): Boolean =
        runCatching { this.canonicalFile == other.canonicalFile }.getOrDefault(false)

    companion object {
        private const val MIN_FFMPEG_BYTES = 1_000_000L
        private val DOWNLOAD_URLS = listOf(
            "https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip",
            "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip",
        )
    }
}
