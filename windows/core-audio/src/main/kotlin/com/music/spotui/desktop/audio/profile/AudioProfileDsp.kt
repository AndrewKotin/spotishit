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

package com.music.spotui.desktop.audio.profile

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin 16 kHz DSP feature extractor matching the preprocessing and edge descriptors of
 * `dok2d/Madok.Media`'s `tools/audio-profile/analyze.py` and Essentia's `TensorflowPredictEffnetDiscogs`.
 */
object AudioProfileDsp {

    const val SAMPLE_RATE = 16_000
    const val EFFNET_FFT = 512
    const val EFFNET_HOP = 256
    const val MEL_BANDS = 96
    const val PATCH_FRAMES = 128
    const val PATCH_HOP_FRAMES = 62 // ~0.992s hop at 16 kHz / 256

    private const val MAX_SPAN_SAMPLES = 300 * SAMPLE_RATE

    private val PITCH_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    // Krumhansl / EDMA major and minor pitch-class templates for key estimation.
    private val MAJOR_PROFILE = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR_PROFILE = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

    private val hann512 = hannWindow(512)
    private val hann1024 = hannWindow(1024)
    private val hann4096 = hannWindow(4096)
    private val melFilter96: Array<FloatArray> = buildMelFilterbank(EFFNET_FFT, SAMPLE_RATE, MEL_BANDS, 0.0, SAMPLE_RATE / 2.0)

    data class LoudnessTrimResult(
        val introSec: Double,
        val outroSec: Double,
        val lufs: Double,
        val spread: Double,
        val startSample: Int,
        val endSample: Int,
        val startLu: Double,
        val startSpread: Double,
        val endLu: Double,
        val endSpread: Double,
    )

    data class RhythmResult(
        val bpm: Double,
        val confidence: Double,
        val onsets: Double,
        val percival: Double,
        val cycles: List<List<Double>>,
    )

    /**
     * Extracts `[patchCount, 128, 96]` log-mel patches (`log10(10000 * mel + 1)`) for
     * `discogs-effnet-bsdynamic-1.onnx`. Long tracks are sampled across up to 3 spans.
     */
    fun extractEffnetPatches(audio: FloatArray): Pair<Int, FloatArray> {
        if (audio.size < EFFNET_FFT) return 0 to FloatArray(0)

        val spanCount = min(3, (audio.size + MAX_SPAN_SAMPLES - 1) / MAX_SPAN_SAMPLES)
        val spanWidth = min(MAX_SPAN_SAMPLES, audio.size / spanCount)
        val patchLists = ArrayList<FloatArray>()

        val real = DoubleArray(EFFNET_FFT)
        val imag = DoubleArray(EFFNET_FFT)
        val power = DoubleArray(EFFNET_FFT / 2 + 1)

        for (s in 0 until spanCount) {
            val offset = if (spanCount == 1) 0 else ((audio.size - spanWidth).toLong() * s / (spanCount - 1)).toInt()
            val spanFrames = 1 + (spanWidth - EFFNET_FFT) / EFFNET_HOP
            if (spanFrames <= 0) continue

            val melSpec = FloatArray(spanFrames * MEL_BANDS)
            for (f in 0 until spanFrames) {
                val base = offset + f * EFFNET_HOP
                for (i in 0 until EFFNET_FFT) {
                    real[i] = audio[base + i].toDouble() * hann512[i]
                    imag[i] = 0.0
                }
                fft(real, imag)
                for (k in 0..EFFNET_FFT / 2) {
                    power[k] = real[k] * real[k] + imag[k] * imag[k]
                }
                val rowOff = f * MEL_BANDS
                for (m in 0 until MEL_BANDS) {
                    val weights = melFilter96[m]
                    var sum = 0.0
                    for (k in weights.indices) {
                        val w = weights[k]
                        if (w != 0f) sum += power[k] * w.toDouble()
                    }
                    melSpec[rowOff + m] = log10(10_000.0 * sum + 1.0).toFloat()
                }
            }

            if (spanFrames < PATCH_FRAMES) {
                val patch = FloatArray(PATCH_FRAMES * MEL_BANDS)
                System.arraycopy(melSpec, 0, patch, 0, melSpec.size)
                patchLists.add(patch)
            } else {
                var startFrame = 0
                while (startFrame + PATCH_FRAMES <= spanFrames) {
                    val patch = FloatArray(PATCH_FRAMES * MEL_BANDS)
                    System.arraycopy(melSpec, startFrame * MEL_BANDS, patch, 0, patch.size)
                    patchLists.add(patch)
                    startFrame += PATCH_HOP_FRAMES
                }
            }
        }

        val count = patchLists.size
        val packed = FloatArray(count * PATCH_FRAMES * MEL_BANDS)
        for (i in patchLists.indices) {
            System.arraycopy(patchLists[i], 0, packed, i * PATCH_FRAMES * MEL_BANDS, PATCH_FRAMES * MEL_BANDS)
        }
        return count to packed
    }

