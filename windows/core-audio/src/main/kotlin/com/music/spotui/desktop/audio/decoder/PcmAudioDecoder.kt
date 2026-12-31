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

package com.music.spotui.desktop.audio.decoder

import org.jflac.FLACDecoder
import org.jflac.PCMProcessor
import org.jflac.metadata.StreamInfo
import org.jflac.util.ByteData
import com.music.spotui.desktop.domain.net.DesktopProxyManager
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Decodes an audio stream into interleaved stereo 32-bit float PCM at [targetSampleRateHz].
 * All decoders normalize to stereo float so the DualDeckAudioEngine can perform sample-accurate
 * gapless splicing and crossfading regardless of source codec or sample rate.
 */
interface PcmAudioSource : Closeable {
    val sampleRateHz: Int
    val durationMs: Long
    val positionMs: Long

    /**
     * Reads up to [maxFrames] stereo frames into [outInterleaved] (length >= maxFrames * 2).
     * Returns the number of frames written, or -1 on EOF.
     */
    fun readFrames(outInterleaved: FloatArray, maxFrames: Int): Int

    /** Seeks to [targetMs]. Returns true if seeking succeeded. */
    fun seekToMs(targetMs: Long): Boolean
}

/**
 * Resampling/stereo-normalizing wrapper around `javax.sound.sampled.AudioInputStream`.
 * Supports WAV, AIFF, AU natively plus MP3 (mp3spi/jlayer) and OGG Vorbis (vorbisspi) via SPI.
 */
