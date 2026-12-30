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

package com.music.spotui.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Three-color ambient palette extracted from cover art (primary moody glow, secondary shadow
 * complement, and vibrant highlight accent) for adaptive Now Playing & lyrics backdrops.
 */
data class ArtworkPalette(
    val primary: Color,
    val secondary: Color,
    val accent: Color,
) {
    companion object {
        val Default = ArtworkPalette(
            primary = Color(0xFF31244E),
            secondary = Color(0xFF142B2C),
            accent = Color(0xFF1ED760),
        )
    }
}

/**
 * Byte-budgeted in-memory LRU + LRU-pruned disk-cached artwork loader backed by Skia's native decoder
 * (supports JPEG, PNG, WebP, GIF from both local paths and HTTPS URLs).
 *
 * Optimizations:
 * - 48 MB RAM budget (evicts eldest bitmaps based on actual RGBA byte size, not unbounded entry count)
 * - In-flight download coalescing (shared `CompletableDeferred` per URL)
 * - Synchronous [getMemoryCached] fast path for flicker-free scrolling
 * - Unified palette/color extraction (single pixel pass)
 * - 150 MB disk cache pruning with Settings stats/clear support
 */
object DesktopArtworkLoader {
    private const val MAX_MEM_BYTES = 48L * 1024L * 1024L
    private const val MAX_DISK_BYTES = 150L * 1024L * 1024L
    private const val MAX_PALETTE_ENTRIES = 128

    @Volatile
    var diskCacheDir: File = File(
        System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home", "."),
        "SpotishitDesktop/cache/artwork",
    ).apply { mkdirs() }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private data class CachedBitmap(val bitmap: ImageBitmap, val bytes: Long)

    private val memLock = Any()
    private var currentMemBytes = 0L
    private val memoryCache = LinkedHashMap<String, CachedBitmap>(64, 0.75f, true)

