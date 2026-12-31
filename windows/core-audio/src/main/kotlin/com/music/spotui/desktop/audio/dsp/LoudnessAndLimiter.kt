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

import com.music.spotui.desktop.domain.model.AudioPipelineConfig
import com.music.spotui.desktop.domain.model.LoudnessMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * ITU-R BS.1770 K-weighted integrated loudness meter (LUFS) ported from Spotishit's LoudnessMeter.java.
 */
class LoudnessMeter {
    private val presence = BiquadStage(2)
    private val highPass = BiquadStage(2)
    private val binEnergy = DoubleArray(BINS)
    private val binCount = IntArray(BINS)

    private var blocks = 0
    private var blockEnergy = 0.0
    private var blockFrames = 0
    private var blockSize = 17_640
    var measuredFrames: Long = 0L
        private set
    private var known = Float.NaN
    private var knownBlocks = -1

    fun setFormat(sampleRate: Int, channels: Int) {
        presence.setChannels(channels)
        highPass.setChannels(channels)
        FilterDesign.kWeighting(sampleRate.toDouble(), presence.k, highPass.k)
        blockSize = max(1, sampleRate * 2 / 5) // 400 ms blocks
    }

    fun clearFilters() {
        presence.clear()
        highPass.clear()
    }

    fun reset() {
        binEnergy.fill(0.0)
        binCount.fill(0)
        blocks = 0
        blockEnergy = 0.0
        blockFrames = 0
        measuredFrames = 0L
        knownBlocks = -1
        known = Float.NaN
    }

    fun add(frame: FloatArray, channels: Int) {
        var sum = 0.0
        val count = min(channels, 2)
        for (c in 0 until count) {
            val x = highPass.run(presence.run(frame[c].toDouble(), c), c)
            sum += x * x
        }
        if (channels == 1) sum *= 2.0
        blockEnergy += sum
        if (++blockFrames >= blockSize) {
            addBlock(blockEnergy / blockFrames)
            blockEnergy = 0.0
            blockFrames = 0
        }
        measuredFrames++
    }

    private fun addBlock(energy: Double) {
        if (energy <= 0.0) return
        val loudness = loudnessOf(energy)
        if (loudness < SILENCE_DB) return
        val bin = ((loudness - SILENCE_DB) / BIN_DB).toInt().coerceIn(0, BINS - 1)
        binEnergy[bin] += energy
        binCount[bin]++
        blocks++
    }

    fun currentLufs(): Float {
        if (blocks != knownBlocks) {
            knownBlocks = blocks
            known = if (blocks >= FEWEST_BLOCKS) integratedLufs() else Float.NaN
        }
        return known
    }

    fun integratedLufs(): Float {
        if (blocks == 0) return Float.NaN
        var total = 0.0
        for (e in binEnergy) total += e
        val gate = loudnessOf(total / blocks) - 10.0
        var loud = 0.0
        var kept = 0
        for (i in 0 until BINS) {
            if (binCount[i] == 0 || loudnessOf(binEnergy[i] / binCount[i]) < gate) continue
            loud += binEnergy[i]
            kept += binCount[i]
        }
        return if (kept == 0) Float.NaN else loudnessOf(loud / kept).toFloat()
    }

    private fun loudnessOf(energy: Double): Double = -0.691 + 10.0 * log10(energy)

    companion object {
        private const val BINS = 160
        private const val BIN_DB = 0.5
        private const val SILENCE_DB = -70.0
        private const val FEWEST_BLOCKS = 3
    }
}

/**
 * Full Spotishit Desktop DSP pipeline:
 * Stereo Float PCM -> Mono/Balance -> 10-Band EQ -> BassBoost -> EffectStage (24 scenes)
 * -> Loudness Levelling (slewed) & Preamp -> Compressor -> Peak Limiter (0.944 ceiling) -> Master Volume.
 *
 * Thread-safety: [updateConfig] can be called safely from the UI thread; the audio thread picks up
 * the volatile snapshot at the start of each buffer quantum without locking.
 */
