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

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Real-time vocal subtraction stage running on the audio thread before EQ/effects.
 *
 * When a sample-aligned vocal segment from [KaraokeStems] is ready, subtracts
 * `(1 - targetLevel) * 1.035 * vocal` from the stereo mix. Otherwise, once [simpleAllowed]
 * is true, smoothly crossfades (50 ms) to a center-channel band-pass vocal reducer (150 Hz–7 kHz).
 */
class KaraokeStage internal constructor(private val stems: KaraokeStems?) {

    private var rate = 0
    private var ratio = 1.0
    private var frame = 0L
    private var epoch = 0

    private var capture: FloatArray? = null
    private var captureFill = 0
    private var captureFrame = 0L
    private var captureHint = 0L
    private var nextCapture = 0L

    private var remove = 0f
    private var smooth = 0f
    private var step = 0f
    private var aiMix = 0f
    private var simpleMix = 0f
    private var aligned: KaraokeStems.Alignment? = null
    private var segment: KaraokeStems.Segment? = null
    private var segmentIndex = -1

    private val highPass = Biquad()
    private val lowPass = Biquad()

    /** True while ONNX-separated vocal stems are actively subtracted. */
    @Volatile var separating: Boolean = false
        private set

    fun flush() {
        epoch++
        frame = 0L
        aligned = null
        segment = null
        segmentIndex = -1
        capture = null
        captureFill = 0
        nextCapture = 0L
        aiMix = 0f
        highPass.reset()
        lowPass.reset()
    }

    private fun configure(sampleRateHz: Int) {
        rate = sampleRateHz
        ratio = MdxStft.SAMPLE_RATE.toDouble() / sampleRateHz
        smooth = (1.0 - exp(-1.0 / (0.03 * sampleRateHz))).toFloat()
        step = (1.0 / (0.05 * sampleRateHz)).toFloat()
        highPass.highPass(150.0, sampleRateHz)
        lowPass.lowPass(7_000.0, sampleRateHz)
        flush()
    }

    /** Processes [frameCount] interleaved stereo float frames in place. Audio thread only. */
    fun processBuffer(
        interleaved: FloatArray,
        frameCount: Int,
        sampleRateHz: Int,
        positionMs: Long,
        speed: Float,
        playing: Boolean,
        targetLevel: Float,
        simpleAllowed: Boolean,
    ) {
        if (frameCount <= 0 || sampleRateHz <= 0) return
        if (sampleRateHz != rate) configure(sampleRateHz)

        val targetRemove = 1f - targetLevel.coerceIn(0f, 1f)
        val hintModel = (positionMs.coerceAtLeast(0L) * MdxStft.SAMPLE_RATE / 1000.0).toLong()
        val sRef = stems
        if (sRef != null) {
            val latest = sRef.alignment
            if (latest != null && latest.epoch == epoch && latest !== aligned) aligned = latest
            val a = aligned
            sRef.playPosition = if (a != null) (a.model + (frame - a.frame) * ratio).toLong() else hintModel
        }

        var idx = 0
        for (i in 0 until frameCount) {
            val l = interleaved[idx]
            val r = interleaved[idx + 1]
            if (sRef != null && playing) captureFrame(l, r, hintModel, speed)
            remove += (targetRemove - remove) * smooth

            var vl = 0f
            var vr = 0f
            var have = false
            val a = aligned
            if (a != null && sRef != null) {
                val p = a.model + (frame - a.frame) * ratio
                if (p >= 0.0) {
                    val sampleIdx = p.toLong()
                    val seg = (sampleIdx / MdxStft.KEEP).toInt()
                    val off = (sampleIdx % MdxStft.KEEP).toInt()
                    if (seg != segmentIndex || segment == null) {
                        segment = sRef.segments[seg]
                        segmentIndex = seg
                    }
                    val curSeg = segment
                    if (curSeg != null) {
                        val next = min(off + 1, MdxStft.KEEP - 1)
                        val frac = (p - sampleIdx).toFloat()
                        val v = curSeg.vocal
                        val l0 = v[2 * off].toFloat()
                        val l1 = v[2 * next].toFloat()
                        val r0 = v[2 * off + 1].toFloat()
                        val r1 = v[2 * next + 1].toFloat()
                        vl = (l0 + (l1 - l0) * frac) / 32768f
                        vr = (r0 + (r1 - r0) * frac) / 32768f
                        have = true
                    }
                }
            }

            aiMix = if (have) min(1f, aiMix + step) else max(0f, aiMix - step)
            simpleMix = if (simpleAllowed && !have) min(1f, simpleMix + step) else max(0f, simpleMix - step)

            var outL = l
            var outR = r
            if (aiMix > 0f) {
                val k = remove * aiMix * MdxSeparator.COMPENSATE
                outL -= k * vl
                outR -= k * vr
            }
            val band = lowPass.run(highPass.run(((l + r) * 0.5f).toDouble())).toFloat()
            if (simpleMix > 0f) {
                val k = remove * simpleMix
                outL -= k * band
                outR -= k * band
            }
            interleaved[idx] = outL
            interleaved[idx + 1] = outR
            idx += 2
            frame++
        }
        separating = aiMix > 0.5f
    }

    private fun captureFrame(l: Float, r: Float, hintModel: Long, speed: Float) {
        val sRef = stems ?: return
        var buffer = capture
        if (buffer == null) {
            if (frame < nextCapture) return
            buffer = FloatArray(CAPTURE_FRAMES)
            capture = buffer
            captureFill = 0
            captureFrame = frame
            val a = aligned
            captureHint = if (a != null) (a.model + (frame - a.frame) * ratio).toLong() else hintModel
        }
        buffer[captureFill++] = (l + r) * 0.5f
        if (captureFill == buffer.size) {
            if (captureHint >= 0L) {
                sRef.requestAlignment(KaraokeStems.Capture(epoch, captureFrame, rate, buffer, captureHint))
            }
            capture = null
            val waitSeconds = if (aligned == null) 1L else RECHECK_SECONDS.toLong()
            nextCapture = frame + (rate.toLong() * waitSeconds / speed.coerceAtLeast(0.5f).toLong()).coerceAtLeast(rate.toLong())
        }
    }

    private class Biquad {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var z1 = 0.0
        private var z2 = 0.0

        fun highPass(frequency: Double, rate: Int) = design(frequency, rate, high = true)
        fun lowPass(frequency: Double, rate: Int) = design(frequency, rate, high = false)

        private fun design(frequency: Double, rate: Int, high: Boolean) {
            val w = 2.0 * PI * min(frequency, rate * 0.45) / rate
            val alpha = sin(w) / (2.0 * 0.7071)
            val c = cos(w)
            val a0 = 1.0 + alpha
            if (high) {
                b0 = (1.0 + c) / 2.0 / a0
                b1 = -(1.0 + c) / a0
                b2 = b0
            } else {
                b0 = (1.0 - c) / 2.0 / a0
                b1 = (1.0 - c) / a0
                b2 = b0
            }
            a1 = -2.0 * c / a0
            a2 = (1.0 - alpha) / a0
            reset()
        }

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }

        fun run(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    companion object {
        const val CAPTURE_FRAMES = 16_384
        const val RECHECK_SECONDS = 30
    }
}