    private val paletteCache: MutableMap<String, ArtworkPalette> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ArtworkPalette>(MAX_PALETTE_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArtworkPalette>?): Boolean =
                size > MAX_PALETTE_ENTRIES
        }
    )

    private val inflightDownloads = ConcurrentHashMap<String, CompletableDeferred<ByteArray?>>()

    private fun keyFor(localPath: String?, remoteUrl: String?): String? = when {
        !localPath.isNullOrBlank() -> "file:$localPath"
        !remoteUrl.isNullOrBlank() -> "url:$remoteUrl"
        else -> null
    }

    /** Fast non-blocking RAM cache hit used by Compose to prevent flicker during list scrolling. */
    fun getMemoryCached(localPath: String?, remoteUrl: String?): ImageBitmap? {
        val key = keyFor(localPath, remoteUrl) ?: return null
        return synchronized(memLock) { memoryCache[key]?.bitmap }
    }

    private fun putMemoryCached(key: String, bitmap: ImageBitmap) {
        val estBytes = (bitmap.width.toLong() * bitmap.height.toLong() * 4L).coerceAtLeast(1024L)
        if (estBytes > MAX_MEM_BYTES / 2L) return
        synchronized(memLock) {
            memoryCache.remove(key)?.let { currentMemBytes -= it.bytes }
            memoryCache[key] = CachedBitmap(bitmap, estBytes)
            currentMemBytes += estBytes
            val it = memoryCache.entries.iterator()
            while (currentMemBytes > MAX_MEM_BYTES && it.hasNext()) {
                val eldest = it.next()
                currentMemBytes -= eldest.value.bytes
                it.remove()
            }
        }
    }

    suspend fun extractDominantColor(localPath: String?, remoteUrl: String?): Color? =
        extractPalette(localPath, remoteUrl)?.primary

    suspend fun extractPalette(localPath: String?, remoteUrl: String?): ArtworkPalette? {
        val key = keyFor(localPath, remoteUrl) ?: return null
        paletteCache[key]?.let { return it }

        val bitmap = load(localPath, remoteUrl) ?: return null
        return withContext(Dispatchers.Default) {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return@withContext null

            val bucketCount = 12
            val rSums = DoubleArray(bucketCount)
            val gSums = DoubleArray(bucketCount)
            val bSums = DoubleArray(bucketCount)
            val weights = DoubleArray(bucketCount)
            var fallbackR = 0.0
            var fallbackG = 0.0
            var fallbackB = 0.0
            var fallbackCount = 0

            val stepX = max(1, w / 28)
            val stepY = max(1, h / 28)
            val row = IntArray(w)
            val hsv = FloatArray(3)

            var y = 0
            while (y < h) {
                val ok = runCatching {
                    bitmap.readPixels(row, startX = 0, startY = y, width = w, height = 1, bufferOffset = 0, stride = w)
                }.isSuccess
                if (!ok) return@withContext null

                var x = 0
                while (x < w) {
                    val argb = row[x]
                    val a = (argb ushr 24) and 0xFF
                    if (a >= 128) {
                        val r = (argb ushr 16) and 0xFF
                        val g = (argb ushr 8) and 0xFF
                        val b = argb and 0xFF
                        fallbackR += r / 255.0
                        fallbackG += g / 255.0
                        fallbackB += b / 255.0
                        fallbackCount++

                        java.awt.Color.RGBtoHSB(r, g, b, hsv)
                        val sat = hsv[1]
                        val valB = hsv[2]
                        if (valB in 0.14f..0.95f && sat > 0.15f) {
                            val bucket = ((hsv[0] * bucketCount).toInt()).coerceIn(0, bucketCount - 1)
                            val weight = (sat * sat * 2.6 + 0.15) * (1.0 - abs(valB - 0.55) * 0.65)
                            rSums[bucket] += (r / 255.0) * weight
                            gSums[bucket] += (g / 255.0) * weight
                            bSums[bucket] += (b / 255.0) * weight
                            weights[bucket] += weight
                        }
                    }
                    x += stepX
                }
                y += stepY
            }

            fun bucketRgb(idx: Int): Triple<Float, Float, Float> = Triple(
                (rSums[idx] / weights[idx]).toFloat(),
                (gSums[idx] / weights[idx]).toFloat(),
                (bSums[idx] / weights[idx]).toFloat(),
            )

            fun tune(r: Float, g: Float, b: Float, sMax: Float, sMin: Float, vMin: Float, vMax: Float, hueShift: Float = 0f): Color {
                val t = FloatArray(3)
                java.awt.Color.RGBtoHSB(
                    (r.coerceIn(0f, 1f) * 255f).toInt(),
                    (g.coerceIn(0f, 1f) * 255f).toInt(),
                    (b.coerceIn(0f, 1f) * 255f).toInt(),
                    t,
                )
                t[0] = (t[0] + hueShift + 1f) % 1f
                t[1] = t[1].coerceIn(sMin, sMax)
                t[2] = t[2].coerceIn(vMin, vMax)
                return Color(java.awt.Color.HSBtoRGB(t[0], t[1], t[2]) or (0xFF shl 24))
            }

            val sortedBuckets = (0 until bucketCount).filter { weights[it] > 0.0 }.sortedByDescending { weights[it] }
            val result = if (sortedBuckets.isNotEmpty()) {
                val topIdx = sortedBuckets.first()
                val (pr, pg, pb) = bucketRgb(topIdx)
                val secondIdx = sortedBuckets.drop(1).firstOrNull { cand ->
                    val diff = abs(cand - topIdx)
                    min(diff, bucketCount - diff) >= 2
                }
                val primary = tune(pr, pg, pb, sMax = 0.78f, sMin = 0.25f, vMin = 0.26f, vMax = 0.48f)
                val secondary = if (secondIdx != null) {
                    val (sr, sg, sb) = bucketRgb(secondIdx)
                    tune(sr, sg, sb, sMax = 0.72f, sMin = 0.20f, vMin = 0.18f, vMax = 0.36f)
                } else {
                    tune(pr, pg, pb, sMax = 0.68f, sMin = 0.20f, vMin = 0.18f, vMax = 0.34f, hueShift = 0.16f)
                }
                val vibrantIdx = sortedBuckets.take(3).maxByOrNull { idx ->
                    val (ar, ag, ab) = bucketRgb(idx)
                    val t = FloatArray(3)
                    java.awt.Color.RGBtoHSB((ar * 255).toInt(), (ag * 255).toInt(), (ab * 255).toInt(), t)
                    t[1] * t[2]
                } ?: topIdx
                val (ar, ag, ab) = bucketRgb(vibrantIdx)
                val accent = tune(ar, ag, ab, sMax = 0.85f, sMin = 0.45f, vMin = 0.64f, vMax = 0.92f)
                ArtworkPalette(primary = primary, secondary = secondary, accent = accent)
            } else if (fallbackCount > 0) {
                val fr = (fallbackR / fallbackCount).toFloat()
                val fg = (fallbackG / fallbackCount).toFloat()
                val fb = (fallbackB / fallbackCount).toFloat()
                ArtworkPalette(
                    primary = tune(fr, fg, fb, sMax = 0.30f, sMin = 0.05f, vMin = 0.22f, vMax = 0.38f),
                    secondary = tune(fr, fg, fb, sMax = 0.25f, sMin = 0.05f, vMin = 0.14f, vMax = 0.26f, hueShift = 0.08f),
                    accent = Color(0xFF1ED760),
                )
            } else {
                ArtworkPalette.Default
            }

            paletteCache[key] = result
            result
        }
    }

    suspend fun load(localPath: String?, remoteUrl: String?): ImageBitmap? {
        val key = keyFor(localPath, remoteUrl) ?: return null
        getMemoryCached(localPath, remoteUrl)?.let { return it }

        return withContext(Dispatchers.IO) {
            val bytes: ByteArray? = when {
                !localPath.isNullOrBlank() -> runCatching {
                    val f = File(localPath)
                    if (f.isFile) f.readBytes() else null
                }.getOrNull()
                !remoteUrl.isNullOrBlank() -> loadRemoteCoalesced(remoteUrl)
                else -> null
            }
            if (bytes == null || bytes.isEmpty()) return@withContext null
            val bitmap = runCatching {
                SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
            }.getOrNull() ?: return@withContext null
            putMemoryCached(key, bitmap)
            bitmap
        }
    }

    /**
     * Resolves a guaranteed `.jpg` or `.png` file on disk for Windows 11 SMTC and Toast notifications,
     * transcoding WebP or other formats to PNG via Skia when needed.
     */
    suspend fun resolveNotificationCoverFile(localPath: String?, remoteUrl: String?): File? {
        val key = keyFor(localPath, remoteUrl) ?: return null
        val hash = sha1(key)
        return withContext(Dispatchers.IO) {
            diskCacheDir.mkdirs()
            val existingJpg = File(diskCacheDir, "notify-$hash.jpg")
            if (existingJpg.isFile && existingJpg.length() > 0L) return@withContext existingJpg
            val existingPng = File(diskCacheDir, "notify-$hash.png")
            if (existingPng.isFile && existingPng.length() > 0L) return@withContext existingPng

            val bytes: ByteArray? = when {
                !localPath.isNullOrBlank() -> runCatching {
                    val f = File(localPath)
                    if (f.isFile) f.readBytes() else null
                }.getOrNull()
                !remoteUrl.isNullOrBlank() -> loadRemoteCoalesced(remoteUrl)
                else -> null
            }
            if (bytes == null || bytes.size < 8) return@withContext null

            val isJpeg = (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8
            val isPng = (bytes[0].toInt() and 0xFF) == 0x89 &&
                (bytes[1].toInt() and 0xFF) == 0x50 &&
                (bytes[2].toInt() and 0xFF) == 0x4E &&
                (bytes[3].toInt() and 0xFF) == 0x47

            val target = when {
                isJpeg -> {
                    writeAtomic(existingJpg, bytes)
                    existingJpg
                }
                isPng -> {
                    writeAtomic(existingPng, bytes)
                    existingPng
                }
                else -> {
                    val pngBytes = runCatching {
                        val skia = SkiaImage.makeFromEncoded(bytes)
                        try {
                            skia.encodeToData(EncodedImageFormat.PNG)?.bytes
                        } finally {
                            skia.close()
                        }
                    }.getOrNull() ?: return@withContext null
                    writeAtomic(existingPng, pngBytes)
                    existingPng
                }
            }
            pruneNotificationCovers(keep = 10)
            target.takeIf { it.isFile && it.length() > 0L }
        }
    }

    private fun writeAtomic(target: File, data: ByteArray) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        runCatching {
            tmp.writeBytes(data)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun pruneNotificationCovers(keep: Int) {
        runCatching {
            val notifyFiles = diskCacheDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith("notify-") && !it.name.endsWith(".tmp") }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
            notifyFiles.drop(keep).forEach { runCatching { it.delete() } }
        }
    }

    private suspend fun loadRemoteCoalesced(url: String): ByteArray? {
        diskCacheDir.mkdirs()
        val cacheFile = File(diskCacheDir, "${sha1(url)}.img")
        if (cacheFile.isFile && cacheFile.length() > 0L) {
            return runCatching { cacheFile.readBytes() }.getOrNull()
        }

        inflightDownloads[url]?.let { return it.await() }
        val deferred = CompletableDeferred<ByteArray?>()
        val existing = inflightDownloads.putIfAbsent(url, deferred)
        if (existing != null) return existing.await()

        return try {
            val data = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val body = resp.body.bytes()
                    if (body.isNotEmpty()) {
                        val tmp = File(diskCacheDir, "${cacheFile.name}.tmp")
                        runCatching {
                            tmp.writeBytes(body)
                            if (cacheFile.exists()) cacheFile.delete()
                            if (!tmp.renameTo(cacheFile)) {
                                tmp.copyTo(cacheFile, overwrite = true)
                                tmp.delete()
                            }
                        }
                    }
                    body
                }
            }.getOrNull()
            deferred.complete(data)
            data
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            inflightDownloads.remove(url, deferred)
        }
    }

    fun pruneDiskCache(maxBytes: Long = MAX_DISK_BYTES) {
        runCatching {
            val files = diskCacheDir.listFiles()?.filter { it.isFile }.orEmpty()
            files.filter { it.name.endsWith(".tmp") }.forEach { runCatching { it.delete() } }
            val imgs = files.filter { it.name.endsWith(".img") }.sortedBy { it.lastModified() }
            var total = imgs.sumOf { it.length() }
            for (file in imgs) {
                if (total <= maxBytes) break
                val sz = file.length()
                if (file.delete()) total -= sz
            }
        }
    }

    fun diskCacheStats(): Pair<Int, Long> {
        val imgs = diskCacheDir.listFiles()?.filter { it.isFile && it.name.endsWith(".img") }.orEmpty()
        return imgs.size to imgs.sumOf { it.length() }
    }

    fun clearCache() {
        synchronized(memLock) {
            memoryCache.clear()
            currentMemBytes = 0L
        }
        paletteCache.clear()
        runCatching { diskCacheDir.listFiles()?.forEach { it.delete() } }
    }

    private fun sha1(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

@Composable
fun ArtworkThumbnail(
    artworkPath: String? = null,
    artworkUrl: String? = null,
    size: Dp? = null,
    shape: Shape = MaterialTheme.shapes.medium,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    var bitmap by remember(artworkPath, artworkUrl) {
        mutableStateOf(DesktopArtworkLoader.getMemoryCached(artworkPath, artworkUrl))
    }

    LaunchedEffect(artworkPath, artworkUrl) {
        if (bitmap == null) {
            bitmap = DesktopArtworkLoader.load(artworkPath, artworkUrl)
        }
    }

    val sizedModifier = if (size != null) modifier.size(size) else modifier
    Box(
        modifier = sizedModifier
            .clip(shape)
            .background(palette.surfaceSoft),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = "Artwork",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val iconSize = if (size != null) size * 0.45f else Dp.Unspecified
            Icon(
                Icons.Default.MusicNote,
                contentDescription = null,
                tint = palette.accent.copy(alpha = 0.65f),
                modifier = if (size != null) Modifier.size(iconSize) else Modifier.fillMaxSize(0.4f),
            )
        }
    }
}