class JavaSoundPcmSource(
    private val file: File,
    private val fallbackDurationMs: Long = 0L,
    override val sampleRateHz: Int = 44_100,
) : PcmAudioSource {

    private var rawStream: AudioInputStream? = null
    private var pcmStream: AudioInputStream? = null
    private var sourceRate: Int = sampleRateHz
    private var sourceChannels: Int = 2
    private var decodedFramesRead: Long = 0L
    private var estimatedDurationMs: Long = fallbackDurationMs
    private val rawBytes = ByteArray(8192)
    private var srcScratch = FloatArray(4096)
    private var srcValidFrames = 0
    private var srcPos = 0.0
    private var eof = false

    override val durationMs: Long get() = estimatedDurationMs
    override val positionMs: Long get() = (decodedFramesRead * 1000L) / sampleRateHz

    init {
        openAtStart()
    }

    private fun openAtStart() {
        closeStreams()
        val base = AudioSystem.getAudioInputStream(BufferedInputStream(FileInputStream(file)))
        rawStream = base
        val baseFormat = base.format
        sourceRate = baseFormat.sampleRate.toInt().takeIf { it > 0 } ?: 44_100
        sourceChannels = baseFormat.channels.coerceIn(1, 2)
        if (base.frameLength > 0 && baseFormat.frameRate > 0f && estimatedDurationMs <= 0L) {
            estimatedDurationMs = ((base.frameLength / baseFormat.frameRate) * 1000f).roundToLong()
        }

        val targetPcm = AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            sourceRate.toFloat(),
            16,
            sourceChannels,
            sourceChannels * 2,
            sourceRate.toFloat(),
            false,
        )
        pcmStream = if (baseFormat.matches(targetPcm)) base else AudioSystem.getAudioInputStream(targetPcm, base)
        srcValidFrames = 0
        srcPos = 0.0
        eof = false
    }

    override fun readFrames(outInterleaved: FloatArray, maxFrames: Int): Int {
        if (eof && srcPos >= srcValidFrames) return -1
        val stream = pcmStream ?: return -1

        // Fast path when source sample rate matches mixer rate
        if (sourceRate == sampleRateHz) {
            val bytesPerFrame = sourceChannels * 2
            val framesToRead = min(maxFrames, rawBytes.size / bytesPerFrame)
            val read = stream.read(rawBytes, 0, framesToRead * bytesPerFrame)
            if (read <= 0) {
                eof = true
                return -1
            }
            val gotFrames = read / bytesPerFrame
            decode16BitToStereoFloat(rawBytes, gotFrames, sourceChannels, outInterleaved)
            decodedFramesRead += gotFrames
            return gotFrames
        }

        // Linear-interpolated resampler when source rate != 44100 Hz
        val ratio = sourceRate.toDouble() / sampleRateHz.toDouble()
        var outFrames = 0
        while (outFrames < maxFrames) {
            val idx0 = srcPos.toInt()
            if (idx0 + 1 >= srcValidFrames) {
                if (!refillSourceBuffer(stream)) {
                    if (outFrames == 0) return -1
                    break
                }
                continue
            }
            val frac = (srcPos - idx0).toFloat()
            val i0 = idx0 * 2
            val i1 = (idx0 + 1) * 2
            outInterleaved[outFrames * 2] = srcScratch[i0] + (srcScratch[i1] - srcScratch[i0]) * frac
            outInterleaved[outFrames * 2 + 1] = srcScratch[i0 + 1] + (srcScratch[i1 + 1] - srcScratch[i0 + 1]) * frac
            srcPos += ratio
            outFrames++
        }
        decodedFramesRead += outFrames
        return outFrames
    }

    private fun refillSourceBuffer(stream: AudioInputStream): Boolean {
        val keep = if (srcValidFrames > 0) 1 else 0
        if (keep == 1) {
            val lastIdx = (srcValidFrames - 1) * 2
            srcScratch[0] = srcScratch[lastIdx]
            srcScratch[1] = srcScratch[lastIdx + 1]
            srcPos = (srcPos - (srcValidFrames - 1)).coerceAtLeast(0.0)
        } else {
            srcPos = 0.0
        }
        val bytesPerFrame = sourceChannels * 2
        val maxReadFrames = min((srcScratch.size / 2) - keep, rawBytes.size / bytesPerFrame)
        val read = stream.read(rawBytes, 0, maxReadFrames * bytesPerFrame)
        if (read <= 0) {
            eof = true
            srcValidFrames = keep
            return false
        }
        val gotFrames = read / bytesPerFrame
        decode16BitToStereoFloat(rawBytes, gotFrames, sourceChannels, srcScratch, destFrameOffset = keep)
        srcValidFrames = keep + gotFrames
        return true
    }

    override fun seekToMs(targetMs: Long): Boolean {
        return runCatching {
            val clamped = targetMs.coerceAtLeast(0L)
            openAtStart()
            val stream = pcmStream ?: return false
            val targetSrcFrames = (clamped * sourceRate) / 1000L
            var remainingBytes = targetSrcFrames * sourceChannels * 2L
            val skipBuf = ByteArray(16_384)
            while (remainingBytes > 0L) {
                val n = stream.read(skipBuf, 0, min(remainingBytes, skipBuf.size.toLong()).toInt())
                if (n <= 0) break
                remainingBytes -= n
            }
            decodedFramesRead = (clamped * sampleRateHz) / 1000L
            true
        }.getOrDefault(false)
    }

    private fun closeStreams() {
        runCatching { pcmStream?.close() }
        runCatching { rawStream?.close() }
        pcmStream = null
        rawStream = null
    }

    override fun close() = closeStreams()
}

/**
 * Native JVM FLAC decoder backed by jFLAC, decoding asynchronously into a bounded stereo float queue.
 */