class SoundPipeline(sampleRateHz: Int = 44_100, channels: Int = 2) {
    @Volatile
    private var pendingConfig: AudioPipelineConfig = AudioPipelineConfig()
    private var appliedConfig: AudioPipelineConfig? = null

    private var rate: Int = sampleRateHz
    private var channels: Int = channels
    private val frame = FloatArray(channels)

    private val equalizer = FilterBank(MAX_EQ_FILTERS, channels)
    private val equalizerBass = BassBoostProcessor()
    private val effects = EffectStage()
    val loudnessMeter = LoudnessMeter()

    private var mono = false
    private var leftGain = 1f
    private var rightGain = 1f
    private var preamp = 1f
    private var neutral = true

    // Smoothly slewed loudness & master volume gains
    private var loudnessGain = 1.0
    private var loudnessGoal = 1.0
    private var loudnessSlew = 1.0
    private var savedTrackLufs = Float.NaN
    private var savedAlbumLufs = Float.NaN

    private var masterVolume = 0.85
    private var masterStep = 1.0

    // Peak limiter envelope
    private var limiterEnvelope = 0.0
    private var limiterRelease = 0.999

    init {
        configureFormat(sampleRateHz, channels)
    }

    fun updateConfig(config: AudioPipelineConfig) {
        pendingConfig = config
    }

    fun configureFormat(sampleRateHz: Int, channelCount: Int) {
        rate = sampleRateHz.coerceAtLeast(8_000)
        channels = channelCount.coerceIn(1, 2)
        equalizer.setChannels(channels)
        loudnessMeter.setFormat(rate, channels)
        limiterRelease = exp(-1.0 / (0.12 * rate))
        loudnessSlew = 10.0.pow(6.0 / 20.0 / rate)
        masterStep = 1.0 / (0.04 * rate) // smooth 40ms volume ramp (zero zipper noise)
        appliedConfig = null
    }

    fun beginTrack(knownTrackLufs: Float? = null, knownAlbumLufs: Float? = null) {
        loudnessMeter.reset()
        savedTrackLufs = knownTrackLufs ?: Float.NaN
        savedAlbumLufs = knownAlbumLufs ?: Float.NaN
        val cfg = pendingConfig
        loudnessGoal = computeLoudnessGoal(cfg, Float.NaN)
        loudnessGain = loudnessGoal
    }

    fun clearState() {
        equalizer.clear()
        equalizerBass.reset()
        effects.clear()
        loudnessMeter.clearFilters()
        limiterEnvelope = 0.0
    }

    /** Processes [frameCount] interleaved stereo float frames in place. */
    fun processBuffer(interleaved: FloatArray, frameCount: Int) {
        val cfg = pendingConfig
        if (cfg !== appliedConfig) {
            applyConfig(cfg)
        }
        val targetVolume = cfg.masterVolume.coerceIn(0f, 1.25f).toDouble()
        val measuring = cfg.loudnessMode != LoudnessMode.OFF
        loudnessGoal = if (measuring) computeLoudnessGoal(cfg, loudnessMeter.currentLufs()) else 1.0

        val bypassAll = !measuring && neutral && !effects.isOn &&
            abs(loudnessGoal - 1.0) < 1e-4 && abs(loudnessGain - 1.0) < 1e-4 &&
            abs(masterVolume - targetVolume) < 1e-4 && abs(masterVolume - 1.0) < 1e-4

        if (bypassAll) return

        var idx = 0
        for (i in 0 until frameCount) {
            for (c in 0 until channels) {
                val raw = interleaved[idx + c]
                frame[c] = if (raw.isFinite()) raw else 0f
            }
            if (measuring) loudnessMeter.add(frame, channels)
            processSingleFrame()

            if (masterVolume < targetVolume) {
                masterVolume = min(targetVolume, masterVolume + masterStep)
            } else if (masterVolume > targetVolume) {
                masterVolume = max(targetVolume, masterVolume - masterStep)
            }
            val mv = masterVolume.toFloat()
            for (c in 0 until channels) {
                interleaved[idx + c] = (frame[c] * mv).coerceIn(-1f, 1f)
            }
            idx += channels
        }
    }