    /**
     * Computes 100 ms momentary & 3 s short-term loudness @ 16 kHz, trims leading/trailing
     * silence, and computes edge loudness/spread stats.
     */
    fun analyzeLoudnessAndTrim(audio: FloatArray): LoudnessTrimResult {
        val hop = SAMPLE_RATE / 10 // 100 ms = 1600 samples
        val slots = audio.size / hop
        if (slots < 4) {
            val dur = audio.size.toDouble() / SAMPLE_RATE
            return LoudnessTrimResult(0.0, 0.0, -70.0, 0.0, 0, audio.size, -70.0, 0.0, -70.0, 0.0)
        }

        // Compute mean square per 100 ms slot (with simple pre-emphasis high-pass weight).
        val slotMs = DoubleArray(slots)
        var prevX = 0.0
        for (s in 0 until slots) {
            val start = s * hop
            var sum = 0.0
            for (i in 0 until hop) {
                val x = audio[start + i].toDouble()
                val hp = x - 0.85 * prevX
                prevX = x
                val w = 0.35 * x + 0.65 * hp
                sum += w * w
            }
            slotMs[s] = sum / hop
        }

        // 400 ms momentary loudness (4 slots) and 3 s short-term (30 slots)
        val momentary = DoubleArray(slots) { -120.7 }
        val shortTerm = DoubleArray(slots) { -120.7 }
        var sum4 = 0.0
        var sum30 = 0.0
        for (s in 0 until slots) {
            sum4 += slotMs[s]
            if (s >= 4) sum4 -= slotMs[s - 4]
            val n4 = min(4, s + 1)
            val mDb = if (sum4 > 1e-12) -0.691 + 10.0 * log10(sum4 / n4) else -120.7
            momentary[s] = mDb.coerceAtLeast(-120.7)

            sum30 += slotMs[s]
            if (s >= 30) sum30 -= slotMs[s - 30]
            val n30 = min(30, s + 1)
            val stDb = if (sum30 > 1e-12) -0.691 + 10.0 * log10(sum30 / n30) else -120.7
            shortTerm[s] = stDb.coerceAtLeast(-120.7)
        }

        // Integrated loudness: absolute gate -70 LUFS, then relative gate -10 LU.
        val absGated = momentary.filter { it > -70.0 }
        val lufs = if (absGated.isEmpty()) {
            -70.0
        } else {
            val absMean = absGated.map { Math.pow(10.0, (it + 0.691) / 10.0) }.average()
            val relGate = -0.691 + 10.0 * log10(max(absMean, 1e-12)) - 10.0
            val relGated = absGated.filter { it >= relGate }
            if (relGated.isEmpty()) {
                -0.691 + 10.0 * log10(max(absMean, 1e-12))
            } else {
                val relMean = relGated.map { Math.pow(10.0, (it + 0.691) / 10.0) }.average()
                (-0.691 + 10.0 * log10(max(relMean, 1e-12))).coerceIn(-120.0, 20.0)
            }
        }

        val threshold = max(-70.0, max(min(-50.0, lufs - 5.0), lufs - 28.0))
        val firstActive = momentary.indexOfFirst { it > threshold }.let { if (it < 0) 0 else it }
        val lastActive = momentary.indexOfLast { it > threshold }.let { if (it < 0) slots - 1 else it }
        val firstSlot = max(0, firstActive - 3)
        val lastSlot = min(slots, lastActive + 1)
        val startSample = (firstSlot * hop).coerceIn(0, audio.size)
        val endSample = (lastSlot * hop).coerceIn(startSample, audio.size)

        val shortSlice = if (firstSlot + 29 < lastSlot) shortTerm.copyOfRange(firstSlot + 29, lastSlot) else shortTerm.copyOfRange(firstSlot, lastSlot)
        val spread = spreadP10P90(shortSlice)

        val edgeSlots = 200 // 20 s
        val startMoments = momentary.copyOfRange(firstSlot, min(lastSlot, firstSlot + edgeSlots))
        val endMoments = momentary.copyOfRange(max(firstSlot, lastSlot - edgeSlots), lastSlot)

        return LoudnessTrimResult(
            introSec = rnd(startSample.toDouble() / SAMPLE_RATE),
            outroSec = rnd((audio.size - endSample).toDouble() / SAMPLE_RATE),
            lufs = rnd(lufs),
            spread = rnd(spread),
            startSample = startSample,
            endSample = endSample,
            startLu = rnd(medianAudible(startMoments, lufs)),
            startSpread = rnd(spreadP10P90(startMoments)),
            endLu = rnd(medianAudible(endMoments, lufs)),
            endSpread = rnd(spreadP10P90(endMoments)),
        )
    }

