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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import java.security.MessageDigest
import java.util.Collections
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
 * In-memory LRU + disk-cached artwork loader backed by Skia's native decoder
 * (supports JPEG, PNG, WebP, GIF from both local paths and HTTPS URLs).
 */
object DesktopArtworkLoader {
    private const val MAX_MEM_ENTRIES = 128

    @Volatile
    var diskCacheDir: File = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home", "."), "SpotishitDesktop/cache/artwork")
        .apply { mkdirs() }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val memoryCache: MutableMap<String, ImageBitmap> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ImageBitmap>(MAX_MEM_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
                size > MAX_MEM_ENTRIES
        }
    )

    private val colorCache: MutableMap<String, Color> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Color>(MAX_MEM_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Color>?): Boolean =
                size > MAX_MEM_ENTRIES
        }
    )

    private val paletteCache: MutableMap<String, ArtworkPalette> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ArtworkPalette>(MAX_MEM_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArtworkPalette>?): Boolean =
                size > MAX_MEM_ENTRIES
        }
    )

    suspend fun extractPalette(localPath: String?, remoteUrl: String?): ArtworkPalette? {
        val key = when {
            !localPath.isNullOrBlank() -> "file:$localPath"
            !remoteUrl.isNullOrBlank() -> "url:$remoteUrl"
            else -> return null
        }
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

    suspend fun extractDominantColor(localPath: String?, remoteUrl: String?): Color? {
        val key = when {
            !localPath.isNullOrBlank() -> "file:$localPath"
            !remoteUrl.isNullOrBlank() -> "url:$remoteUrl"
            else -> return null
        }
        colorCache[key]?.let { return it }

        val bitmap = load(localPath, remoteUrl) ?: return null
        return withContext(Dispatchers.Default) {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return@withContext null

            val stepX = max(1, w / 24)
            val stepY = max(1, h / 24)
            val row = IntArray(w)

            var rSum = 0.0
            var gSum = 0.0
            var bSum = 0.0
            var wSum = 0.0
            var fallbackR = 0.0
            var fallbackG = 0.0
            var fallbackB = 0.0
            var fallbackCount = 0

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
                        val r = ((argb ushr 16) and 0xFF) / 255f
                        val g = ((argb ushr 8) and 0xFF) / 255f
                        val b = (argb and 0xFF) / 255f
                        fallbackR += r
                        fallbackG += g
                        fallbackB += b
                        fallbackCount++

                        val maxC = max(r, max(g, b))
                        val minC = min(r, min(g, b))
                        val sat = if (maxC > 0f) (maxC - minC) / maxC else 0f
                        val lum = 0.299f * r + 0.587f * g + 0.114f * b
                        if (lum in 0.10f..0.85f && sat > 0.14f) {
                            val weight = (sat * sat * 2.5 + 0.2) * (1.0 - kotlin.math.abs(lum - 0.45) * 0.8)
                            rSum += r * weight
                            gSum += g * weight
                            bSum += b * weight
                            wSum += weight
                        }
                    }
                    x += stepX
                }
                y += stepY
            }

            val rawR: Float
            val rawG: Float
            val rawB: Float
            if (wSum > 0.0) {
                rawR = (rSum / wSum).toFloat()
                rawG = (gSum / wSum).toFloat()
                rawB = (bSum / wSum).toFloat()
            } else if (fallbackCount > 0) {
                rawR = (fallbackR / fallbackCount).toFloat()
                rawG = (fallbackG / fallbackCount).toFloat()
                rawB = (fallbackB / fallbackCount).toFloat()
            } else {
                return@withContext null
            }

            // Tune into a rich dark-moody Spotify accent suitable behind crisp white text
            val hsv = FloatArray(3)
            java.awt.Color.RGBtoHSB(
                (rawR.coerceIn(0f, 1f) * 255).toInt(),
                (rawG.coerceIn(0f, 1f) * 255).toInt(),
                (rawB.coerceIn(0f, 1f) * 255).toInt(),
                hsv,
            )
            hsv[1] = hsv[1].coerceAtMost(0.76f)
            hsv[2] = hsv[2].coerceIn(0.24f, 0.46f)
            val tuned = java.awt.Color.HSBtoRGB(hsv[0], hsv[1], hsv[2])
            val color = Color(tuned or (0xFF shl 24))
            colorCache[key] = color
            color
        }
    }

    suspend fun load(localPath: String?, remoteUrl: String?): ImageBitmap? {
        val key = when {
            !localPath.isNullOrBlank() -> "file:$localPath"
            !remoteUrl.isNullOrBlank() -> "url:$remoteUrl"
            else -> return null
        }
        memoryCache[key]?.let { return it }

        return withContext(Dispatchers.IO) {
            val bytes: ByteArray? = when {
                !localPath.isNullOrBlank() -> runCatching {
                    val f = File(localPath)
                    if (f.isFile) f.readBytes() else null
                }.getOrNull()
                !remoteUrl.isNullOrBlank() -> loadRemoteWithDiskCache(remoteUrl)
                else -> null
            }
            if (bytes == null || bytes.isEmpty()) return@withContext null
            val bitmap = runCatching {
                SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
            }.getOrNull() ?: return@withContext null
            memoryCache[key] = bitmap
            bitmap
        }
    }

    private fun loadRemoteWithDiskCache(url: String): ByteArray? {
        diskCacheDir.mkdirs()
        val cacheFile = File(diskCacheDir, "${sha1(url)}.img")
        if (cacheFile.isFile && cacheFile.length() > 0L) {
            return runCatching { cacheFile.readBytes() }.getOrNull()
        }
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val data = resp.body.bytes()
                if (data.isNotEmpty()) {
                    runCatching { cacheFile.writeBytes(data) }
                }
                data
            }
        }.getOrNull()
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
    var bitmap by remember(artworkPath, artworkUrl) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(artworkPath, artworkUrl) {
        bitmap = DesktopArtworkLoader.load(artworkPath, artworkUrl)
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
        val extracted = DesktopArtworkLoader.extractDominantColor(artworkPath, artworkUrl)
        target = extracted ?: fallback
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