class FlacPcmSource(
    private val file: File,
    private val fallbackDurationMs: Long = 0L,
    override val sampleRateHz: Int = 44_100,
) : PcmAudioSource {

    private val closed = AtomicBoolean(false)
    private val queue = ArrayBlockingQueue<FloatArray>(32)
    private var currentChunk: FloatArray? = null
    private var currentOffset = 0
    private var sourceRate = sampleRateHz
    private var totalDurationMs = fallbackDurationMs
    private var framesRead = 0L
    private var decoderThread: Thread? = null

    override val durationMs: Long get() = totalDurationMs
    override val positionMs: Long get() = (framesRead * 1000L) / sampleRateHz

    init {
        startDecodeThread(skipFrames = 0L)
    }

    private fun startDecodeThread(skipFrames: Long) {
        stopDecodeThread()
        closed.set(false)
        queue.clear()
        currentChunk = null
        currentOffset = 0
        val thread = Thread({
            var toSkip = skipFrames
            runCatching {
                FileInputStream(file).use { fis ->
                    val decoder = FLACDecoder(fis)
                    decoder.addPCMProcessor(object : PCMProcessor {
                        private var channels = 2
                        private var bps = 16

                        override fun processStreamInfo(info: StreamInfo) {
                            sourceRate = info.sampleRate.takeIf { it > 0 } ?: 44_100
                            channels = info.channels.coerceIn(1, 2)
                            bps = info.bitsPerSample.coerceIn(8, 24)
                            if (info.totalSamples > 0 && sourceRate > 0) {
                                totalDurationMs = (info.totalSamples * 1000L) / sourceRate
                            }
                        }

                        override fun processPCM(pcm: ByteData) {
                            if (closed.get()) throw InterruptedException("Closed")
                            val bytesPerSample = (bps + 7) / 8
                            val frameBytes = bytesPerSample * channels
                            if (frameBytes <= 0) return
                            val frameCount = pcm.len / frameBytes
                            if (frameCount <= 0) return
                            if (toSkip >= frameCount) {
                                toSkip -= frameCount
                                return
                            }
                            val startFrame = toSkip.toInt()
                            toSkip = 0L
                            val kept = frameCount - startFrame
                            val stereo = FloatArray(kept * 2)
                            val data = pcm.data
                            val scale = 1f / (1 shl (bps - 1)).toFloat()
                            var inOff = startFrame * frameBytes
                            var outOff = 0
                            for (i in 0 until kept) {
                                val l = readSignedLittleEndian(data, inOff, bytesPerSample) * scale
                                inOff += bytesPerSample
                                val r = if (channels >= 2) {
                                    val rv = readSignedLittleEndian(data, inOff, bytesPerSample) * scale
                                    inOff += bytesPerSample
                                    rv
                                } else {
                                    l
                                }
                                stereo[outOff++] = l.coerceIn(-1f, 1f)
                                stereo[outOff++] = r.coerceIn(-1f, 1f)
                            }
                            val resampled = if (sourceRate != sampleRateHz) {
                                resampleStereoLinear(stereo, sourceRate, sampleRateHz)
                            } else {
                                stereo
                            }
                            queue.put(resampled)
                        }
                    })
                    decoder.decode()
                }
            }
            // Push empty sentinel to signal EOF
            runCatching { queue.put(EOF_SENTINEL) }
        }, "spotishit-flac-decoder").apply {
            isDaemon = true
            start()
        }
        decoderThread = thread
    }

    override fun readFrames(outInterleaved: FloatArray, maxFrames: Int): Int {
        var written = 0
        while (written < maxFrames) {
            var chunk = currentChunk
            if (chunk == null || currentOffset >= chunk.size) {
                chunk = try {
                    queue.take()
                } catch (_: InterruptedException) {
                    return -1
                }
                if (chunk === EOF_SENTINEL) {
                    return if (written > 0) written else -1
                }
                currentChunk = chunk
                currentOffset = 0
            }
            val availFrames = (chunk.size - currentOffset) / 2
            val copyFrames = min(maxFrames - written, availFrames)
            System.arraycopy(chunk, currentOffset, outInterleaved, written * 2, copyFrames * 2)
            currentOffset += copyFrames * 2
            written += copyFrames
        }
        framesRead += written
        return written
    }

    override fun seekToMs(targetMs: Long): Boolean {
        val clamped = targetMs.coerceAtLeast(0L)
        val skipSrcFrames = (clamped * sourceRate) / 1000L
        framesRead = (clamped * sampleRateHz) / 1000L
        startDecodeThread(skipFrames = skipSrcFrames)
        return true
    }

    private fun stopDecodeThread() {
        closed.set(true)
        decoderThread?.interrupt()
        queue.clear()
        decoderThread = null
    }

    override fun close() = stopDecodeThread()

    companion object {
        private val EOF_SENTINEL = FloatArray(0)
    }
}

/**
 * FFmpeg subprocess PCM decoder: decodes AAC/M4A/Opus/ALAC/WMA and arbitrary HTTP/HTTPS streams
 * directly into stereo 32-bit float PCM at [sampleRateHz].
 */