    /** Computes 4-band relative energy distribution `(20..180, 180..800, 800..2500, 2500..7900 Hz)`. */
    fun computeBands(audio: FloatArray): List<Double> {
        val n = 1024
        val numFrames = audio.size / n
        if (numFrames <= 0) return listOf(0.0, 0.0, 0.0, 0.0)

        val freqStep = SAMPLE_RATE.toDouble() / n
        val bRanges = arrayOf(20.0 to 180.0, 180.0 to 800.0, 800.0 to 2500.0, 2500.0 to 7900.0)
        val frameTotals = DoubleArray(numFrames)
        val frameBands = Array(4) { DoubleArray(numFrames) }

        val real = DoubleArray(n)
        val imag = DoubleArray(n)
        val power = DoubleArray(n / 2 + 1)

        for (f in 0 until numFrames) {
            val base = f * n
            for (i in 0 until n) {
                real[i] = audio[base + i].toDouble() * hann1024[i]
                imag[i] = 0.0
            }
            fft(real, imag)
            var total = 0.0
            for (k in 0..n / 2) {
                val p = real[k] * real[k] + imag[k] * imag[k]
                power[k] = p
                total += p
            }
            frameTotals[f] = total
            for (b in 0 until 4) {
                val (lo, hi) = bRanges[b]
                var bs = 0.0
                for (k in 0..n / 2) {
                    val freq = k * freqStep
                    if (freq >= lo && freq < hi) bs += power[k]
                }
                frameBands[b][f] = bs
            }
        }

        val med = median(frameTotals)
        val keepThresh = med * 0.05
        var kept = 0
        val sums = DoubleArray(4)
        for (f in 0 until numFrames) {
            val tot = frameTotals[f]
            if (tot <= keepThresh || tot <= 1e-12) continue
            kept++
            for (b in 0 until 4) {
                sums[b] += frameBands[b][f] / tot
            }
        }
        if (kept == 0) return listOf(0.0, 0.0, 0.0, 0.0)
        return List(4) { b -> rnd(sums[b] / kept) }
    }

