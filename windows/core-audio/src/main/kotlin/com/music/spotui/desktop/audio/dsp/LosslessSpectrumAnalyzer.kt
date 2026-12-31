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
import kotlin.math.sqrt

enum class LosslessVerdict(val label: String) {
    ANALYZING("Анализ спектра…"),
    TRUE_LOSSLESS("Настоящий Lossless (> 18.5 кГц)"),
    HIGH_BITRATE("Высокий битрейт (~17–18 кГц)"),
    LOSSY_SHELF("Сжатый поток / апконверт (≤ 16 кГц)"),
}

data class LosslessAnalysisResult(
    val verdict: LosslessVerdict,
    val estimatedCutoffKhz: Float,
    val analyzedSeconds: Float,
)

/**
 * Lightweight real-time Goertzel high-frequency energy analyzer for stereo float PCM.
 * Probes reference energy (10–14 kHz) alongside upper bands (14–16, 16–18, 18.5–20.5 kHz)
 * across non-silent frames to detect genuine lossless content versus lossy shelves/upconverts.
 */
class LosslessSpectrumAnalyzer(
    private val sampleRateHz: Int = 44_100,
) {
    private class BandProbe(frequenciesHz: DoubleArray, sampleRateHz: Int) {
        val coeffs = DoubleArray(frequenciesHz.size) { i ->
            val omega = 2.0 * PI * frequenciesHz[i] / sampleRateHz.toDouble()
            2.0 * cos(omega)
        }
        var totalEnergy: Double = 0.0
    }

    private val refBand = BandProbe(doubleArrayOf(10_500.0, 12_000.0, 13_500.0), sampleRateHz)
    private val midHighBand = BandProbe(doubleArrayOf(14_800.0, 15_600.0), sampleRateHz)
    private val upperBand = BandProbe(doubleArrayOf(16_600.0, 17_400.0), sampleRateHz)
    private val airBand = BandProbe(doubleArrayOf(18_800.0, 19_500.0, 20_200.0), sampleRateHz)

    private var activeFrames: Long = 0L
    private var maxDb1416: Double = -120.0
    private var maxDb1618: Double = -120.0
    private var maxDb1820: Double = -120.0

    @Volatile
    private var latestResult = LosslessAnalysisResult(
        verdict = LosslessVerdict.ANALYZING,
        estimatedCutoffKhz = 0f,
        analyzedSeconds = 0f,
    )

    fun reset() {
        refBand.totalEnergy = 0.0
        midHighBand.totalEnergy = 0.0
        upperBand.totalEnergy = 0.0
        airBand.totalEnergy = 0.0
        activeFrames = 0L
        maxDb1416 = -120.0
        maxDb1618 = -120.0
        maxDb1820 = -120.0
        latestResult = LosslessAnalysisResult(LosslessVerdict.ANALYZING, 0f, 0f)
    }

    fun analyze(interleavedStereo: FloatArray, frameCount: Int) {
        if (frameCount < 64) return
        var sumSq = 0.0
        val count = frameCount.coerceAtMost(interleavedStereo.size / 2)
        for (i in 0 until count) {
            val mono = 0.5 * (interleavedStereo[i * 2] + interleavedStereo[i * 2 + 1])
            sumSq += mono * mono
        }
        val rms = sqrt(sumSq / count)
        // Skip silence / very quiet intros (-45 dBFS ≈ 0.0056)
        if (rms < 0.0056) return

        val refE = evalBand(refBand, interleavedStereo, count)
        val e1416 = evalBand(midHighBand, interleavedStereo, count)
        val e1618 = evalBand(upperBand, interleavedStereo, count)
        val e1820 = evalBand(airBand, interleavedStereo, count)

        refBand.totalEnergy += refE
        midHighBand.totalEnergy += e1416
        upperBand.totalEnergy += e1618
        airBand.totalEnergy += e1820
        activeFrames += count

        val safeRef = (refE + 1e-12)
        val rel1416 = 10.0 * log10((e1416 + 1e-12) / safeRef)
        val rel1618 = 10.0 * log10((e1618 + 1e-12) / safeRef)
        val rel1820 = 10.0 * log10((e1820 + 1e-12) / safeRef)

        if (refE > 1e-5) {
            if (rel1416 > maxDb1416) maxDb1416 = rel1416
            if (rel1618 > maxDb1618) maxDb1618 = rel1618
            if (rel1820 > maxDb1820) maxDb1820 = rel1820
        }

        latestResult = computeVerdict()
    }

    fun result(): LosslessAnalysisResult = latestResult

    private fun computeVerdict(): LosslessAnalysisResult {
        val analyzedSec = activeFrames.toFloat() / sampleRateHz.toFloat()
        if (analyzedSec < 1.5f || refBand.totalEnergy < 1e-4) {
            return LosslessAnalysisResult(LosslessVerdict.ANALYZING, 0f, analyzedSec)
        }
        val avgRef = refBand.totalEnergy + 1e-12
        val avg1416 = 10.0 * log10((midHighBand.totalEnergy + 1e-12) / avgRef)
        val avg1618 = 10.0 * log10((upperBand.totalEnergy + 1e-12) / avgRef)
        val avg1820 = 10.0 * log10((airBand.totalEnergy + 1e-12) / avgRef)

        val eff1416 = maxOf(avg1416, maxDb1416 - 4.0)
        val eff1618 = maxOf(avg1618, maxDb1618 - 4.0)
        val eff1820 = maxOf(avg1820, maxDb1820 - 4.0)

        return when {
            eff1820 > -28.0 -> LosslessAnalysisResult(LosslessVerdict.TRUE_LOSSLESS, 20.0f, analyzedSec)
            eff1618 > -28.0 -> LosslessAnalysisResult(LosslessVerdict.HIGH_BITRATE, 17.5f, analyzedSec)
            eff1416 > -28.0 -> LosslessAnalysisResult(LosslessVerdict.LOSSY_SHELF, 15.5f, analyzedSec)
            else -> LosslessAnalysisResult(LosslessVerdict.LOSSY_SHELF, 14.0f, analyzedSec)
        }
    }

    private fun evalBand(band: BandProbe, interleavedStereo: FloatArray, frameCount: Int): Double {
        var total = 0.0
        for (coeff in band.coeffs) {
            var s1 = 0.0
            var s2 = 0.0
            for (i in 0 until frameCount) {
                val x = 0.5 * (interleavedStereo[i * 2] + interleavedStereo[i * 2 + 1])
                val s0 = x + coeff * s1 - s2
                s2 = s1
                s1 = s0
            }
            val power = (s1 * s1 + s2 * s2 - coeff * s1 * s2).coerceAtLeast(0.0)
            total += power / (frameCount.toDouble() * frameCount.toDouble())
        }
        return total / band.coeffs.size
    }
}
