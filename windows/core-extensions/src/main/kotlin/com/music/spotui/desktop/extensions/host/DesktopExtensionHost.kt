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

package com.music.spotui.desktop.extensions.host

import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.ports.ExtensionLyricsProvider
import com.music.spotui.desktop.domain.ports.ResolvedStream
import com.music.spotui.desktop.domain.ports.StreamResolver
import com.music.spotui.desktop.extensions.orpheon.InstalledOrpheonExtension
import com.music.spotui.desktop.extensions.orpheon.OrpheonEngine
import com.music.spotui.desktop.extensions.orpheon.OrpheonManifest
import com.music.spotui.desktop.extensions.orpheon.OrpheonUrlInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * Desktop Extension Host managing installed Orpheon JS extensions:
 * - Installs from `.zip` archives or local directories (with Zip Slip path-traversal protection)
 * - Maintains user enablement, priority ordering, and per-extension settings
 * - Dispatches `audio-source`, `lyrics`, and `search` hooks across enabled extensions with fallback
 */
class DesktopExtensionHost(
    private val extensionsRoot: File,
    private val dataRoot: File,
    private val onToast: (String) -> Unit = {},
) : StreamResolver, ExtensionLyricsProvider, Closeable {

    @Serializable
    private data class HostState(
        val enabled: Map<String, Boolean> = emptyMap(),
        val priority: Map<String, Int> = emptyMap(),
        val settings: Map<String, Map<String, String>> = emptyMap(),
    )

    private val urlInstaller = OrpheonUrlInstaller()
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val stateFile = File(dataRoot, "extensions-host.json")
    private val lock = Any()

    private var hostState: HostState = loadHostState()
    private val engines = ConcurrentHashMap<String, OrpheonEngine>()

    private val _extensions = MutableStateFlow<List<InstalledOrpheonExtension>>(emptyList())
    val extensions: StateFlow<List<InstalledOrpheonExtension>> = _extensions.asStateFlow()

    init {
        extensionsRoot.mkdirs()
        dataRoot.mkdirs()
        reload()
    }

    fun reload() {
        synchronized(lock) {
            val discovered = mutableListOf<InstalledOrpheonExtension>()
            val dirs = extensionsRoot.listFiles()?.filter { it.isDirectory }.orEmpty()
            val activeIds = mutableSetOf<String>()

            for (dir in dirs) {
                val manifestFile = File(dir, "manifest.json")
                if (!manifestFile.isFile) continue
                val manifest = OrpheonManifest.parse(manifestFile.readText(Charsets.UTF_8)) ?: continue
                activeIds += manifest.id

                val enabled = hostState.enabled[manifest.id] ?: true
                val prio = hostState.priority[manifest.id] ?: 100

                val engine = if (enabled) {
                    engines.computeIfAbsent(manifest.id) {
                        OrpheonEngine(
                            manifest = manifest,
                            directory = dir,
                            dataDir = File(dataRoot, "orpheon-storage"),
                            settingsProvider = { key -> hostState.settings[manifest.id]?.get(key) },
                            onNotify = onToast,
                        ).also { it.ensureLoaded() }
                    }
                } else {
                    engines.remove(manifest.id)?.close()
                    null
                }

                discovered += InstalledOrpheonExtension(
                    manifest = manifest,
                    directory = dir,
                    enabled = enabled,
                    priority = prio,
                    loadError = engine?.loadError,
                )
            }

            // Clean up engines whose directories were removed
            engines.keys.filter { it !in activeIds }.forEach { id ->
                engines.remove(id)?.close()
            }

            _extensions.value = discovered.sortedByDescending { it.priority }
        }
    }

    /** Downloads and installs an Orpheon extension from a GitHub / GitLab / Codeberg / direct `.zip` URL. */
    suspend fun installFromUrl(address: String): Result<OrpheonManifest> = withContext(Dispatchers.IO) {
        val tmpZip = File(dataRoot, "download-${System.nanoTime()}.zip")
        try {
            urlInstaller.downloadPackage(address, tmpZip)
            installFromFile(tmpZip)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { tmpZip.delete() }
        }
    }

    /** Installs an Orpheon extension from a `.zip` package or unzipped folder containing `manifest.json`. */
    fun installFromFile(source: File): Result<OrpheonManifest> = runCatching {
        val staging = File(dataRoot, "staging-${System.nanoTime()}").apply { mkdirs() }
        try {
            if (source.isDirectory) {
                source.copyRecursively(staging, overwrite = true)
            } else {
                extractZipSafely(source, staging)
            }
            val manifestFile = findManifestFile(staging)
                ?: error("Archive does not contain a valid manifest.json")
            val pkgRoot = manifestFile.parentFile
            val manifest = OrpheonManifest.parse(manifestFile.readText(Charsets.UTF_8))
                ?: error("Malformed manifest.json")

            val dest = File(extensionsRoot, manifest.id)
            synchronized(lock) {
                engines.remove(manifest.id)?.close()
                if (dest.exists()) dest.deleteRecursively()
                pkgRoot.copyRecursively(dest, overwrite = true)
            }
            reload()
            manifest
        } finally {
            staging.deleteRecursively()
        }
    }

    fun setEnabled(extensionId: String, enabled: Boolean) {
        synchronized(lock) {
            hostState = hostState.copy(enabled = hostState.enabled + (extensionId to enabled))
            saveHostState()
            if (!enabled) engines.remove(extensionId)?.close()
        }
        reload()
    }

    fun setSetting(extensionId: String, key: String, value: String) {
        synchronized(lock) {
            val current = hostState.settings[extensionId].orEmpty()
            hostState = hostState.copy(settings = hostState.settings + (extensionId to (current + (key to value))))
            saveHostState()
            engines[extensionId]?.emit("setting", mapOf("key" to key, "value" to value))
        }
    }

    fun getSetting(extensionId: String, key: String): String =
        hostState.settings[extensionId]?.get(key).orEmpty()

    fun remove(extensionId: String) {
        synchronized(lock) {
            engines.remove(extensionId)?.close()
            File(extensionsRoot, extensionId).deleteRecursively()
        }
        reload()
    }

    fun logsFor(extensionId: String): List<String> = engines[extensionId]?.recentLogs().orEmpty()

    /** Dispatches audio stream resolution across enabled `audio.source` and `download.source` extensions in priority order. */
    override suspend fun resolveStream(track: Track, quality: AudioQualityTier): ResolvedStream? =
        withContext(Dispatchers.IO) {
            val candidates = _extensions.value.filter {
                it.enabled && (it.manifest.hasAction("audio.source") || it.manifest.hasAction("download.source"))
            }
            val trackPayload = trackToPayload(track, quality)

            for (ext in candidates) {
                val engine = engines[ext.manifest.id] ?: continue
                val hookName = when {
                    engine.hasHook("audio-source") -> "audio-source"
                    engine.hasHook("download-source") -> "download-source"
                    else -> continue
                }
                val rawResult = engine.callHook(hookName, trackPayload, timeoutMs = 6_000L)
                val result = extractStreamCandidate(rawResult) ?: continue
                val url = result["url"]?.toString()?.takeIf { it.isNotBlank() } ?: continue
                val rawHeaders = result["headers"] as? Map<*, *>
                val headers = rawHeaders?.entries
                    ?.mapNotNull { (k, v) -> if (k != null && v != null) k.toString() to v.toString() else null }
                    ?.toMap().orEmpty()

                return@withContext ResolvedStream(
                    uri = url,
                    headers = headers,
                    providerId = "orpheon.${ext.manifest.id}",
                    providerLabel = ext.manifest.name,
                    mimeType = result["mimeType"]?.toString(),
                    bitrateKbps = (result["bitrate"] as? Number)?.toInt() ?: 0,
                    lossless = (result["lossless"] as? Boolean) == true,
                )
            }
            null
        }

    private fun extractStreamCandidate(raw: Any?): Map<*, *>? = when (raw) {
        is Map<*, *> -> {
            if (!raw["url"]?.toString().isNullOrBlank()) {
                raw
            } else {
                (raw["files"] as? List<*>)
                    ?.firstNotNullOfOrNull { item ->
                        (item as? Map<*, *>)?.takeIf { !it["url"]?.toString().isNullOrBlank() }
                    }
            }
        }
        is List<*> -> raw.firstNotNullOfOrNull { item ->
            (item as? Map<*, *>)?.takeIf { !it["url"]?.toString().isNullOrBlank() }
        }
        else -> null
    }

    /** Dispatches lyrics queries across enabled `lyrics.provide` extensions in priority order. */
    override suspend fun fetchLyrics(track: Track): Pair<String, String>? = withContext(Dispatchers.IO) {
        val candidates = _extensions.value.filter { it.enabled && it.manifest.hasAction("lyrics.provide") }
        val payload = trackToPayload(track, AudioQualityTier.HIGH_320)

        for (ext in candidates) {
            val engine = engines[ext.manifest.id] ?: continue
            if (!engine.hasHook("lyrics")) continue
            val result = engine.callHook("lyrics", payload, timeoutMs = 4_500L)
            val content = when (result) {
                is String -> result
                is Map<*, *> -> result["lyrics"]?.toString() ?: result["syncedLyrics"]?.toString() ?: result["ttml"]?.toString()
                else -> null
            }?.takeIf { it.isNotBlank() } ?: continue
            return@withContext content to ext.manifest.name
        }
        null
    }

    /** Broadcasts track/playback changes to listening Orpheon extensions. */
    fun notifyTrackChanged(track: Track) {
        val payload = trackToPayload(track, AudioQualityTier.LOSSLESS)
        engines.values.forEach { it.emit("track", payload) }
    }

    private fun trackToPayload(track: Track, quality: AudioQualityTier): Map<String, Any?> = mapOf(
        "id" to track.id,
        "title" to track.title,
        "artist" to track.artist,
        "artists" to listOf(track.artist),
        "album" to track.album,
        "durationMs" to track.durationMs,
        "duration" to (track.durationMs / 1000L),
        "isrc" to track.isrc,
        "spotifyTrackId" to track.spotifyTrackId,
        "spotifyId" to track.spotifyTrackId,
        "quality" to quality.wireValue,
        "tier" to quality.wireValue,
    )

    private fun extractZipSafely(zipFile: File, destDir: File) {
        val canonicalDest = destDir.canonicalPath + File.separator
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destDir, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalDest)) {
                    throw SecurityException("Blocked Zip Slip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { zis.copyTo(it) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun findManifestFile(root: File): File? {
        File(root, "manifest.json").takeIf { it.isFile }?.let { return it }
        return root.listFiles()
            ?.firstOrNull { it.isDirectory && File(it, "manifest.json").isFile }
            ?.let { File(it, "manifest.json") }
    }

    private fun loadHostState(): HostState {
        if (!stateFile.isFile) return HostState()
        return runCatching { json.decodeFromString<HostState>(stateFile.readText(Charsets.UTF_8)) }
            .getOrDefault(HostState())
    }

    private fun saveHostState() {
        runCatching {
            stateFile.parentFile?.mkdirs()
            stateFile.writeText(json.encodeToString(hostState), Charsets.UTF_8)
        }
    }

    override fun close() {
        synchronized(lock) {
            engines.values.forEach { runCatching { it.close() } }
            engines.clear()
        }
    }
}