    /**
     * Positive log-spectral-flux onset detector @ 200 Hz (512-pt Hann FFT, hop 80) +
     * autocorrelation cycle peaks (`lag 53..220` -> 54..226 BPM) matching Madok.Media.
     */
    fun computeRhythm(audio: FloatArray, includeCycles: Boolean): RhythmResult {
        val win = 512
        val hop = 80 // 200 Hz flux rate
        if (audio.size < 6 * SAMPLE_RATE || audio.size < win + hop * 8) {
            return RhythmResult(0.0, 0.0, 0.0, 0.0, emptyList())
        }
        val numFrames = 1 + (audio.size - win) / hop
        val bins = win / 2
        val mags = Array(numFrames) { DoubleArray(bins) }
        val real = DoubleArray(win)
        val imag = DoubleArray(win)

        var allSampleCount = 0
        for (f in 0 until numFrames) {
            val base = f * hop
            for (i in 0 until win) {
                real[i] = audio[base + i].toDouble() * hann512[i]
                imag[i] = 0.0
            }
            fft(real, imag)
            val row = mags[f]
            for (k in 0 until bins) {
                val rk = real[k + 1]
                val ik = imag[k + 1]
                row[k] = sqrt(rk * rk + ik * ik)
            }
            allSampleCount += bins
        }

        // Subsample magnitude values for fast 95th percentile normalization.
        val sampleStep = max(1, allSampleCount / 4096)
        val sampled = ArrayList<Double>(4200)
        var counter = 0
        for (f in 0 until numFrames) {
            val row = mags[f]
            for (k in 0 until bins) {
                if (counter++ % sampleStep == 0) sampled.add(row[k])
            }
        }
        val p95 = percentile(sampled.toDoubleArray(), 95.0) + 1e-8
        val scale = 100.0 / p95
        for (f in 0 until numFrames) {
            val row = mags[f]
            for (k in 0 until bins) {
                row[k] = ln(1.0 + row[k] * scale)
            }
        }

        val fluxLen = numFrames - 2
        val flux = DoubleArray(fluxLen)
        for (f in 0 until fluxLen) {
            val prev = mags[f]
            val next = mags[f + 2]
            var sum = 0.0
            for (k in 0 until bins) {
                val diff = next[k] - prev[k]
                if (diff > 0.0) sum += diff
            }
            flux[f] = sum / bins
        }

        // Remove slow moving average (101 samples ~ 0.5 s).
        val halfWin = 50
        val prefix = DoubleArray(fluxLen + 1)
        for (i in 0 until fluxLen) prefix[i + 1] = prefix[i] + flux[i]
        val centered = DoubleArray(fluxLen)
        for (i in 0 until fluxLen) {
            val l = max(0, i - halfWin)
            val r = min(fluxLen, i + halfWin + 1)
            centered[i] = flux[i] - (prefix[r] - prefix[l]) / (r - l)
        }

        // Onset peak counting (adaptive local threshold with 60 ms refractory period = 12 hops).
        var maxFlux = 0.0
        for (v in centered) if (v > maxFlux) maxFlux = v
        val onsetThresh = max(0.015, maxFlux * 0.22)
        var onsets = 0
        var lastOnset = -12
        for (i in 1 until fluxLen - 1) {
            if (i - lastOnset < 12) continue
            val v = centered[i]
            if (v > onsetThresh && v > centered[i - 1] && v >= centered[i + 1]) {
                onsets++
                lastOnset = i
            }
        }
        val durationSec = max(0.1, audio.size.toDouble() / SAMPLE_RATE)
        val onsetRate = rnd(onsets / durationSec)

        // FFT-based autocorrelation of centered onset flux.
        var fftSize = 1
        while (fftSize < fluxLen * 2) fftSize = fftSize shl 1
        fftSize = max(512, fftSize)
        val acReal = DoubleArray(fftSize)
        val acImag = DoubleArray(fftSize)
        System.arraycopy(centered, 0, acReal, 0, fluxLen)
        fft(acReal, acImag)
        for (i in 0 until fftSize) {
            acReal[i] = acReal[i] * acReal[i] + acImag[i] * acImag[i]
            acImag[i] = 0.0
        }
        ifft(acReal, acImag)
        val ac0 = acReal[0] + 1e-12
        val maxLag = min(222, acReal.size)
        val ac = DoubleArray(maxLag) { i -> acReal[i] / ac0 }

        val peaks = ArrayList<Pair<Int, Double>>()
        for (i in 53 until min(220, maxLag - 1)) {
            if (ac[i] > ac[i - 1] && ac[i] >= ac[i + 1] && ac[i] > 0.025) {
                peaks.add(i to ac[i])
            }
        }
        peaks.sortByDescending { it.second }
        val topPeaks = peaks.take(6)

        val cycles = ArrayList<List<Double>>(topPeaks.size)
        for ((i, b) in topPeaks) {
            val a = ac[i - 1]
            val c = ac[i + 1]
            val denom = a - 2.0 * b + c
            val lag = if (denom != 0.0) i + (0.5 * (a - c) / denom).coerceIn(-0.5, 0.5) else i.toDouble()
            val bpm = (12_000.0 / lag).coerceIn(30.0, 300.0)
            cycles.add(listOf(rnd(bpm), rnd(b.coerceIn(0.0, 1.0))))
        }

        val bestCycle = cycles.firstOrNull()
        val bpm = bestCycle?.get(0) ?: 0.0
        val bestStrength = bestCycle?.get(1) ?: 0.0
        val confidence = rnd((bestStrength * 3.0).coerceIn(0.0, 5.0))
        val percival = if (includeCycles) {
            cycles.firstOrNull { it[0] in 90.0..185.0 && it[1] >= bestStrength * 0.65 }?.get(0) ?: bpm
        } else 0.0

        return RhythmResult(
            bpm = bpm,
            confidence = confidence,
            onsets = onsetRate,
            percival = percival,
            cycles = if (includeCycles) cycles else emptyList(),
        )
    }