    private fun processSingleFrame() {
        if (channels >= 2 && (mono || leftGain != 1f || rightGain != 1f)) {
            var l = frame[0]
            var r = frame[1]
            if (mono) {
                val m = (l + r) * 0.5f
                l = m; r = m
            }
            frame[0] = l * leftGain
            frame[1] = r * rightGain
        }
        if (equalizer.count > 0) {
            for (c in 0 until channels) {
                frame[c] = equalizer.run(frame[c].toDouble(), c).toFloat()
            }
        }
        if (equalizerBass.active || effects.bass.active) {
            val afterGain = loudnessGain * preamp
            equalizerBass.setOutputGain(afterGain)
            effects.bass.setOutputGain(afterGain)
        }
        if (equalizerBass.active) equalizerBass.process(frame, min(channels, 2))
        if (effects.isOn) effects.run(frame, channels)

        // Slew loudness gain smoothly
        if (loudnessGain < loudnessGoal) {
            loudnessGain = min(loudnessGoal, loudnessGain * loudnessSlew)
        } else if (loudnessGain > loudnessGoal) {
            loudnessGain = max(loudnessGoal, loudnessGain / loudnessSlew)
        }

        val totalGain = (loudnessGain * preamp).toFloat()
        var peak = 0.0
        for (c in 0 until channels) {
            val s = frame[c] * totalGain
            frame[c] = s
            peak = max(peak, abs(s.toDouble()))
        }

        if (effects.compressor.active) {
            peak = effects.compressor.run(frame, channels, peak)
        }

        // Peak limiter (ceiling 0.944, matching Spotishit SoundProcessor.CEILING)
        limiterEnvelope = if (peak > limiterEnvelope) peak else limiterEnvelope * limiterRelease + peak * (1.0 - limiterRelease)
        if (limiterEnvelope > LIMITER_CEILING) {
            val scale = (LIMITER_CEILING / limiterEnvelope).toFloat()
            for (c in 0 until channels) frame[c] *= scale
        }
        for (c in 0 until channels) {
            frame[c] = frame[c].coerceIn(-1f, 1f)
        }
    }

    private fun applyConfig(cfg: AudioPipelineConfig) {
        appliedConfig = cfg
        mono = cfg.mono
        leftGain = if (cfg.balance > 0f) 1f - cfg.balance.coerceIn(0f, 1f) else 1f
        rightGain = if (cfg.balance < 0f) 1f + cfg.balance.coerceIn(-1f, 0f) else 1f

        equalizer.empty()
        val eq = cfg.equalizer
        if (eq.enabled && rate > 0) {
            for (i in EqualizerPresets.BAND_FREQUENCIES_HZ.indices) {
                if (equalizer.isFull()) break
                val db = eq.bandsDb[i].coerceIn(-12f, 12f)
                val freq = EqualizerPresets.BAND_FREQUENCIES_HZ[i].toDouble()
                if (abs(db) < 0.05f || freq >= rate * 0.45) continue
                FilterDesign.peaking(freq, db.toDouble(), 1.41, rate.toDouble(), equalizer.add())
            }
            if (eq.bassBoostDb <= -0.05f && !equalizer.isFull()) {
                FilterDesign.lowShelf(105.0, eq.bassBoostDb.toDouble(), rate.toDouble(), equalizer.add())
            }
        }
        equalizerBass.configure(if (eq.enabled) max(0f, eq.bassBoostDb) else 0f, rate)
        preamp = if (eq.enabled) 10.0.pow(eq.preampDb.coerceIn(-12f, 12f) / 20.0).toFloat() else 1f
        effects.configure(cfg.effect, rate)

        neutral = equalizer.count == 0 && !equalizerBass.active && !mono &&
            leftGain == 1f && rightGain == 1f && abs(preamp - 1f) < 1e-4f
    }

