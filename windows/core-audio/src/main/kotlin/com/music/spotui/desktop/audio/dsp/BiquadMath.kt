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

package com.music.spotui.desktop.audio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Biquad filter design formulas ported from Spotishit Android's SoundProcessor.java
 * (Robert Bristow-Johnson Audio EQ Cookbook + ITU-R BS.1770 K-weighting).
 * Coefficients are stored as [b0, b1, b2, a1, a2] normalized by a0.
 */
object FilterDesign {

    fun pass(frequencyHz: Double, highPass: Boolean, sampleRate: Double, out: DoubleArray) {
        val clamped = frequencyHz.coerceIn(15.0, sampleRate * 0.48)
        val w = 2.0 * PI * clamped / sampleRate
        val c = cos(w)
        val alpha = sin(w) / (2.0 * 0.70710678)
        val a0 = 1.0 + alpha
        if (highPass) {
            out[0] = (1.0 + c) / 2.0 / a0
            out[1] = -(1.0 + c) / a0
            out[2] = (1.0 + c) / 2.0 / a0
        } else {
            out[0] = (1.0 - c) / 2.0 / a0
            out[1] = (1.0 - c) / a0
            out[2] = (1.0 - c) / 2.0 / a0
        }
        out[3] = -2.0 * c / a0
        out[4] = (1.0 - alpha) / a0
    }

    fun peaking(frequencyHz: Double, gainDb: Double, q: Double, sampleRate: Double, out: DoubleArray) {
        val clamped = frequencyHz.coerceIn(15.0, sampleRate * 0.48)
        val a = 10.0.pow(gainDb / 40.0)
        val w = 2.0 * PI * clamped / sampleRate
        val c = cos(w)
        val alpha = sin(w) / (2.0 * q)
        val a0 = 1.0 + alpha / a
        out[0] = (1.0 + alpha * a) / a0
        out[1] = -2.0 * c / a0
        out[2] = (1.0 - alpha * a) / a0
        out[3] = -2.0 * c / a0
        out[4] = (1.0 - alpha / a) / a0
    }

    fun lowShelf(frequencyHz: Double, gainDb: Double, sampleRate: Double, out: DoubleArray) {
        val clamped = frequencyHz.coerceIn(15.0, sampleRate * 0.48)
        val a = 10.0.pow(gainDb / 40.0)
        val w = 2.0 * PI * clamped / sampleRate
        val c = cos(w)
        val s = sin(w)
        val alpha = s / 2.0 * sqrt(2.0)
        val root = 2.0 * sqrt(a) * alpha
        val a0 = (a + 1.0) + (a - 1.0) * c + root
        out[0] = a * ((a + 1.0) - (a - 1.0) * c + root) / a0
        out[1] = 2.0 * a * ((a - 1.0) - (a + 1.0) * c) / a0
        out[2] = a * ((a + 1.0) - (a - 1.0) * c - root) / a0
        out[3] = -2.0 * ((a - 1.0) + (a + 1.0) * c) / a0
        out[4] = ((a + 1.0) + (a - 1.0) * c - root) / a0
    }

    /** ITU-R BS.1770 K-weighting two-stage filter coefficients for LUFS measurement. */
    fun kWeighting(sampleRate: Double, stage1: DoubleArray, stage2: DoubleArray) {
        var k = tan(PI * 1681.974450955533 / sampleRate)
        var q = 0.7071752369554196
        val vh = 10.0.pow(3.999843853973347 / 20.0)
        val vb = vh.pow(0.4996667741545416)
        var a0 = 1.0 + k / q + k * k
        stage1[0] = (vh + vb * k / q + k * k) / a0
        stage1[1] = 2.0 * (k * k - vh) / a0
        stage1[2] = (vh - vb * k / q + k * k) / a0
        stage1[3] = 2.0 * (k * k - 1.0) / a0
        stage1[4] = (1.0 - k / q + k * k) / a0

        k = tan(PI * 38.13547087602444 / sampleRate)
        q = 0.5003270373238773
        a0 = 1.0 + k / q + k * k
        stage2[0] = 1.0
        stage2[1] = -2.0
        stage2[2] = 1.0
        stage2[3] = 2.0 * (k * k - 1.0) / a0
        stage2[4] = (1.0 - k / q + k * k) / a0
    }

    /** Evaluates the magnitude response (in dB) of biquad [k] at [frequencyHz]. */
    fun responseDb(k: DoubleArray, frequencyHz: Double, sampleRate: Double): Double {
        val w = 2.0 * PI * frequencyHz / sampleRate
        val cos1 = cos(w)
        val sin1 = sin(w)
        val cos2 = cos(2.0 * w)
        val sin2 = sin(2.0 * w)
        val topRe = k[0] + k[1] * cos1 + k[2] * cos2
        val topIm = -(k[1] * sin1 + k[2] * sin2)
        val botRe = 1.0 + k[3] * cos1 + k[4] * cos2
        val botIm = -(k[3] * sin1 + k[4] * sin2)
        val top = topRe * topRe + topIm * topIm
        val bot = (botRe * botRe + botIm * botIm).coerceAtLeast(1e-18)
        return 10.0 * log10((top / bot).coerceAtLeast(1e-18))
    }
}

/** Single second-order Direct Form II transposed biquad filter with per-channel state. */
class BiquadStage(channels: Int = 2) {
    val k = DoubleArray(5)
    private var s1 = DoubleArray(channels)
    private var s2 = DoubleArray(channels)

    fun setChannels(channels: Int) {
        s1 = DoubleArray(channels)
        s2 = DoubleArray(channels)
    }