    /** Estimates musical key/scale using a 4096-pt Hann chromagram correlated with major/minor templates. */
    fun estimateKey(audio: FloatArray): Triple<String, String, Double> {
        val n = 4096
        val hop = 2048
        if (audio.size < n) return Triple("", "", 0.0)

        val chroma = DoubleArray(12)
        val real = DoubleArray(n)
        val imag = DoubleArray(n)
        val freqStep = SAMPLE_RATE.toDouble() / n
        val frames = 1 + (audio.size - n) / hop

        for (f in 0 until frames) {
            val base = f * hop
            for (i in 0 until n) {
                real[i] = audio[base + i].toDouble() * hann4096[i]
                imag[i] = 0.0
            }
            fft(real, imag)
            for (k in 1 until n / 2) {
                val freq = k * freqStep
                if (freq < 65.0 || freq > 2100.0) continue
                val mag = sqrt(real[k] * real[k] + imag[k] * imag[k])
                val midi = 69.0 + 12.0 * log2(freq / 440.0)
                val pc = ((round(midi).toInt() % 12) + 12) % 12
                chroma[pc] += mag
            }
        }

        val total = chroma.sum()
        if (total <= 1e-9) return Triple("", "", 0.0)

        var bestKey = ""
        var bestScale = ""
        var bestCorr = -1.0
        for (root in 0 until 12) {
            val majCorr = pearsonRotated(chroma, MAJOR_PROFILE, root)
            if (majCorr > bestCorr) {
                bestCorr = majCorr
                bestKey = PITCH_NAMES[root]
                bestScale = "major"
            }
            val minCorr = pearsonRotated(chroma, MINOR_PROFILE, root)
            if (minCorr > bestCorr) {
                bestCorr = minCorr
                bestKey = PITCH_NAMES[root]
                bestScale = "minor"
            }
        }
        return Triple(bestKey, bestScale, rnd(bestCorr.coerceIn(0.0, 1.0)))
    }