    private fun computeLoudnessGoal(cfg: AudioPipelineConfig, liveLufs: Float): Double {
        if (cfg.loudnessMode == LoudnessMode.OFF) return 1.0
        val sourceLufs = when (cfg.loudnessMode) {
            LoudnessMode.ALBUM -> when {
                !savedAlbumLufs.isNaN() -> savedAlbumLufs
                !savedTrackLufs.isNaN() -> savedTrackLufs
                else -> liveLufs
            }
            LoudnessMode.TRACK -> if (!savedTrackLufs.isNaN()) savedTrackLufs else liveLufs
            LoudnessMode.OFF -> Float.NaN
        }
        if (sourceLufs.isNaN()) return 1.0
        val deltaDb = (cfg.loudnessTarget.targetLufs - sourceLufs).coerceIn(-12f, 9f)
        return 10.0.pow(deltaDb / 20.0)
    }

    /** Evaluates the current 10-band EQ curve response (dB) at [frequencyHz] for the UI EQ graph. */
    fun eqResponseDb(frequencyHz: Double): Double {
        val cfg = pendingConfig
        if (!cfg.equalizer.enabled) return 0.0
        val temp = FilterBank(MAX_EQ_FILTERS, 1)
        for (i in EqualizerPresets.BAND_FREQUENCIES_HZ.indices) {
            val db = cfg.equalizer.bandsDb[i].coerceIn(-12f, 12f)
            val freq = EqualizerPresets.BAND_FREQUENCIES_HZ[i].toDouble()
            if (abs(db) < 0.05f || freq >= rate * 0.45) continue
            FilterDesign.peaking(freq, db.toDouble(), 1.41, rate.toDouble(), temp.add())
        }
        return temp.totalResponseDb(frequencyHz, rate.toDouble()) + cfg.equalizer.preampDb
    }

    companion object {
        private const val MAX_EQ_FILTERS = 11
        const val LIMITER_CEILING = 0.944
    }
}

/**
 * Lightweight 24-band real-time spectrum analyzer using a 1024-point Hann-windowed radix-2 FFT,
 * log-spaced frequency bands (45 Hz..15.5 kHz), perceptual dB scaling, and pink-noise tilt
 * compensation for the Now Playing beat visualizer. Zero allocations during [pushSamples].
 */
