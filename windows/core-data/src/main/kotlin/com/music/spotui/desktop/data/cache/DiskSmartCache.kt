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

package com.music.spotui.desktop.data.cache

import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.ports.CacheStats
import com.music.spotui.desktop.domain.ports.SmartCachePort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Desktop Smart Cache with:
 * - In-memory LRU index (zero repeated directory listings or NTFS stat storms)
 * - Stale `.tmp` cleanup on startup
 * - Throttled `setLastModified` touch (at most once per 60 s per entry)
 * - Chunked HTTP `Range` downloading (2 MB chunks) to bypass CDN single-stream throttling
 * - Atomic `.tmp` -> `.cache` commit so interrupted downloads never corrupt cache
 */
class DiskSmartCache(
    private val cacheDir: File,
    limitMb: Int = 1024,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) : SmartCachePort {

    private data class CacheEntry(
        val file: File,
        val sizeBytes: Long,
        @Volatile var lastAccessMs: Long,
        @Volatile var lastDiskTouchMs: Long,
    )

    @Volatile
    private var limitBytes: Long = limitMb.coerceAtLeast(1).toLong() * 1024L * 1024L
    private val index = ConcurrentHashMap<String, CacheEntry>()
    private val inflight = ConcurrentHashMap.newKeySet<String>()

    init {
        cacheDir.mkdirs()
        rebuildIndexAndCleanTmp()
    }

    private fun rebuildIndexAndCleanTmp() {
        index.clear()
        cacheDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            if (file.name.endsWith(".tmp")) {
                runCatching { file.delete() }
            } else if (file.name.endsWith(".cache") && file.length() > 0L) {
                val lm = file.lastModified()
                index[file.name] = CacheEntry(
                    file = file,
                    sizeBytes = file.length(),
                    lastAccessMs = lm,
                    lastDiskTouchMs = lm,
                )
            }
        }
    }

    override fun getCachedFile(key: String): File? {
        val fileName = fileNameForKey(key)
        val entry = index[fileName]
        if (entry != null) {
            if (!entry.file.isFile || entry.file.length() <= 0L) {
                index.remove(fileName)
                return null
            }
            touchEntry(entry)
            return entry.file
        }
        // Fallback if a file was dropped into cacheDir externally (e.g. tests)
        val candidate = File(cacheDir, fileName)
        if (candidate.isFile && candidate.length() > 0L) {
            val now = System.currentTimeMillis()
            val added = CacheEntry(candidate, candidate.length(), now, candidate.lastModified())
            index[fileName] = added
            touchEntry(added)
            return candidate
        }
        return null
    }

    override suspend fun putFromStream(key: String, url: String, headers: Map<String, String>): File? =
        withContext(Dispatchers.IO) {
            getCachedFile(key)?.let { return@withContext it }
            if (!inflight.add(key)) return@withContext null

            val fileName = fileNameForKey(key)
            val target = File(cacheDir, fileName)
            val tmp = File(cacheDir, "$fileName.tmp")
            try {
                val ok = downloadWithRangeChunks(url, headers, tmp)
                val size = tmp.length()
                if (ok && size > 0L) {
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    val now = System.currentTimeMillis()
                    index[fileName] = CacheEntry(
                        file = target,
                        sizeBytes = target.length(),
                        lastAccessMs = now,
                        lastDiskTouchMs = now,
                    )
                    evictIfNeeded()
                    target
                } else {
                    tmp.delete()
                    null
                }
            } catch (_: Throwable) {
                tmp.delete()
                null
            } finally {
                inflight.remove(key)
            }
        }

    /**
     * Downloads [url] to [tmp] in 2 MB HTTP Range chunks when supported (avoids YouTube/googlevideo
     * single-request throttling), transparently falling back to a single streaming GET on `200 OK`.
     */
    private fun downloadWithRangeChunks(
        url: String,
        headers: Map<String, String>,
        tmp: File,
    ): Boolean {
        val firstReq = Request.Builder()
            .url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .header("Range", "bytes=0-${RANGE_CHUNK_BYTES - 1}")
            .build()

        var totalBytes = -1L
        var downloaded = 0L

        FileOutputStream(tmp).buffered(IO_BUFFER_BYTES).use { out ->
            val buf = ByteArray(IO_BUFFER_BYTES)

            httpClient.newCall(firstReq).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val stream = resp.body.byteStream()
                var read = stream.read(buf)
                while (read != -1) {
                    out.write(buf, 0, read)
                    downloaded += read
                    read = stream.read(buf)
                }

                if (resp.code == 200) {
                    // Server ignored Range and sent the full object already
                    out.flush()
                    return downloaded > 0L
                }

                // Parse Content-Range: bytes 0-2097151/12345678
                val contentRange = resp.header("Content-Range")
                totalBytes = parseContentRangeTotal(contentRange) ?: -1L
            }

            if (totalBytes <= 0L || downloaded >= totalBytes) {
                out.flush()
                return downloaded > 0L
            }

            while (downloaded < totalBytes) {
                val end = minOf(downloaded + RANGE_CHUNK_BYTES - 1, totalBytes - 1)
                val chunkReq = Request.Builder()
                    .url(url)
                    .apply { headers.forEach { (k, v) -> header(k, v) } }
                    .header("Range", "bytes=$downloaded-$end")
                    .build()

                var chunkRead = 0L
                httpClient.newCall(chunkReq).execute().use { resp ->
                    if (resp.code != 206 && resp.code != 200) return false
                    val stream = resp.body.byteStream()
                    var read = stream.read(buf)
                    while (read != -1) {
                        out.write(buf, 0, read)
                        chunkRead += read
                        read = stream.read(buf)
                    }
                }
                if (chunkRead <= 0L) return false
                downloaded += chunkRead
            }
            out.flush()
        }
        return downloaded > 0L && (totalBytes <= 0L || downloaded >= totalBytes)
    }

    override suspend fun prefetch(track: Track, url: String, headers: Map<String, String>) {
        putFromStream(track.id, url, headers)
    }

    override fun stats(): CacheStats {
        var count = 0
        var total = 0L
        for (entry in index.values) {
            count++
            total += entry.sizeBytes
        }
        return CacheStats(
            entryCount = count,
            usedBytes = total,
            limitBytes = limitBytes,
        )
    }

    override fun clear() {
        index.clear()
        cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    override fun updateLimitMb(limitMb: Int) {
        limitBytes = limitMb.coerceAtLeast(1).toLong() * 1024L * 1024L
        evictIfNeeded()
    }

    /** Registers a file directly into the index (useful for deterministic LRU unit tests). */
    internal fun registerFileForTest(file: File, lastAccessMs: Long) {
        index[file.name] = CacheEntry(
            file = file,
            sizeBytes = file.length(),
            lastAccessMs = lastAccessMs,
            lastDiskTouchMs = lastAccessMs,
        )
    }

    internal fun evictIfNeeded() {
        var total = 0L
        for (entry in index.values) total += entry.sizeBytes
        if (total <= limitBytes) return

        val sorted = index.entries.sortedBy { it.value.lastAccessMs }
        for ((key, entry) in sorted) {
            if (total <= limitBytes) break
            if (index.remove(key) != null) {
                val size = entry.sizeBytes
                if (entry.file.delete() || !entry.file.exists()) {
                    total -= size
                }
            }
        }
    }

    private fun touchEntry(entry: CacheEntry) {
        val now = System.currentTimeMillis()
        entry.lastAccessMs = now
        if (now - entry.lastDiskTouchMs >= TOUCH_INTERVAL_MS) {
            entry.lastDiskTouchMs = now
            runCatching { entry.file.setLastModified(now) }
        }
    }

    private fun fileNameForKey(key: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "$hash.cache"
    }

    companion object {
        private const val IO_BUFFER_BYTES = 65_536
        private const val RANGE_CHUNK_BYTES = 2L * 1024L * 1024L
        private const val TOUCH_INTERVAL_MS = 60_000L

        internal fun parseContentRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val slash = header.lastIndexOf('/')
            if (slash < 0 || slash >= header.lastIndex) return null
            val totalStr = header.substring(slash + 1).trim()
            return if (totalStr == "*") null else totalStr.toLongOrNull()
        }
    }
}