    private fun pearsonRotated(chroma: DoubleArray, template: DoubleArray, root: Int): Double {
        var meanX = 0.0
        var meanY = 0.0
        for (i in 0 until 12) {
            meanX += chroma[(i + root) % 12]
            meanY += template[i]
        }
        meanX /= 12.0
        meanY /= 12.0
        var num = 0.0
        var denX = 0.0
        var denY = 0.0
        for (i in 0 until 12) {
            val dx = chroma[(i + root) % 12] - meanX
            val dy = template[i] - meanY
            num += dx * dy
            denX += dx * dx
            denY += dy * dy
        }
        val denom = sqrt(denX * denY)
        return if (denom > 1e-12) num / denom else 0.0
    }

    private fun buildMelFilterbank(
        fftSize: Int,
        sampleRate: Int,
        nMels: Int,
        fMin: Double,
        fMax: Double,
    ): Array<FloatArray> {
        fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
        fun melToHz(mel: Double): Double = 700.0 * (Math.pow(10.0, mel / 2595.0) - 1.0)

        val melMin = hzToMel(fMin)
        val melMax = hzToMel(fMax)
        val points = DoubleArray(nMels + 2) { i -> melToHz(melMin + (melMax - melMin) * i / (nMels + 1)) }
        val bins = fftSize / 2 + 1
        val freqStep = sampleRate.toDouble() / fftSize

        return Array(nMels) { m ->
            val left = points[m]
            val center = points[m + 1]
            val right = points[m + 2]
            val norm = 2.0 / max(1e-6, right - left) // Slaney area normalization
            val row = FloatArray(bins)
            for (k in 0 until bins) {
                val freq = k * freqStep
                val w = when {
                    freq >= left && freq <= center -> (freq - left) / max(1e-6, center - left)
                    freq > center && freq <= right -> (right - freq) / max(1e-6, right - center)
                    else -> 0.0
                }
                row[k] = (w * norm).toFloat()
            }
            row
        }
    }

    private fun hannWindow(n: Int): DoubleArray = DoubleArray(n) { i ->
        0.5 * (1.0 - cos(2.0 * PI * i / (n - 1)))
    }

    private fun medianAudible(values: DoubleArray, fallback: Double): Double {
        val audible = values.filter { it > -70.0 }
        return if (audible.isEmpty()) fallback else median(audible.toDoubleArray())
    }

    private fun spreadP10P90(values: DoubleArray): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.clone().apply { sort() }
        val p10 = percentileSorted(sorted, 10.0)
        val p90 = percentileSorted(sorted, 90.0)
        return (p90 - p10).coerceAtLeast(0.0)
    }

    private fun median(values: DoubleArray): Double = percentile(values, 50.0)

    private fun percentile(values: DoubleArray, p: Double): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.clone().apply { sort() }
        return percentileSorted(sorted, p)
    }

    private fun percentileSorted(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val pos = (p / 100.0) * (sorted.size - 1)
        val lo = pos.toInt().coerceIn(0, sorted.lastIndex)
        val hi = min(sorted.lastIndex, lo + 1)
        val frac = pos - lo
        return sorted[lo] * (1.0 - frac) + sorted[hi] * frac
    }

    private fun rnd(v: Double): Double = if (v.isFinite()) round(v * 10_000.0) / 10_000.0 else 0.0

    /** In-place iterative radix-2 Cooley-Tukey FFT. Length must be a power of 2. */
    internal fun fft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val angle = -2.0 * PI / len
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextR
                }
                i += len
            }
            len = len shl 1
        }
    }

    internal fun ifft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        for (i in 0 until n) imag[i] = -imag[i]
        fft(real, imag)
        val inv = 1.0 / n
        for (i in 0 until n) {
            real[i] *= inv
            imag[i] = -imag[i] * inv
        }
    }
}