@Composable
fun rememberArtworkColor(
    artworkPath: String? = null,
    artworkUrl: String? = null,
    fallback: Color = Color(0xFF282828),
): Color {
    var target by remember(artworkPath, artworkUrl, fallback) { mutableStateOf(fallback) }
    LaunchedEffect(artworkPath, artworkUrl, fallback) {
        target = DesktopArtworkLoader.extractDominantColor(artworkPath, artworkUrl) ?: fallback
    }
    val animated by animateColorAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 450),
    )
    return animated
}

@Composable
fun rememberArtworkPalette(
    artworkPath: String? = null,
    artworkUrl: String? = null,
    fallback: ArtworkPalette = ArtworkPalette.Default,
): ArtworkPalette {
    var target by remember(artworkPath, artworkUrl, fallback) { mutableStateOf(fallback) }
    LaunchedEffect(artworkPath, artworkUrl, fallback) {
        target = DesktopArtworkLoader.extractPalette(artworkPath, artworkUrl) ?: fallback
    }
    val primary by animateColorAsState(target.primary, animationSpec = tween(700))
    val secondary by animateColorAsState(target.secondary, animationSpec = tween(700))
    val accent by animateColorAsState(target.accent, animationSpec = tween(700))
    return ArtworkPalette(primary = primary, secondary = secondary, accent = accent)
}