class FfmpegPcmSource(
    private val inputUri: String,
    private val headers: Map<String, String> = emptyMap(),
    private val ffmpegBinary: String = "ffmpeg",
    override val durationMs: Long = 0L,
    override val sampleRateHz: Int = 44_100,
) : PcmAudioSource {

    private var process: Process? = null
    private var stdout: InputStream? = null
    private var stderrThread: Thread? = null
    private val lastErrors = java.util.concurrent.ConcurrentLinkedDeque<String>()
    private var framesRead = 0L
    private val byteBuf = ByteArray(16_384)

    override val positionMs: Long get() = (framesRead * 1000L) / sampleRateHz
    val recentStderr: String get() = lastErrors.joinToString(" | ")

    init {
        launchAt(0L)
    }

    private fun launchAt(startMs: Long) {
        stopProcess()
        lastErrors.clear()
        val isHttp = inputUri.startsWith("http://", ignoreCase = true) || inputUri.startsWith("https://", ignoreCase = true)
        val userAgent = headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
        val otherHeaders = headers.entries.filterNot { it.key.equals("user-agent", ignoreCase = true) }

        val cmd = buildList {
            add(ffmpegBinary)
            add("-hide_banner")
            add("-loglevel")
            add("warning")
            if (isHttp) {
                add("-reconnect")
                add("1")
                add("-reconnect_streamed")
                add("1")
                add("-reconnect_delay_max")
                add("5")
                add("-probesize")
                add("131072")
                add("-analyzeduration")
                add("1000000")
            }
            if (!userAgent.isNullOrBlank() && isHttp) {
                add("-user_agent")
                add(userAgent)
            }
            if (otherHeaders.isNotEmpty() && isHttp) {
                add("-headers")
                add(otherHeaders.joinToString("\r\n") { "${it.key}: ${it.value}" } + "\r\n")
            }
            if (startMs > 0L) {
                add("-ss")
                add("%.3f".format(java.util.Locale.ROOT, startMs / 1000.0))
            }
            add("-i")
            add(inputUri)
            add("-vn")
            add("-f")
            add("f32le")
            add("-acodec")
            add("pcm_f32le")
            add("-ac")
            add("2")
            add("-ar")
            add(sampleRateHz.toString())
            add("pipe:1")
        }
        val pb = ProcessBuilder(cmd)
            .redirectError(ProcessBuilder.Redirect.PIPE)
        DesktopProxyManager.applyToProcessBuilder(pb, inputUri)
        val proc = pb.start()
        process = proc
        stdout = BufferedInputStream(proc.inputStream, 65_536)
        // Drain stderr on a daemon thread so FFmpeg never deadlocks on a full 4 KB Windows pipe buffer.
        stderrThread = Thread({
            runCatching {
                proc.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line.isNotBlank()) {
                            lastErrors.addLast(line.trim())
                            while (lastErrors.size > 10) lastErrors.pollFirst()
                        }
                    }
                }
            }
        }, "spotishit-ffmpeg-stderr").apply {
            isDaemon = true
            start()
        }
        framesRead = (startMs * sampleRateHz) / 1000L
    }

    override fun readFrames(outInterleaved: FloatArray, maxFrames: Int): Int {
        val stream = stdout ?: return -1
        val wantBytes = min(maxFrames * 8, byteBuf.size)
        var filled = 0
        try {
            while (filled < wantBytes) {
                val n = stream.read(byteBuf, filled, wantBytes - filled)
                if (n <= 0) break
                filled += n
            }
        } catch (_: java.io.IOException) {
            return -1
        }
        val frames = filled / 8
        if (frames <= 0) return -1
        val bb = ByteBuffer.wrap(byteBuf, 0, frames * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames * 2) {
            outInterleaved[i] = bb.float
        }
        framesRead += frames
        return frames
    }

    override fun seekToMs(targetMs: Long): Boolean {
        return runCatching {
            launchAt(targetMs.coerceAtLeast(0L))
            true
        }.getOrDefault(false)
    }

    private fun stopProcess() {
        runCatching { stdout?.close() }
        runCatching { process?.destroyForcibly() }
        stderrThread?.interrupt()
        stderrThread = null
        stdout = null
        process = null
    }

    override fun close() = stopProcess()
}

