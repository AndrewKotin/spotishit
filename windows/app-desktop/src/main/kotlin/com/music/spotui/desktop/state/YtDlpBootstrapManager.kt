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

import com.music.spotui.desktop.streaming.YtDlpFallbackResolver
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

sealed interface YtDlpStatus {
    data object Checking : YtDlpStatus
    data class Ready(val path: String, val version: String, val managed: Boolean) : YtDlpStatus
    data object Missing : YtDlpStatus
    data class Downloading(
        val progress: Float,
        val downloadedMb: Float,
        val totalMb: Float,
    ) : YtDlpStatus
    data class Error(val message: String) : YtDlpStatus
}

/**
 * Checks for an existing `yt-dlp` binary (`<appDataDir>/bin/yt-dlp.exe` or `PATH`) and
 * offers one-click installation from the official GitHub Releases asset.
 */
class YtDlpBootstrapManager(
    appDataDir: File,
    private val scope: CoroutineScope,
    private val resolver: YtDlpFallbackResolver,
    private val onToast: (String) -> Unit = {},
) {
    private val binDir = File(appDataDir, "bin")
    val managedBinary: File = File(binDir, "yt-dlp.exe")

    private val _status = MutableStateFlow<YtDlpStatus>(YtDlpStatus.Checking)
    val status: StateFlow<YtDlpStatus> = _status.asStateFlow()

    private val installing = AtomicBoolean(false)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun checkAvailabilityAsync() {
        scope.launch(Dispatchers.IO) { checkAvailability() }
    }

    suspend fun checkAvailability(): Boolean = withContext(Dispatchers.IO) {
        val exe = resolver.resolveExecutable()
        if (exe == null) {
            _status.value = YtDlpStatus.Missing
            return@withContext false
        }
        val version = probeVersion(exe.absolutePath)
        if (version != null) {
            val managed = runCatching { exe.canonicalFile == managedBinary.canonicalFile }.getOrDefault(false)
            _status.value = YtDlpStatus.Ready(exe.absolutePath, version, managed)
            true
        } else {
            _status.value = YtDlpStatus.Missing
            false
        }
    }

    fun startDownloadAndInstall() {
        scope.launch(Dispatchers.IO) { downloadAndInstallManaged() }
    }

    suspend fun downloadAndInstallManaged(): Boolean = withContext(Dispatchers.IO) {
        if (!installing.compareAndSet(false, true)) return@withContext false
        binDir.mkdirs()
        val exeTmp = File(binDir, "yt-dlp.exe.tmp")
        try {
            _status.value = YtDlpStatus.Downloading(0f, 0f, 0f)
            val req = Request.Builder()
                .url(DOWNLOAD_URL)
                .header("User-Agent", "SpotishitDesktop/1.4")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body
                val total = body.contentLength()
                val buf = ByteArray(64 * 1024)
                var done = 0L
                var nextReport = 256L * 1024L
                FileOutputStream(exeTmp).use { out ->
                    body.byteStream().use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            done += read
                            if (done >= nextReport) {
                                nextReport = done + 256L * 1024L
                                val pct = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 0.99f) else 0f
                                val doneMb = done / (1024f * 1024f)
                                val totalMb = if (total > 0L) total / (1024f * 1024f) else 0f
                                _status.value = YtDlpStatus.Downloading(pct, doneMb, totalMb)
                            }
                        }
                    }
                }
            }

            if (!exeTmp.isFile || exeTmp.length() < MIN_BYTES) {
                error("Загруженный файл yt-dlp.exe повреждён")
            }
            if (managedBinary.exists()) managedBinary.delete()
            if (!exeTmp.renameTo(managedBinary)) {
                exeTmp.copyTo(managedBinary, overwrite = true)
                exeTmp.delete()
            }

            val version = probeVersion(managedBinary.absolutePath)
            if (version != null) {
                _status.value = YtDlpStatus.Ready(managedBinary.absolutePath, version, managed = true)
                onToast("yt-dlp установлен — резервный источник готов!")
                true
            } else {
                _status.value = YtDlpStatus.Error("Установленный yt-dlp.exe не отвечает")
                false
            }
        } catch (t: Throwable) {
            val msg = t.message ?: "Ошибка загрузки yt-dlp"
            _status.value = YtDlpStatus.Error(msg)
            onToast("Ошибка загрузки yt-dlp: $msg")
            false
        } finally {
            runCatching { exeTmp.delete() }
            installing.set(false)
        }
    }

    fun deleteManagedBinary() {
        runCatching { managedBinary.delete() }
        checkAvailabilityAsync()
        onToast("yt-dlp удалён")
    }

    private fun probeVersion(executable: String): String? = runCatching {
        val proc = ProcessBuilder(executable, "--version")
            .redirectErrorStream(true)
            .start()
        val finished = proc.waitFor(4, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return@runCatching null
        }
        if (proc.exitValue() != 0) return@runCatching null
        proc.inputStream.bufferedReader().use { it.readLine() }?.trim()?.takeIf { it.isNotBlank() }?.take(32)
    }.getOrNull()

    companion object {
        private const val MIN_BYTES = 1_000_000L
        private const val DOWNLOAD_URL = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe"
    }
}
