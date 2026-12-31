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

package com.music.spotui.desktop.audio.karaoke

import com.music.spotui.desktop.audio.decoder.PcmAudioSource
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Separates the vocal of the playing track ahead of the audio mixer on one worker thread.
 *
 * Opens a secondary [PcmAudioSource], cuts it into [MdxStft.KEEP]-frame segments (~5.8 s) with
 * [MdxStft.TRIM] context on each side, runs [MdxSeparator] (UVR-MDX-NET 9482 ONNX), and keeps
 * 16-bit stereo vocal segments around [playPosition].
 *
 * Because stream seeks (e.g. FFmpeg over HTTP) are approximate, [KaraokeStage] submits short
 * mono captures via [requestAlignment]; this worker locates the exact lag by normalized
 * cross-correlation near the reported position and publishes [alignment].
 */
internal class KaraokeStems(
    private val modelDir: File,
    private val openSource: () -> PcmAudioSource,
    private val events: Events,
) {
    interface Events {
        fun preparing(stage: String, done: Long, total: Long)
        fun ready()
        fun failed(reason: String)
    }

    /** One separated segment: [MdxStft.KEEP] frames of interleaved stereo vocal at 44.1 kHz. */
    class Segment(val index: Int, val vocal: ShortArray)

    /** Mono capture of what the audio stage is currently playing. */
    class Capture(val epoch: Int, val frame: Long, val rate: Int, val samples: FloatArray, val hintModel: Long)

    /** Sample-accurate alignment between stage frame [frame] and model-rate frame [model]. */
    class Alignment(val epoch: Int, val frame: Long, val model: Double, val score: Float)

    val segments = ConcurrentHashMap<Int, Segment>()
    private val mixes = ConcurrentHashMap<Int, Mix>()

    @Volatile var playPosition: Long = -1L

    @Volatile var alignment: Alignment? = null
        private set

    @Volatile private var capture: Capture? = null
    @Volatile private var stopped = false
    @Volatile var songEnd: Long = Long.MAX_VALUE
        private set

    private var thread: Thread? = null

    private val pcm = Pcm(MdxStft.CHUNK + 2 * MdxStft.KEEP)
    private val readBuf = FloatArray(READ_FRAMES * 2)
    private var source: PcmAudioSource? = null
    private var resampler: Linear? = null
    private var nextOut = 0L
    private var dropUntil = 0L
    private var sourceDone = false

    fun start() {
        thread = Thread(::run, "spotishit-karaoke-stems").apply {
            priority = Thread.NORM_PRIORITY
            isDaemon = true
            start()
        }
    }

    fun stop() {
        stopped = true
        thread?.interrupt()
        thread = null
        segments.clear()
        mixes.clear()
    }

    fun requestAlignment(value: Capture) {
        capture = value
    }

    private fun run() {
        var separator: MdxSeparator? = null
        try {
            if (!KaraokeModel.installed(modelDir)) {
                KaraokeModel.download(modelDir) { done, total ->
                    events.preparing("model", done, total)
                }
            }
            if (stopped) return
            val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
            val modelFile = KaraokeModel.file(modelDir)
            separator = try {
                MdxSeparator(modelFile.absolutePath, threads)
            } catch (error: Throwable) {
                KaraokeModel.removeDamaged(modelFile)
                throw error
            }
            val left = FloatArray(MdxStft.CHUNK)
            val right = FloatArray(MdxStft.CHUNK)
            val vocalLeft = FloatArray(MdxStft.CHUNK)
            val vocalRight = FloatArray(MdxStft.CHUNK)
            var announced = false

            while (!stopped) {
                val position = playPosition
                if (position < 0L) {
                    Thread.sleep(50)
                    continue
                }
                val playing = (position / MdxStft.KEEP).toInt()
                tryAlign()
                val need = (playing..playing + AHEAD).firstOrNull {
                    !segments.containsKey(it) && it.toLong() * MdxStft.KEEP < songEnd
                }
                evict(playing)
                if (need == null) {
                    Thread.sleep(80)
                    continue
                }
                if (!fill(need, position)) {
                    if (stopped) break
                    Thread.sleep(80)
                    continue
                }
                tryAlign()
                chunk(need, left, right)
                if (stopped || !wanted(need)) continue
                val started = System.nanoTime()
                separator.separate(left, right, vocalLeft, vocalRight)
                val vocal = ShortArray(MdxStft.KEEP * 2)
                for (i in 0 until MdxStft.KEEP) {
                    vocal[2 * i] = toShort(vocalLeft[MdxStft.TRIM + i])
                    vocal[2 * i + 1] = toShort(vocalRight[MdxStft.TRIM + i])
                }
                segments[need] = Segment(need, vocal)
                if (!announced) {
                    announced = true
                    val tookMs = (System.nanoTime() - started) / 1_000_000L
                    System.out.println("[Karaoke] First ONNX segment separated in ${tookMs} ms")
                    events.ready()
                }
            }
        } catch (_: InterruptedException) {
            // Stopped cleanly.
        } catch (error: Throwable) {
            if (!stopped) {
                val msg = error.message ?: error.javaClass.simpleName
                System.err.println("[Karaoke] Vocal separation stopped: $msg")
                events.failed(msg)
            }
        } finally {
            runCatching { separator?.close() }
            runCatching { source?.close() }
            source = null
        }
    }

    private fun wanted(index: Int): Boolean {
        val position = playPosition
        if (position < 0) return true
        val playing = (position / MdxStft.KEEP).toInt()
        return index in (playing - 1)..(playing + AHEAD)
    }

    private fun evict(playing: Int) {
        segments.keys.filter { it < playing - BEHIND || it > playing + AHEAD + 1 }.forEach { segments.remove(it) }
        mixes.keys.filter { it < playing - BEHIND - 1 || it > playing + AHEAD + 2 }.forEach { mixes.remove(it) }
    }

    private fun fill(index: Int, position: Long): Boolean {
        val chunkStart = index.toLong() * MdxStft.KEEP - MdxStft.TRIM
        val chunkEnd = chunkStart + MdxStft.CHUNK
        val bufferStart = pcm.start
        val bufferEnd = pcm.start + pcm.count
        val restart = source == null ||
            chunkStart.coerceAtLeast(0L) < bufferStart ||
            chunkStart > bufferEnd + MdxStft.SAMPLE_RATE * 8L
        if (restart) {
            restartAt(min(chunkStart, position - ALIGN_RADIUS).coerceAtLeast(0L))
        }
        while (!stopped && pcm.start + pcm.count < min(chunkEnd, songEnd)) {
            if (!wanted(index)) return false
            if (!decodeBlock()) break
        }
        return pcm.start + pcm.count >= min(chunkEnd, songEnd) || sourceDone
    }

    private fun restartAt(frame: Long) {
        val targetMs = (frame * 1000L) / MdxStft.SAMPLE_RATE
        var current = source
        var needOpen = current == null
        if (!needOpen && (frame > 0L || pcm.count > 0 || sourceDone)) {
            val seekOk = runCatching { current!!.seekToMs(targetMs) }.getOrDefault(false)
            if (!seekOk || sourceDone) {
                runCatching { current?.close() }
                source = null
                current = null
                needOpen = true
            }
        }
        if (needOpen) {
            val opened = openSource()
            source = opened
            if (opened.durationMs > 0L) {
                songEnd = (opened.durationMs * MdxStft.SAMPLE_RATE) / 1000L
            }
            if (targetMs > 0L) {
                runCatching { opened.seekToMs(targetMs) }
            }
            current = opened
        }
        val actualStart = ((current!!.positionMs.coerceAtLeast(0L)) * MdxStft.SAMPLE_RATE) / 1000L
        pcm.reset(actualStart)
        resampler = null
        dropUntil = frame
        nextOut = actualStart
        sourceDone = false
    }

    private fun decodeBlock(): Boolean {
        val current = source ?: return false
        if (sourceDone) return false
        val got = current.readFrames(readBuf, READ_FRAMES)
        if (got <= 0) {
            sourceDone = true
            songEnd = pcm.start + pcm.count
            storeMixes()
            return false
        }
        val rate = current.sampleRateHz.takeIf { it > 0 } ?: MdxStft.SAMPLE_RATE
        if (rate == MdxStft.SAMPLE_RATE) {
            for (i in 0 until got) {
                pcm.append(readBuf[i * 2], readBuf[i * 2 + 1])
            }
            nextOut = pcm.start + pcm.count
        } else {
            val leftIn = FloatArray(got)
            val rightIn = FloatArray(got)
            for (i in 0 until got) {
                leftIn[i] = readBuf[i * 2]
                rightIn[i] = readBuf[i * 2 + 1]
            }
            var linear = resampler
            if (linear == null || linear.rate != rate) {
                linear = Linear(rate)
                resampler = linear
                nextOut = pcm.start + pcm.count
            }
            linear.feed(leftIn, rightIn, got) { a, b ->
                if (nextOut >= dropUntil && nextOut == pcm.start + pcm.count) pcm.append(a, b)
                nextOut++
            }
        }
        storeMixes()
        return true
    }

    private fun storeMixes() {
        if (pcm.count == 0) return
        val bufferEnd = pcm.start + pcm.count
        val first = (pcm.start / MdxStft.KEEP).toInt()
        val last = ((bufferEnd - 1) / MdxStft.KEEP).toInt()
        for (s in first..last) {
            val from = s.toLong() * MdxStft.KEEP
            val complete = bufferEnd >= from + MdxStft.KEEP || sourceDone
            if (!complete) continue
            val validFrom = (pcm.start - from).coerceIn(0L, MdxStft.KEEP.toLong()).toInt()
            val known = mixes[s]
            if (known != null && known.from <= validFrom) continue
            val mono = ShortArray(MdxStft.KEEP)
            for (i in validFrom until MdxStft.KEEP) {
                val at = from + i - pcm.start
                if (at < pcm.count) {
                    mono[i] = toShort((pcm.left[at.toInt()] + pcm.right[at.toInt()]) * 0.5f)
                }
            }
            mixes[s] = Mix(validFrom, mono)
        }
    }

    private class Mix(val from: Int, val data: ShortArray)

    private fun chunk(index: Int, left: FloatArray, right: FloatArray) {
        val chunkStart = index.toLong() * MdxStft.KEEP - MdxStft.TRIM
        for (i in 0 until MdxStft.CHUNK) {
            val frame = chunkStart + i
            val at = frame - pcm.start
            if (frame < 0 || frame >= songEnd || at < 0 || at >= pcm.count) {
                left[i] = 0f
                right[i] = 0f
            } else {
                left[i] = pcm.left[at.toInt()]
                right[i] = pcm.right[at.toInt()]
            }
        }
        pcm.dropBefore(chunkStart + MdxStft.KEEP)
    }

    private fun tryAlign() {
        val request = capture ?: return
        val samples = resampleMono(request.samples, request.rate)
        val radius = ALIGN_RADIUS
        val from = request.hintModel - radius
        val length = (2 * radius + samples.size).toInt()
        val reference = FloatArray(length)
        var missing = 0
        for (i in 0 until length) {
            val value = mixAt(from + i)
            if (value == null) missing++ else reference[i] = value
        }
        if (missing > length / 3) return
        capture = null
        val match = correlate(samples, reference) ?: return
        val model = (from + match.first).toDouble()
        alignment = Alignment(request.epoch, request.frame, model, match.second)
    }

    private fun mixAt(frame: Long): Float? {
        if (frame < 0L || frame >= songEnd) return 0f
        val at = frame - pcm.start
        if (at >= 0 && at < pcm.count) return (pcm.left[at.toInt()] + pcm.right[at.toInt()]) * 0.5f
        val mix = mixes[(frame / MdxStft.KEEP).toInt()] ?: return null
        val offset = (frame % MdxStft.KEEP).toInt()
        if (offset < mix.from) return null
        return mix.data[offset] / 32768f
    }

    private fun resampleMono(samples: FloatArray, rate: Int): FloatArray {
        if (rate == MdxStft.SAMPLE_RATE) return samples
        val out = ArrayList<Float>(samples.size)
        Linear(rate).feed(samples, samples, samples.size) { a, _ -> out.add(a) }
        return out.toFloatArray()
    }

    private class Linear(val rate: Int) {
        private val step = rate.toDouble() / MdxStft.SAMPLE_RATE
        private var position = -1.0
        private var previousLeft = 0f
        private var previousRight = 0f
        private var primed = false

        fun feed(left: FloatArray, right: FloatArray, count: Int, out: (Float, Float) -> Unit) {
            if (count <= 0) return
            if (rate == MdxStft.SAMPLE_RATE) {
                for (i in 0 until count) out(left[i], right[i])
                return
            }
            if (!primed) {
                previousLeft = left[0]
                previousRight = right[0]
                primed = true
            }
            while (position <= count - 1) {
                val i = floor(position).toInt()
                val frac = (position - i).toFloat()
                val l0 = if (i < 0) previousLeft else left[i]
                val r0 = if (i < 0) previousRight else right[i]
                val l1 = if (i + 1 < 0) previousLeft else left[min(i + 1, count - 1)]
                val r1 = if (i + 1 < 0) previousRight else right[min(i + 1, count - 1)]
                out(l0 + (l1 - l0) * frac, r0 + (r1 - r0) * frac)
                position += step
            }
            position -= count
            previousLeft = left[count - 1]
            previousRight = right[count - 1]
        }
    }

    private class Pcm(capacity: Int) {
        val left = FloatArray(capacity)
        val right = FloatArray(capacity)
        var start = 0L
        var count = 0

        fun reset(frame: Long) {
            start = frame
            count = 0
        }

        fun append(l: Float, r: Float) {
            if (count == left.size) dropBefore(start + left.size / 4)
            left[count] = l
            right[count] = r
            count++
        }

        fun dropBefore(frame: Long) {
            val drop = (frame - start).coerceIn(0L, count.toLong()).toInt()
            if (drop == 0) return
            System.arraycopy(left, drop, left, 0, count - drop)
            System.arraycopy(right, drop, right, 0, count - drop)
            count -= drop
            start += drop
        }
    }

    companion object {
        private const val READ_FRAMES = 2_048
        const val AHEAD = 5
        const val BEHIND = 1
        const val ALIGN_RADIUS = 110_250L
        private const val DECIMATE = 8
        const val MIN_SCORE = 0.5f

        private fun toShort(value: Float): Short =
            (value * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()

        /**
         * Finds where [capture] best matches inside [reference] using coarse decimated
         * correlation followed by sample-accurate refinement.
         */
        fun correlate(capture: FloatArray, reference: FloatArray): Pair<Int, Float>? {
            if (reference.size < capture.size) return null
            var energy = 0.0
            for (v in capture) energy += v * v
            if (sqrt(energy / capture.size) < 1e-3) return null
            val cd = decimate(capture)
            val rd = decimate(reference)
            val lags = rd.size - cd.size + 1
            if (lags <= 0) return null
            var cdEnergy = 0.0
            for (v in cd) cdEnergy += v * v
            val prefix = DoubleArray(rd.size + 1)
            for (i in rd.indices) prefix[i + 1] = prefix[i] + rd[i] * rd[i]
            var bestLag = -1
            var best = -1.0
            for (lag in 0 until lags) {
                var sum = 0.0
                for (i in cd.indices) sum += cd[i] * rd[lag + i]
                val windowEnergy = prefix[lag + cd.size] - prefix[lag]
                if (windowEnergy <= 1e-12) continue
                val score = sum / sqrt(cdEnergy * windowEnergy)
                if (score > best) {
                    best = score
                    bestLag = lag
                }
            }
            if (bestLag < 0) return null
            val centre = bestLag * DECIMATE
            var fineLag = -1
            var fine = -1.0
            for (lag in max(0, centre - DECIMATE)..min(reference.size - capture.size, centre + DECIMATE)) {
                var sum = 0.0
                var refEnergy = 0.0
                for (i in capture.indices) {
                    val r = reference[lag + i]
                    sum += capture[i] * r
                    refEnergy += r * r
                }
                if (refEnergy <= 1e-12) continue
                val score = sum / sqrt(energy * refEnergy)
                if (score > fine) {
                    fine = score
                    fineLag = lag
                }
            }
            if (fineLag < 0 || fine < MIN_SCORE) return null
            return fineLag to fine.toFloat()
        }

        private fun decimate(values: FloatArray): FloatArray {
            val out = FloatArray(values.size / DECIMATE)
            for (i in out.indices) {
                var sum = 0f
                val base = i * DECIMATE
                for (j in 0 until DECIMATE) sum += values[base + j]
                out[i] = sum / DECIMATE
            }
            return out
        }
    }
}