    fun clear() {
        s1.fill(0.0)
        s2.fill(0.0)
    }

    fun run(x: Double, channel: Int): Double {
        val y = k[0] * x + s1[channel]
        s1[channel] = k[1] * x - k[3] * y + s2[channel]
        s2[channel] = k[2] * x - k[4] * y
        return y
    }
}

/** Cascaded bank of biquad filters sharing a flat state array for cache-friendly inner loops. */
class FilterBank(maxFilters: Int, channels: Int = 2) {
    val filters: Array<DoubleArray> = Array(maxFilters) { DoubleArray(5) }
    var count: Int = 0
        private set
    private var state = DoubleArray(channels * 2 * maxFilters)

    fun setChannels(channels: Int) {
        state = DoubleArray(channels * 2 * filters.size)
    }

    fun isFull(): Boolean = count >= filters.size

    fun empty() {
        count = 0
        clear()
    }

    fun add(): DoubleArray = filters[count++]

    fun clear() {
        state.fill(0.0)
    }

    fun run(input: Double, channel: Int): Double {
        var x = input
        val st = state
        var at = channel * 2 * filters.size
        for (i in 0 until count) {
            val k = filters[i]
            val y = k[0] * x + st[at]
            st[at] = k[1] * x - k[3] * y + st[at + 1]
            st[at + 1] = k[2] * x - k[4] * y
            x = y
            at += 2
        }
        return x
    }

    fun totalResponseDb(frequencyHz: Double, sampleRate: Double): Double {
        var db = 0.0
        for (i in 0 until count) {
            db += FilterDesign.responseDb(filters[i], frequencyHz, sampleRate)
        }
        return db
    }
}

/**
 * 4th-order Butterworth (24 dB/oct) stereo filter used for DJ-style crossfade transitions:
 * - Outgoing track: LPF sweeps from 20 kHz -> ~220 Hz
 * - Incoming track: HPF sweeps from ~1.8 kHz -> 20 Hz
 * Ported from Spotishit Android's audio/BiquadFilter.kt.
 */
class CrossfadeBiquadFilter {
    enum class Type { LOW_PASS, HIGH_PASS }

    @Volatile private var b0 = 1.0
    @Volatile private var b1 = 0.0
    @Volatile private var b2 = 0.0
    @Volatile private var a1 = 0.0
    @Volatile private var a2 = 0.0

    // Stage 1 and Stage 2 per-channel states
    private var s1x1L = 0.0; private var s1x2L = 0.0; private var s1y1L = 0.0; private var s1y2L = 0.0
    private var s1x1R = 0.0; private var s1x2R = 0.0; private var s1y1R = 0.0; private var s1y2R = 0.0
    private var s2x1L = 0.0; private var s2x2L = 0.0; private var s2y1L = 0.0; private var s2y2L = 0.0
    private var s2x1R = 0.0; private var s2x2R = 0.0; private var s2y1R = 0.0; private var s2y2R = 0.0

    var outLeft: Double = 0.0
        private set
    var outRight: Double = 0.0
        private set

    fun update(cutoffHz: Float, sampleRate: Int, type: Type, q: Float = 0.707f) {
        val clamped = cutoffHz.coerceIn(20f, (sampleRate / 2f) - 10f)
        val omega = 2.0 * PI * clamped / sampleRate
        val sinW = sin(omega)
        val cosW = cos(omega)
        val alpha = sinW / (2.0 * q)
        val a0 = 1.0 + alpha
        when (type) {
            Type.LOW_PASS -> {
                val v = (1.0 - cosW) / 2.0
                b0 = v / a0
                b1 = (1.0 - cosW) / a0
                b2 = v / a0
            }
            Type.HIGH_PASS -> {
                val v = (1.0 + cosW) / 2.0
                b0 = v / a0
                b1 = -(1.0 + cosW) / a0
                b2 = v / a0
            }
        }
        a1 = (-2.0 * cosW) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun processStereo(inL: Double, inR: Double) {
        val cb0 = b0; val cb1 = b1; val cb2 = b2; val ca1 = a1; val ca2 = a2

        val midL = cb0 * inL + cb1 * s1x1L + cb2 * s1x2L - ca1 * s1y1L - ca2 * s1y2L
        s1x2L = s1x1L; s1x1L = inL; s1y2L = s1y1L; s1y1L = midL
        val yL = cb0 * midL + cb1 * s2x1L + cb2 * s2x2L - ca1 * s2y1L - ca2 * s2y2L
        s2x2L = s2x1L; s2x1L = midL; s2y2L = s2y1L; s2y1L = yL

        val midR = cb0 * inR + cb1 * s1x1R + cb2 * s1x2R - ca1 * s1y1R - ca2 * s1y2R
        s1x2R = s1x1R; s1x1R = inR; s1y2R = s1y1R; s1y1R = midR
        val yR = cb0 * midR + cb1 * s2x1R + cb2 * s2x2R - ca1 * s2y1R - ca2 * s2y2R
        s2x2R = s2x1R; s2x1R = midR; s2y2R = s2y1R; s2y1R = yR

        outLeft = yL
        outRight = yR
    }

    fun reset() {
        s1x1L = 0.0; s1x2L = 0.0; s1y1L = 0.0; s1y2L = 0.0
        s1x1R = 0.0; s1x2R = 0.0; s1y1R = 0.0; s1y2R = 0.0
        s2x1L = 0.0; s2x2L = 0.0; s2y1L = 0.0; s2y2L = 0.0
        s2x1R = 0.0; s2x2R = 0.0; s2y1R = 0.0; s2y2R = 0.0
    }
}
