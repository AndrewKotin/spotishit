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
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Desktop Smart Cache with LRU disk-budget eviction and speculative next-track prefetching.
 * Stores streams atomically (write to .tmp then rename) so interrupted downloads never corrupt cache.
 */
class DiskSmartCache(
    private val cacheDir: File,
    limitMb: Int = 1024,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) : SmartCachePort {

    @Volatile
    private var limitBytes: Long = limitMb.coerceAtLeast(64).toLong() * 1024L * 1024L
    private val inflight = ConcurrentHashMap.newKeySet<String>()

    init {
        cacheDir.mkdirs()
    }

    override fun getCachedFile(key: String): File? {
        val f = fileForKey(key)
        if (f.isFile && f.length() > 0L) {
            f.setLastModified(System.currentTimeMillis()) // Touch for LRU
            return f
        }
        return null
    }

    override suspend fun putFromStream(key: String, url: String, headers: Map<String, String>): File? =
        withContext(Dispatchers.IO) {
            getCachedFile(key)?.let { return@withContext it }
            if (!inflight.add(key)) return@withContext null
            val target = fileForKey(key)
            val tmp = File(cacheDir, "${target.name}.tmp")
            try {
                val reqBuilder = Request.Builder().url(url)
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    resp.body.byteStream().use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output, bufferSize = 32_768) }
                    }
                }
                if (tmp.length() > 0L) {
                    if (target.exists()) target.delete()
                    tmp.renameTo(target)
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

    override suspend fun prefetch(track: Track, url: String, headers: Map<String, String>) {
        putFromStream(track.id, url, headers)
    }

    override fun stats(): CacheStats {
        val files = cacheFiles()
        return CacheStats(
            entryCount = files.size,
            usedBytes = files.sumOf { it.length() },
            limitBytes = limitBytes,
        )
    }

    override fun clear() {
        cacheDir.listFiles()?.forEach { it.delete() }
    }

    override fun updateLimitMb(limitMb: Int) {
        limitBytes = limitMb.coerceAtLeast(64).toLong() * 1024L * 1024L
        evictIfNeeded()
    }

    private fun evictIfNeeded() {
        val files = cacheFiles().sortedBy { it.lastModified() }
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= limitBytes) break
            val size = file.length()
            if (file.delete()) total -= size
        }
    }

    private fun cacheFiles(): List<File> =
        cacheDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }.orEmpty()

    private fun fileForKey(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(cacheDir, "$hash.cache")
    }
}
