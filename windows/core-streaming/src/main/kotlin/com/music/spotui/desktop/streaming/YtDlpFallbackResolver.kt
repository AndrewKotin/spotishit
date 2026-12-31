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
import com.music.spotui.desktop.domain.net.DesktopProxyManager
import com.music.spotui.desktop.domain.ports.ResolvedStream
import com.music.spotui.desktop.domain.ports.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Optional last-resort stream resolver backed by a local `yt-dlp` binary
 * (checked in `<appDataDir>/bin/yt-dlp.exe` and `PATH`). Propagates the Windows
 * system proxy via `DesktopProxyManager`.
 */
class YtDlpFallbackResolver(
    private val managedBinDir: File? = null,
) : StreamResolver {

    fun resolveExecutable(): File? {
        val names = if (isWindows()) listOf("yt-dlp.exe", "yt-dlp") else listOf("yt-dlp")
        managedBinDir?.let { dir ->
            for (name in names) {
                val f = File(dir, name)
                if (f.isFile && f.length() > 0L) return f
            }
        }
        val pathEnv = System.getenv("PATH").orEmpty()
        for (dirStr in pathEnv.split(File.pathSeparator)) {
            if (dirStr.isBlank()) continue
            val dir = File(dirStr)
            for (name in names) {
                val f = File(dir, name)
                if (f.isFile && f.length() > 0L) return f
            }
        }
        return null
    }

    fun isAvailable(): Boolean = resolveExecutable() != null

    override suspend fun resolveStream(track: Track, quality: AudioQualityTier): ResolvedStream? =
        withContext(Dispatchers.IO) {
            val exe = resolveExecutable() ?: return@withContext null
            val query = "${TrackMatchScorer.withoutFeatures(track.title)} ${track.displayArtist}".trim()
            if (query.isBlank()) return@withContext null

            val format = if (quality == AudioQualityTier.LOW_128) {
                "bestaudio[abr<=128]/bestaudio/best"
            } else {
                "bestaudio/best"
            }

            val pb = ProcessBuilder(
                exe.absolutePath,
                "--no-playlist",
                "--no-warnings",
                "--socket-timeout", "10",
                "-f", format,
                "-g",
                "ytsearch1:$query",
            )
            DesktopProxyManager.applyToProcessBuilder(pb, "https://www.youtube.com")
            pb.redirectError(ProcessBuilder.Redirect.DISCARD)

            val url = runCatching {
                val proc = pb.start()
                val outBuf = StringBuilder()
                val reader = Thread({
                    runCatching {
                        proc.inputStream.bufferedReader(Charsets.UTF_8).use { br ->
                            val text = br.readText()
                            synchronized(outBuf) { outBuf.append(text) }
                        }
                    }
                }, "spotishit-ytdlp-stdout").apply {
                    isDaemon = true
                    start()
                }
                val deadlineMs = System.currentTimeMillis() + 15_000L
                var finished = false
                try {
                    while (currentCoroutineContext().isActive) {
                        if (proc.waitFor(200, TimeUnit.MILLISECONDS)) {
                            finished = true
                            break
                        }
                        if (System.currentTimeMillis() >= deadlineMs) {
                            break
                        }
                    }
                } finally {
                    if (proc.isAlive) {
                        proc.destroyForcibly()
                    }
                }
                if (!finished) return@runCatching null
                reader.join(1_000L)
                if (proc.exitValue() != 0) return@runCatching null
                val out = synchronized(outBuf) { outBuf.toString() }
                out.lineSequence().map { it.trim() }.firstOrNull {
                    it.startsWith("https://", true) || it.startsWith("http://", true)
                }
            }.onFailure { if (it is CancellationException) throw it }.getOrNull() ?: return@withContext null

            ResolvedStream(
                uri = url,
                headers = mapOf("User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"),
                providerId = "builtin.ytdlp",
                providerLabel = "yt-dlp · Audio",
                lossless = false,
            )
        }

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)
}