class BeatSpectrumAnalyzer(
    val bandCount: Int = 24,
    sampleRateHz: Int = 44_100,
) {
    private val ring = FloatArray(FFT_SIZE)
    private var ringWritePos = 0
    private val hannWindow = FloatArray(FFT_SIZE)
    private val bitReverse = IntArray(FFT_SIZE)
    private val cosTable = FloatArray(FFT_SIZE / 2)
    private val sinTable = FloatArray(FFT_SIZE / 2)
    private val fftRe = FloatArray(FFT_SIZE)
    private val fftIm = FloatArray(FFT_SIZE)
    private val bandLo = IntArray(bandCount)
    private val bandHi = IntArray(bandCount)
    private val smoothed = FloatArray(bandCount)

    init {
        val logN = 10 // 2^10 = 1024
        for (i in 0 until FFT_SIZE) {
            hannWindow[i] = (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
            var rev = 0
            var x = i
            for (b in 0 until logN) {
                rev = (rev shl 1) or (x and 1)
                x = x ushr 1
            }
            bitReverse[i] = rev
        }
        for (k in 0 until FFT_SIZE / 2) {
            val angle = -2.0 * PI * k / FFT_SIZE
            cosTable[k] = cos(angle).toFloat()
            sinTable[k] = sin(angle).toFloat()
        }

        val minFreq = 45.0
        val maxFreq = min(15_500.0, sampleRateHz * 0.45)
        val binHz = sampleRateHz.toDouble() / FFT_SIZE
        val maxBin = FFT_SIZE / 2 - 1
        for (b in 0 until bandCount) {
            val fLo = minFreq * (maxFreq / minFreq).pow(b.toDouble() / bandCount.coerceAtLeast(1))
            val fHi = minFreq * (maxFreq / minFreq).pow((b + 1).toDouble() / bandCount.coerceAtLeast(1))
            val lo = (fLo / binHz).toInt().coerceIn(1, maxBin)
            val hi = max(lo, (fHi / binHz).toInt().coerceIn(1, maxBin))
            bandLo[b] = lo
            bandHi[b] = hi
        }
    }

    /** Appends interleaved audio frames to the contiguous circular mono buffer (zero allocations). */
    fun pushSamples(
        interleaved: FloatArray,
        frameCount: Int,
        channels: Int,
        gainCompensation: Float = 1f,
    ) {
        if (frameCount <= 0) return
        val stride = channels.coerceAtLeast(1)
        var pos = ringWritePos
        for (i in 0 until frameCount) {
            val mono = if (stride >= 2) {
                (interleaved[i * stride] + interleaved[i * stride + 1]) * 0.5f
            } else {
                interleaved[i]
            }
            ring[pos] = mono * gainCompensation
            pos = (pos + 1) and (FFT_SIZE - 1)
        }
        ringWritePos = pos
    }

    /** Runs the 1024-point Hann-windowed FFT and returns normalized [0..1] smoothed bar heights. */
    fun computeBars(): FloatArray {
        var readPos = ringWritePos
        for (i in 0 until FFT_SIZE) {
            val j = bitReverse[i]
            fftRe[j] = ring[readPos] * hannWindow[i]
            fftIm[j] = 0f
            readPos = (readPos + 1) and (FFT_SIZE - 1)
        }

        var size = 2
        while (size <= FFT_SIZE) {
            val half = size ushr 1
            val step = FFT_SIZE / size
            var start = 0
            while (start < FFT_SIZE) {
                var k = 0
                for (i in 0 until half) {
                    val twiddleIdx = k * step
                    val wr = cosTable[twiddleIdx]
                    val wi = sinTable[twiddleIdx]
                    val evenIdx = start + i
                    val oddIdx = evenIdx + half
                    val or = fftRe[oddIdx]
                    val oi = fftIm[oddIdx]
                    val tr = wr * or - wi * oi
                    val ti = wr * oi + wi * or
                    fftRe[oddIdx] = fftRe[evenIdx] - tr
                    fftIm[oddIdx] = fftIm[evenIdx] - ti
                    fftRe[evenIdx] += tr
                    fftIm[evenIdx] += ti
                    k++
                }
                start += size
            }
            size = size shl 1
        }

        val out = FloatArray(bandCount)
        val normDenom = FFT_SIZE * 0.25f
        val tiltDenom = (bandCount - 1).coerceAtLeast(1).toFloat()
        for (b in 0 until bandCount) {
            val lo = bandLo[b]
            val hi = bandHi[b]
            var sumPower = 0f
            for (bin in lo..hi) {
                val re = fftRe[bin]
                val im = fftIm[bin]
                sumPower += re * re + im * im
            }
            val count = (hi - lo + 1).coerceAtLeast(1)
            val rms = sqrt(sumPower / count) / normDenom
            val db = 20f * log10(rms + 1e-6f)
            val tiltDb = (b.toFloat() / tiltDenom) * 14f
            val normalized = ((db + tiltDb - MIN_DB) / (MAX_DB - MIN_DB)).coerceIn(0f, 1f)
            val target = normalized.pow(1.15f)
            val prev = smoothed[b]
            val next = if (target > prev) prev + (target - prev) * ATTACK else prev * DECAY
            smoothed[b] = next
            out[b] = next
        }
        return out
    }

    /** Convenience wrapper for tests and one-shot calls. */
    fun analyze(
        interleaved: FloatArray,
        frameCount: Int,
        channels: Int,
        gainCompensation: Float = 1f,
    ): FloatArray {
        pushSamples(interleaved, frameCount, channels, gainCompensation)
        return computeBars()
    }

    fun reset() {
        smoothed.fill(0f)
        ring.fill(0f)
        ringWritePos = 0
    }

    companion object {
        const val FFT_SIZE = 1024
        private const val MIN_DB = -54f
        private const val MAX_DB = -6f
        private const val ATTACK = 0.68f
        private const val DECAY = 0.84f
    }
}
