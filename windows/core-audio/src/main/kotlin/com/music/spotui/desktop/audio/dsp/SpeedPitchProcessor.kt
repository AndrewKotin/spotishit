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

import com.music.spotui.desktop.audio.decoder.PcmAudioSource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Real-time stereo Speed & Pitch processor sitting between [PcmAudioSource] and [DualDeckAudioEngine].
 *
 * Supports three modes:
 * 1. **Neutral bypass** (`speed ≈ 1.0`, `pitchFactor ≈ 1.0`): zero-copy direct delegation to source.
 * 2. **Linked varispeed** (`speed ≈ pitchFactor`, e.g., `Slowed + reverb`, `Nightcore`, `Vaporwave`,
 *    `Sped up`, `Daycore`): 4-point Catmull-Rom cubic resampling with zero metallic artifacts.
 * 3. **Independent tempo & pitch** (`speed != pitchFactor`, e.g., `Chipmunk`, `Deep voice`, or
 *    tempo changes without pitch shift): stereo Hann-windowed WSOLA time-stretcher feeding a
 *    Catmull-Rom cubic resampler.
 */
class SpeedPitchProcessor(
    sampleRateHz: Int = 44_100,
) {
    private val wFrames = ((sampleRateHz * 0.040).roundToInt().coerceIn(512, 2048) / 2) * 2
    private val hopOut = wFrames / 2 // 50% overlap -> Hann(n) + Hann(n + hopOut) = 1.0
    private val searchRadius = (sampleRateHz * 0.0045).roundToInt().coerceIn(64, 256)
    private val hann = FloatArray(wFrames) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / wFrames))).toFloat()
    }

    // Raw input staging buffer (interleaved stereo floats)
    private var inBuf = FloatArray(MAX_BUFFER_FRAMES * 2)
    private var inCount = 0 // number of valid stereo frames in inBuf
    private var inEof = false

    // Varispeed cursor inside inBuf (fractional frame index)
    private var variPos = 0.0

    // WSOLA intermediate buffer (interleaved stereo floats)
    private var midBuf = FloatArray(MAX_BUFFER_FRAMES * 2)
    private var midCount = 0
    private var midPos = 0.0
    private var wsolaOverlap = FloatArray(hopOut * 2)
    private var wsolaPrimed = false
    private var wsolaNextNomPos = 0.0
    private var wsolaEof = false

    private val readScratch = FloatArray(2048 * 2)

    fun reset() {
        inCount = 0
        inEof = false
        variPos = 0.0
        midCount = 0
        midPos = 0.0
        wsolaOverlap.fill(0f)
        wsolaPrimed = false
        wsolaNextNomPos = 0.0
        wsolaEof = false
    }

    fun readFrames(
        source: PcmAudioSource,
        outInterleaved: FloatArray,
        maxFrames: Int,
        rawSpeed: Float,
        rawPitchFactor: Float,
    ): Int {
        val speed = rawSpeed.coerceIn(0.5f, 2.0f)
        val pitch = rawPitchFactor.coerceIn(0.5f, 2.0f)

        val isNeutral = abs(speed - 1f) < EPS && abs(pitch - 1f) < EPS
        if (isNeutral) {
            if (inCount > 0 || midCount > 0 || wsolaPrimed) {
                reset()
            }
            return source.readFrames(outInterleaved, maxFrames)
        }

        return if (abs(speed - pitch) < EPS) {
            // Drain any leftover WSOLA stage cleanly before switching
            if (midCount > 0 || wsolaPrimed) {
                reset()
            }
            readVarispeed(source, outInterleaved, maxFrames, speed.toDouble())
        } else {
            val tempoRatio = (speed / pitch).toDouble().coerceIn(0.25, 4.0)
            readIndependent(source, outInterleaved, maxFrames, tempoRatio, pitch.toDouble())
        }
    }

    /** Mode 2: Linked tape/vinyl varispeed via 4-point Catmull-Rom cubic interpolation. */
    private fun readVarispeed(
        source: PcmAudioSource,
        outInterleaved: FloatArray,
        maxFrames: Int,
        step: Double,
    ): Int {
        var written = 0
        while (written < maxFrames) {
            val needed = (variPos.toInt() + 4)
            if (inCount < needed && !inEof) {
                compactInput(keepFrom = (variPos.toInt() - 1).coerceAtLeast(0))
                fillInput(source, minTargetFrames = maxOf(1024, (maxFrames * step).toInt() + 8))
            }
            val i1 = variPos.toInt()
            if (i1 >= inCount - 1) {
                if (inEof) break
                if (inCount == 0) break
            }
            if (inCount == 0) break
            val frac = (variPos - i1).toFloat().coerceIn(0f, 1f)
            val i0 = (i1 - 1).coerceIn(0, inCount - 1)
            val i1c = i1.coerceIn(0, inCount - 1)
            val i2 = (i1 + 1).coerceIn(0, inCount - 1)
            val i3 = (i1 + 2).coerceIn(0, inCount - 1)

            outInterleaved[written * 2] = sanitize(
                catmullRom(inBuf[i0 * 2], inBuf[i1c * 2], inBuf[i2 * 2], inBuf[i3 * 2], frac)
            )
            outInterleaved[written * 2 + 1] = sanitize(
                catmullRom(inBuf[i0 * 2 + 1], inBuf[i1c * 2 + 1], inBuf[i2 * 2 + 1], inBuf[i3 * 2 + 1], frac)
            )
            variPos += step
            written++
        }
        return if (written > 0) written else -1
    }

    /** Mode 3: Stereo WSOLA time-stretcher feeding a Catmull-Rom cubic pitch resampler. */
    private fun readIndependent(
        source: PcmAudioSource,
        outInterleaved: FloatArray,
        maxFrames: Int,
        tempoRatio: Double,
        pitchStep: Double,
    ): Int {
        var written = 0
        while (written < maxFrames) {
            val needMid = midPos.toInt() + 4
            if (midCount < needMid && !wsolaEof) {
                compactMid(keepFrom = (midPos.toInt() - 1).coerceAtLeast(0))
                val beforeMid = midCount
                produceWsolaHop(source, tempoRatio)
                if (midCount == beforeMid && !wsolaEof) {
                    wsolaEof = true
                }
            }
            val i1 = midPos.toInt()
            if (i1 >= midCount - 1) {
                if (wsolaEof) break
                continue
            }
            val frac = (midPos - i1).toFloat().coerceIn(0f, 1f)
            val i0 = (i1 - 1).coerceIn(0, midCount - 1)
            val i1c = i1.coerceIn(0, midCount - 1)
            val i2 = (i1 + 1).coerceIn(0, midCount - 1)
            val i3 = (i1 + 2).coerceIn(0, midCount - 1)

            outInterleaved[written * 2] = sanitize(
                catmullRom(midBuf[i0 * 2], midBuf[i1c * 2], midBuf[i2 * 2], midBuf[i3 * 2], frac)
            )
            outInterleaved[written * 2 + 1] = sanitize(
                catmullRom(midBuf[i0 * 2 + 1], midBuf[i1c * 2 + 1], midBuf[i2 * 2 + 1], midBuf[i3 * 2 + 1], frac)
            )
            midPos += pitchStep
            written++
        }
        return if (written > 0) written else -1
    }

    private fun produceWsolaHop(source: PcmAudioSource, tempoRatio: Double) {
        val hopInNom = hopOut * tempoRatio

        // Always compact consumed input frames (even after inEof) so wsolaNextNomPos advances to EOF cleanly
        val rawDrop = (wsolaNextNomPos.toInt() - searchRadius - 4).coerceAtLeast(0)
        val actualDrop = rawDrop.coerceAtMost(inCount)
        if (actualDrop > 0) {
            compactInput(actualDrop)
            wsolaNextNomPos = (wsolaNextNomPos - actualDrop).coerceAtLeast(0.0)
        }

        val maxSearchEnd = wsolaNextNomPos.toInt() + searchRadius + wFrames + 16
        if (inCount < maxSearchEnd && !inEof) {
            fillInput(source, minTargetFrames = maxSearchEnd + hopOut)
        }

        val nomInt = wsolaNextNomPos.toInt()
        if (nomInt + wFrames > inCount) {
            if (inEof) {
                // Flush remaining overlap tail cleanly
                if (wsolaPrimed && midCount + hopOut <= MAX_BUFFER_FRAMES) {
                    System.arraycopy(wsolaOverlap, 0, midBuf, midCount * 2, hopOut * 2)
                    midCount += hopOut
                    wsolaOverlap.fill(0f)
                    wsolaPrimed = false
                }
                wsolaEof = true
            }
            return
        }

        val bestPos = if (!wsolaPrimed) {
            nomInt.coerceIn(0, inCount - wFrames)
        } else {
            findBestOverlapOffset(nomInt)
        }

        if (midCount + hopOut > MAX_BUFFER_FRAMES) return

        // Emit first half of Hann-windowed frame summed with previous second half
        if (!wsolaPrimed) {
            for (i in 0 until hopOut) {
                val w = hann[i]
                midBuf[(midCount + i) * 2] = inBuf[(bestPos + i) * 2] * w
                midBuf[(midCount + i) * 2 + 1] = inBuf[(bestPos + i) * 2 + 1] * w
            }
            wsolaPrimed = true
        } else {
            for (i in 0 until hopOut) {
                val w = hann[i]
                midBuf[(midCount + i) * 2] = wsolaOverlap[i * 2] + inBuf[(bestPos + i) * 2] * w
                midBuf[(midCount + i) * 2 + 1] = wsolaOverlap[i * 2 + 1] + inBuf[(bestPos + i) * 2 + 1] * w
            }
        }
        midCount += hopOut

        // Store second half windowed for overlap with the next frame
        for (i in 0 until hopOut) {
            val w = hann[hopOut + i]
            wsolaOverlap[i * 2] = inBuf[(bestPos + hopOut + i) * 2] * w
            wsolaOverlap[i * 2 + 1] = inBuf[(bestPos + hopOut + i) * 2 + 1] * w
        }

        wsolaNextNomPos += hopInNom
    }

    /** Normalized cross-correlation search around [nomStart] to pick the most phase-aligned splice. */
    private fun findBestOverlapOffset(nomStart: Int): Int {
        val maxStart = (inCount - wFrames).coerceAtLeast(0)
        val lo = (nomStart - searchRadius).coerceIn(0, maxStart)
        val hi = (nomStart + searchRadius).coerceIn(0, maxStart)
        if (lo >= hi) return lo

        val cmpFrames = min(hopOut, 256)
        var bestIdx = nomStart.coerceIn(lo, hi)
        var bestScore = Double.NEGATIVE_INFINITY
        var refEnergy = 0.0
        for (i in 0 until cmpFrames step 2) {
            val rl = wsolaOverlap[i * 2].toDouble()
            val rr = wsolaOverlap[i * 2 + 1].toDouble()
            refEnergy += rl * rl + rr * rr
        }
        if (refEnergy < 1e-8) return bestIdx

        var idx = lo
        while (idx <= hi) {
            var corr = 0.0
            var candEnergy = 0.0
            for (i in 0 until cmpFrames step 2) {
                val cl = inBuf[(idx + i) * 2].toDouble()
                val cr = inBuf[(idx + i) * 2 + 1].toDouble()
                corr += wsolaOverlap[i * 2] * cl + wsolaOverlap[i * 2 + 1] * cr
                candEnergy += cl * cl + cr * cr
            }
            val denom = sqrt(refEnergy * candEnergy) + 1e-9
            val score = corr / denom
            if (score > bestScore) {
                bestScore = score
                bestIdx = idx
            }
            idx += 2 // 2-frame stride halves CPU with identical perceived alignment
        }
        return bestIdx
    }

    private fun fillInput(source: PcmAudioSource, minTargetFrames: Int) {
        val target = minTargetFrames.coerceAtMost(MAX_BUFFER_FRAMES)
        while (inCount < target && !inEof) {
            val space = MAX_BUFFER_FRAMES - inCount
            if (space <= 0) break
            val ask = min(space, readScratch.size / 2)
            val got = source.readFrames(readScratch, ask)
            if (got <= 0) {
                inEof = true
                break
            }
            System.arraycopy(readScratch, 0, inBuf, inCount * 2, got * 2)
            inCount += got
        }
    }

    private fun compactInput(keepFrom: Int) {
        if (keepFrom <= 0) return
        if (keepFrom >= inCount) {
            inCount = 0
            variPos = 0.0
            return
        }
        val remaining = inCount - keepFrom
        System.arraycopy(inBuf, keepFrom * 2, inBuf, 0, remaining * 2)
        inCount = remaining
        variPos = (variPos - keepFrom).coerceAtLeast(0.0)
    }

    private fun compactMid(keepFrom: Int) {
        if (keepFrom <= 0) return
        if (keepFrom >= midCount) {
            midCount = 0
            midPos = 0.0
            return
        }
        val remaining = midCount - keepFrom
        System.arraycopy(midBuf, keepFrom * 2, midBuf, 0, remaining * 2)
        midCount = remaining
        midPos = (midPos - keepFrom).coerceAtLeast(0.0)
    }

    private fun catmullRom(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * (
            (2f * p1) +
                (-p0 + p2) * t +
                (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                (-p0 + 3f * p1 - 3f * p2 + p3) * t3
            )
    }

    private fun sanitize(v: Float): Float = if (v.isFinite()) v.coerceIn(-1.2f, 1.2f) else 0f

    companion object {
        private const val EPS = 0.002f
        private const val MAX_BUFFER_FRAMES = 16_384
    }
}