/** Deterministic in-memory PCM source used for unit tests and audio diagnostics. */
class InMemoryPcmSource(
    private val stereoSamples: FloatArray,
    override val sampleRateHz: Int = 44_100,
) : PcmAudioSource {
    private val totalFrames = stereoSamples.size / 2
    private var cursorFrame = 0

    override val durationMs: Long get() = (totalFrames * 1000L) / sampleRateHz
    override val positionMs: Long get() = (cursorFrame * 1000L) / sampleRateHz

    override fun readFrames(outInterleaved: FloatArray, maxFrames: Int): Int {
        val remaining = totalFrames - cursorFrame
        if (remaining <= 0) return -1
        val take = min(maxFrames, remaining)
        System.arraycopy(stereoSamples, cursorFrame * 2, outInterleaved, 0, take * 2)
        cursorFrame += take
        return take
    }

    override fun seekToMs(targetMs: Long): Boolean {
        cursorFrame = ((targetMs.coerceAtLeast(0L) * sampleRateHz) / 1000L).toInt().coerceIn(0, totalFrames)
        return true
    }

    override fun close() = Unit
}

/** Selects the fastest available decoder (native JVM SPI/jFLAC for local files, FFmpeg for streams/M4A/Opus). */
class AudioDecoderFactory(
    private val ffmpegPathProvider: () -> String = { "ffmpeg" },
) {
    fun open(
        uri: String,
        headers: Map<String, String> = emptyMap(),
        fallbackDurationMs: Long = 0L,
        sampleRateHz: Int = 44_100,
    ): PcmAudioSource {
        val isHttp = uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true)
        if (isHttp) {
            return FfmpegPcmSource(uri, headers, ffmpegPathProvider(), fallbackDurationMs, sampleRateHz)
        }
        val file = if (uri.startsWith("file:", ignoreCase = true)) File(URI(uri)) else File(uri)
        val ext = file.extension.lowercase()
        return when (ext) {
            "flac" -> FlacPcmSource(file, fallbackDurationMs, sampleRateHz)
            "wav", "aif", "aiff", "au", "mp3", "ogg" -> runCatching {
                JavaSoundPcmSource(file, fallbackDurationMs, sampleRateHz)
            }.getOrElse {
                FfmpegPcmSource(file.absolutePath, headers, ffmpegPathProvider(), fallbackDurationMs, sampleRateHz)
            }
            else -> FfmpegPcmSource(file.absolutePath, headers, ffmpegPathProvider(), fallbackDurationMs, sampleRateHz)
        }
    }
}

private fun decode16BitToStereoFloat(
    bytes: ByteArray,
    frameCount: Int,
    channels: Int,
    dest: FloatArray,
    destFrameOffset: Int = 0,
) {
    var bIdx = 0
    var outIdx = destFrameOffset * 2
    for (i in 0 until frameCount) {
        val loL = bytes[bIdx++].toInt() and 0xFF
        val hiL = bytes[bIdx++].toInt()
        val sampleL = ((hiL shl 8) or loL) / 32768f
        val sampleR = if (channels >= 2) {
            val loR = bytes[bIdx++].toInt() and 0xFF
            val hiR = bytes[bIdx++].toInt()
            ((hiR shl 8) or loR) / 32768f
        } else {
            sampleL
        }
        dest[outIdx++] = sampleL
        dest[outIdx++] = sampleR
    }
}

private fun readSignedLittleEndian(data: ByteArray, offset: Int, bytesPerSample: Int): Int {
    return when (bytesPerSample) {
        1 -> data[offset].toInt()
        2 -> (data[offset].toInt() and 0xFF) or (data[offset + 1].toInt() shl 8)
        3 -> (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            (data[offset + 2].toInt() shl 16)
        else -> 0
    }
}

private fun resampleStereoLinear(src: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
    val srcFrames = src.size / 2
    if (srcFrames <= 1 || srcRate == dstRate) return src
    val dstFrames = ((srcFrames.toLong() * dstRate) / srcRate).toInt().coerceAtLeast(1)
    val dst = FloatArray(dstFrames * 2)
    val ratio = srcRate.toDouble() / dstRate.toDouble()
    for (i in 0 until dstFrames) {
        val pos = i * ratio
        val i0 = pos.toInt().coerceIn(0, srcFrames - 1)
        val i1 = (i0 + 1).coerceIn(0, srcFrames - 1)
        val frac = (pos - i0).toFloat()
        dst[i * 2] = src[i0 * 2] + (src[i1 * 2] - src[i0 * 2]) * frac
        dst[i * 2 + 1] = src[i0 * 2 + 1] + (src[i1 * 2 + 1] - src[i0 * 2 + 1]) * frac
    }
    return dst
}
