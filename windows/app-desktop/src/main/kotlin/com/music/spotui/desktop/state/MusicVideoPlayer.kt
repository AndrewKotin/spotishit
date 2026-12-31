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

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.domain.net.DesktopProxyManager
import com.music.spotui.desktop.streaming.ResolvedVideoStream
import com.music.spotui.desktop.streaming.YouTubeStreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jetbrains.skia.Bitmap as SkiaBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import kotlin.math.abs

enum class VideoStatus {
    IDLE,
    LOADING,
    PLAYING,
    UNAVAILABLE,
}

data class MusicVideoState(
    val enabled: Boolean = false,
    val status: VideoStatus = VideoStatus.IDLE,
    val trackId: String? = null,
    val videoId: String? = null,
)

/**
 * Silent in-app YouTube music video player synchronized to Spotishit's own audio timeline.
 *
 * Decodes frames via FFmpeg (`-an`, 854×480 @ 24 fps BGRA rawvideo) using a decoupled async
 * reader thread, reusable frame buffer pool, single-copy Skia [SkiaBitmap] upload, and a
 * monotonic `System.nanoTime()` PLL pacer so background video stays smooth without restart loops.
 */
class MusicVideoPlayer(
    private val scope: CoroutineScope,
    private val resolver: YouTubeStreamResolver,
    private val ffmpegPathProvider: () -> String,
    private val positionMsProvider: () -> Long,
    private val isPlayingProvider: () -> Boolean,
    private val isOfflineProvider: () -> Boolean,
    private val onToast: (String) -> Unit,
) : Closeable {

    private val _state = MutableStateFlow(MusicVideoState())
    val state: StateFlow<MusicVideoState> = _state.asStateFlow()

    private val _currentFrame = MutableStateFlow<ImageBitmap?>(null)
    val currentFrame: StateFlow<ImageBitmap?> = _currentFrame.asStateFlow()

    private val liveBitmaps = ArrayDeque<ImageBitmap>(RETIREMENT_QUEUE_SIZE + 1)
    private val bitmapLock = Any()
    private val seekEpoch = AtomicLong(0L)

    @Volatile private var currentTrack: Track? = null
    @Volatile private var preResolvedTrackId: String? = null
    @Volatile private var preResolvedStream: ResolvedVideoStream? = null
    @Volatile private var activeProcess: Process? = null
    @Volatile private var generation: Long = 0L

    private var preResolveJob: Job? = null
    private var playbackJob: Job? = null

    fun onSeek(@Suppress("UNUSED_PARAMETER") positionMs: Long) {
        if (_state.value.enabled) {
            seekEpoch.incrementAndGet()
        }
    }

    fun onTrackChanged(track: Track?) {
        val prevTrackId = currentTrack?.id
        currentTrack = track
        if (track?.id == prevTrackId && track != null) return

        stopPlaybackWorker()
        preResolveJob?.cancel()
        preResolveJob = null
        preResolvedTrackId = null
        preResolvedStream = null
        clearCurrentFrameAndRetireAll()

        if (track == null || track.sourceType == TrackSourceType.LOCAL) {
            _state.value = MusicVideoState(
                enabled = _state.value.enabled && track != null && track.sourceType != TrackSourceType.LOCAL,
                status = VideoStatus.IDLE,
                trackId = track?.id,
            )
            return
        }

        // Pre-resolve the video stream silently in the background so toggling ON is instant.
        if (!isOfflineProvider()) {
            preResolveJob = scope.launch(Dispatchers.IO) {
                val resolved = runCatching { resolver.resolveMusicVideoStream(track) }.getOrNull()
                if (currentTrack?.id == track.id && resolved != null) {
                    preResolvedTrackId = track.id
                    preResolvedStream = resolved
                }
            }
        }

        if (_state.value.enabled) {
            startPlaybackFor(track)
        } else {
            _state.value = MusicVideoState(enabled = false, status = VideoStatus.IDLE, trackId = track.id)
        }
    }

    fun toggle() {
        val track = currentTrack
        if (track == null) {
            onToast("Сначала включите трек")
            return
        }
        if (track.sourceType == TrackSourceType.LOCAL) {
            onToast("Для локальных файлов клипы не поддерживаются")
            return
        }
        if (_state.value.enabled) {
            stopPlaybackWorker()
            clearCurrentFrameAndRetireAll()
            _state.value = MusicVideoState(enabled = false, status = VideoStatus.IDLE, trackId = track.id)
            return
        }
        if (isOfflineProvider()) {
            onToast("Клипы недоступны в офлайн-режиме")
            return
        }
        startPlaybackFor(track)
    }

    private fun startPlaybackFor(track: Track) {
        stopPlaybackWorker()
        val myGen = ++generation
        clearCurrentFrameAndRetireAll()
        _state.value = MusicVideoState(enabled = true, status = VideoStatus.LOADING, trackId = track.id)

        playbackJob = scope.launch(Dispatchers.IO) {
            try {
                // Wait for any in-flight pre-resolve for this track instead of issuing a duplicate search.
                if (preResolvedTrackId != track.id) {
                    preResolveJob?.join()
                }
                if (myGen != generation || currentTrack?.id != track.id) return@launch

                val stream = (if (preResolvedTrackId == track.id) preResolvedStream else null)
                    ?: resolver.resolveMusicVideoStream(track)

                if (myGen != generation || currentTrack?.id != track.id) return@launch
                if (stream == null) {
                    _state.value = MusicVideoState(enabled = false, status = VideoStatus.UNAVAILABLE, trackId = track.id)
                    onToast("Клип для этого трека не найден")
                    return@launch
                }

                preResolvedTrackId = track.id
                preResolvedStream = stream
                _state.value = MusicVideoState(
                    enabled = true,
                    status = VideoStatus.LOADING,
                    trackId = track.id,
                    videoId = stream.videoId,
                )
                runDecodeLoop(myGen, track.id, stream)
            } catch (_: CancellationException) {
                // Cancelled cleanly.
            } catch (t: Throwable) {
                if (myGen == generation) {
                    System.err.println("[MusicVideo] ${t.message}")
                    _state.value = MusicVideoState(enabled = false, status = VideoStatus.UNAVAILABLE, trackId = track.id)
                    onToast("Не удалось воспроизвести клип")
                }
            }
        }
    }

    private fun runDecodeLoop(myGen: Long, trackId: String, stream: ResolvedVideoStream) {
        val imageInfo = ImageInfo(VIDEO_W, VIDEO_H, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        val freePool = ArrayBlockingQueue<ByteArray>(POOL_SIZE)
        repeat(POOL_SIZE) { freePool.offer(ByteArray(FRAME_BYTES)) }
        val readyQueue = ArrayBlockingQueue<ByteArray>(POOL_SIZE)

        while (myGen == generation && currentTrack?.id == trackId && _state.value.enabled) {
            readyQueue.clear()
            freePool.clear()
            repeat(POOL_SIZE) { freePool.offer(ByteArray(FRAME_BYTES)) }

            val localSeekEpoch = seekEpoch.get()
            val startPosMs = positionMsProvider().coerceAtLeast(0L)
            val cmd = buildFfmpegArgs(ffmpegPathProvider(), stream, startPosMs)
            val process = try {
                val pb = ProcessBuilder(cmd).redirectErrorStream(false)
                DesktopProxyManager.applyToProcessBuilder(pb, stream.url)
                pb.start()
            } catch (t: Throwable) {
                System.err.println("[MusicVideo] Failed to start FFmpeg: ${t.message}")
                _state.value = MusicVideoState(enabled = false, status = VideoStatus.UNAVAILABLE, trackId = trackId)
                onToast("FFmpeg не найден для показа клипа")
                return
            }
            activeProcess = process
            val recentErrors = ConcurrentLinkedDeque<String>()
            val readerRunning = AtomicBoolean(true)
            var seekRequested = false
            var reachedEof = false
            var frameIdx = 0L
            var skippedConsecutive = 0

            val stderrThread = Thread({
                runCatching {
                    process.errorStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (line.isNotBlank()) {
                                recentErrors.addLast(line.trim())
                                while (recentErrors.size > 6) recentErrors.pollFirst()
                            }
                        }
                    }
                }
            }, "spotishit-video-stderr").apply {
                isDaemon = true
                start()
            }

            // Decoupled reader keeps FFmpeg's stdout pipe drained independently of frame pacing.
            val readerThread = Thread({
                try {
                    BufferedInputStream(process.inputStream, READER_BUFFER_BYTES).use { input ->
                        while (readerRunning.get() && myGen == generation && _state.value.enabled) {
                            val buf = freePool.poll(100L, TimeUnit.MILLISECONDS) ?: continue
                            val gotAll = readFully(input, buf)
                            if (!gotAll) {
                                freePool.offer(buf)
                                break
                            }
                            while (readerRunning.get() && myGen == generation && _state.value.enabled) {
                                if (readyQueue.offer(buf, 100L, TimeUnit.MILLISECONDS)) break
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // Process destroyed or stream closed.
                } finally {
                    readyQueue.offer(EOF_MARKER)
                }
            }, "spotishit-video-reader").apply {
                isDaemon = true
                start()
            }

            try {
                var nextFrameWallNs = 0L
                var prevAudioPosMs = -1L
                var prevAudioWallNs = 0L

                while (myGen == generation && currentTrack?.id == trackId && _state.value.enabled) {
                    if (seekEpoch.get() != localSeekEpoch) {
                        seekRequested = true
                        break
                    }

                    val frameBuf = readyQueue.poll(80L, TimeUnit.MILLISECONDS) ?: continue
                    if (frameBuf === EOF_MARKER) {
                        reachedEof = true
                        break
                    }

                    val isFirstFrame = frameIdx == 0L
                    val frameTsMs = startPosMs + (frameIdx * 1000L) / VIDEO_FPS
                    frameIdx++

                    if (isFirstFrame) {
                        // Publish frame 0 immediately even while audio is paused so toggling ON feels instant.
                        publishFrame(myGen, imageInfo, frameBuf)
                        freePool.offer(frameBuf)
                        val nowNs = System.nanoTime()
                        nextFrameWallNs = nowNs + FRAME_INTERVAL_NS
                        prevAudioPosMs = positionMsProvider()
                        prevAudioWallNs = nowNs
                        continue
                    }

                    // Pause loop: hold the current frame cleanly without burning CPU until resumed or seeked.
                    var wasPaused = false
                    while (!isPlayingProvider() && myGen == generation && _state.value.enabled) {
                        wasPaused = true
                        if (seekEpoch.get() != localSeekEpoch) {
                            seekRequested = true
                            break
                        }
                        Thread.sleep(30L)
                    }
                    if (seekRequested || myGen != generation || !_state.value.enabled) {
                        freePool.offer(frameBuf)
                        break
                    }
                    if (wasPaused) {
                        val resumeNs = System.nanoTime()
                        nextFrameWallNs = resumeNs
                        prevAudioPosMs = positionMsProvider()
                        prevAudioWallNs = resumeNs
                    }

                    val nowBeforePaceNs = System.nanoTime()
                    val audioPosMs = positionMsProvider()

                    // Detect explicit seeks, repeat-track jumps, or Best Part jumps (never startup lag!).
                    val elapsedWallMs = ((nowBeforePaceNs - prevAudioWallNs) / 1_000_000L).coerceAtLeast(0L)
                    val audioJumpMs = abs((audioPosMs - prevAudioPosMs) - elapsedWallMs)
                    val driftMs = frameTsMs - audioPosMs
                    if (seekEpoch.get() != localSeekEpoch ||
                        (elapsedWallMs >= 20L && audioJumpMs > DISCONTINUITY_MS) ||
                        abs(driftMs) > HARD_RESYNC_MS
                    ) {
                        freePool.offer(frameBuf)
                        seekRequested = true
                        break
                    }
                    prevAudioPosMs = audioPosMs
                    prevAudioWallNs = nowBeforePaceNs

                    // Smooth catch-up: skip at most 2 consecutive frames when well behind with buffered frames ready.
                    if (driftMs < -CATCHUP_DRIFT_MS && readyQueue.size >= 2 && skippedConsecutive < MAX_CONSECUTIVE_SKIPS) {
                        freePool.offer(frameBuf)
                        skippedConsecutive++
                        continue
                    }
                    skippedConsecutive = 0

                    // Gentle PLL adjusts frame interval to converge with audio without visible judder.
                    val frameIntervalNs = computePllIntervalNs(driftMs)
                    parkUntil(nextFrameWallNs, localSeekEpoch, myGen)
                    if (seekEpoch.get() != localSeekEpoch || myGen != generation || !_state.value.enabled) {
                        freePool.offer(frameBuf)
                        seekRequested = seekEpoch.get() != localSeekEpoch
                        break
                    }

                    val afterWaitNs = System.nanoTime()
                    nextFrameWallNs = if (afterWaitNs > nextFrameWallNs + 200_000_000L) {
                        afterWaitNs + frameIntervalNs
                    } else {
                        nextFrameWallNs + frameIntervalNs
                    }

                    publishFrame(myGen, imageInfo, frameBuf)
                    freePool.offer(frameBuf)
                }

                if (reachedEof && frameIdx == 0L && myGen == generation) {
                    runCatching { stderrThread.join(400L) }
                    val detail = recentErrors.joinToString(" | ").ifBlank { "FFmpeg завершился без кадров" }
                    System.err.println("[MusicVideo] Zero frames decoded: $detail")
                    _state.value = MusicVideoState(enabled = false, status = VideoStatus.UNAVAILABLE, trackId = trackId)
                    onToast("Не удалось загрузить видеопоток клипа")
                    return
                }
            } finally {
                readerRunning.set(false)
                runCatching { process.destroyForcibly() }
                if (activeProcess === process) activeProcess = null
                runCatching { readerThread.join(300L) }
            }

            if (seekRequested) continue
            if (reachedEof && myGen == generation && _state.value.enabled) {
                // Hold last frame until user seeks back or track finishes.
                val eofSeekEpoch = seekEpoch.get()
                while (myGen == generation && currentTrack?.id == trackId && _state.value.enabled) {
                    if (seekEpoch.get() != eofSeekEpoch || positionMsProvider() + DISCONTINUITY_MS < startPosMs) break
                    Thread.sleep(150L)
                }
            } else {
                break
            }
        }
    }

    private fun parkUntil(targetNs: Long, localSeekEpoch: Long, myGen: Long) {
        while (myGen == generation && _state.value.enabled && isPlayingProvider()) {
            if (seekEpoch.get() != localSeekEpoch) return
            val remaining = targetNs - System.nanoTime()
            if (remaining <= 0L) return
            LockSupport.parkNanos(remaining.coerceAtMost(20_000_000L))
        }
    }

    private fun publishFrame(myGen: Long, imageInfo: ImageInfo, frameBuf: ByteArray) {
        val bitmap = uploadFrameBitmap(imageInfo, frameBuf)
        if (myGen == generation && _state.value.enabled) {
            _currentFrame.value = bitmap
            if (_state.value.status != VideoStatus.PLAYING) {
                _state.value = _state.value.copy(status = VideoStatus.PLAYING)
            }
            val evicted = synchronized(bitmapLock) {
                liveBitmaps.addLast(bitmap)
                if (liveBitmaps.size > RETIREMENT_QUEUE_SIZE) liveBitmaps.removeFirst() else null
            }
            if (evicted != null) {
                runCatching { evicted.asSkiaBitmap().close() }
            }
        } else {
            runCatching { bitmap.asSkiaBitmap().close() }
        }
    }

    private fun clearCurrentFrameAndRetireAll() {
        _currentFrame.value = null
        val stale = synchronized(bitmapLock) {
            if (liveBitmaps.isEmpty()) emptyList()
            else liveBitmaps.toList().also { liveBitmaps.clear() }
        }
        // Delay native close briefly? Keep safe: Compose only reads _currentFrame.value;
        // retiring old bitmaps after detaching currentFrame avoids leaks across track switches.
        stale.forEach { runCatching { it.asSkiaBitmap().close() } }
    }

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) return false
            off += n
        }
        return true
    }

    private fun stopPlaybackWorker() {
        generation++
        playbackJob?.cancel()
        playbackJob = null
        runCatching { activeProcess?.destroyForcibly() }
        activeProcess = null
    }

    override fun close() {
        preResolveJob?.cancel()
        stopPlaybackWorker()
        clearCurrentFrameAndRetireAll()
    }

    companion object {
        const val VIDEO_W = 854
        const val VIDEO_H = 480
        const val VIDEO_FPS = 24
        private const val FRAME_BYTES = VIDEO_W * VIDEO_H * 4
        private const val FRAME_INTERVAL_NS = 1_000_000_000L / VIDEO_FPS // 41_666_666 ns
        private const val POOL_SIZE = 8
        private const val READER_BUFFER_BYTES = 256 * 1024
        private const val RETIREMENT_QUEUE_SIZE = 6
        private const val DISCONTINUITY_MS = 2_500L
        private const val HARD_RESYNC_MS = 10_000L
        private const val CATCHUP_DRIFT_MS = 1_200L
        private const val MAX_CONSECUTIVE_SKIPS = 2
        private val EOF_MARKER = ByteArray(0)

        internal fun computePllIntervalNs(driftMs: Long): Long = when {
            driftMs in -180L..180L -> FRAME_INTERVAL_NS
            driftMs > 180L -> FRAME_INTERVAL_NS + ((driftMs - 180L).coerceAtMost(400L) * 40_000L)
            else -> (FRAME_INTERVAL_NS - ((-driftMs - 180L).coerceAtMost(400L) * 35_000L)).coerceAtLeast(26_000_000L)
        }

        internal fun uploadFrameBitmap(imageInfo: ImageInfo, frameBuf: ByteArray): ImageBitmap {
            val skiaBitmap = SkiaBitmap()
            val ok = skiaBitmap.installPixels(imageInfo, frameBuf, imageInfo.width * 4)
            check(ok) { "Skia Bitmap.installPixels failed for ${imageInfo.width}x${imageInfo.height}" }
            skiaBitmap.setImmutable()
            return skiaBitmap.asComposeImageBitmap()
        }

        internal fun buildFfmpegArgs(
            ffmpegExe: String,
            stream: ResolvedVideoStream,
            startPosMs: Long,
        ): List<String> = buildList {
            add(ffmpegExe)
            add("-hide_banner")
            add("-nostdin")
            add("-loglevel"); add("error")
            add("-reconnect"); add("1")
            add("-reconnect_streamed"); add("1")
            add("-reconnect_delay_max"); add("2")
            add("-probesize"); add("131072")
            add("-analyzeduration"); add("500000")
            add("-threads"); add("2")
            add("-flags2"); add("fast")
            val userAgent = stream.headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
            val otherHeaders = stream.headers.entries.filterNot { it.key.equals("user-agent", ignoreCase = true) }
            if (!userAgent.isNullOrBlank()) {
                add("-user_agent"); add(userAgent)
            }
            if (otherHeaders.isNotEmpty()) {
                add("-headers"); add(otherHeaders.joinToString("\r\n", postfix = "\r\n") { "${it.key}: ${it.value}" })
            }
            if (startPosMs > 500L) {
                add("-ss"); add(String.format(Locale.ROOT, "%.3f", startPosMs / 1000.0))
            }
            add("-i"); add(stream.url)
            add("-an"); add("-sn"); add("-dn")
            add("-vf"); add("fps=$VIDEO_FPS,scale=$VIDEO_W:$VIDEO_H:force_original_aspect_ratio=increase:flags=fast_bilinear,crop=$VIDEO_W:$VIDEO_H")
            add("-f"); add("rawvideo")
            add("-pix_fmt"); add("bgra")
            add("pipe:1")
        }
    }
}
