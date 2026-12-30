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

import com.music.spotui.desktop.domain.model.SoundEffectConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tanh

/** 10-band equalizer center frequencies and 16 built-in presets matching Spotishit Android. */
object EqualizerPresets {
    val BAND_FREQUENCIES_HZ = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    val BAND_LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

    data class Preset(val name: String, val hint: String, val bandsDb: List<Float>, val bassBoostDb: Float = 0f)

    val ALL: List<Preset> = listOf(
        Preset("Flat", "Untouched sound", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
        Preset("Bass boost", "More low end", listOf(2.5f, 5.5f, 4.5f, 1f, -1f, -0.5f, 0f, 0f, 0.5f, 0.5f), bassBoostDb = 12f),
        Preset("Bass reducer", "Less boom", listOf(-6f, -5f, -4f, -2f, -0.5f, 0f, 0f, 0f, 0f, 0f)),
        Preset("Treble boost", "More sparkle", listOf(0f, 0f, 0f, 0f, 0f, 0.5f, 2f, 3.5f, 5f, 6f)),
        Preset("Treble reducer", "Softer highs", listOf(0f, 0f, 0f, 0f, 0f, -0.5f, -2f, -3.5f, -5f, -6f)),
        Preset("Vocal", "Clearer voices", listOf(-2f, -2f, -1f, 0.5f, 2.5f, 3.5f, 3.5f, 2f, 0.5f, -1f)),
        Preset("Rock", "Punchy and bright", listOf(4.5f, 3.5f, 2f, 0f, -1f, -0.5f, 1f, 2.5f, 3.5f, 4f)),
        Preset("Pop", "Bright mids", listOf(-1f, 0f, 1.5f, 3f, 3.5f, 2.5f, 1f, 0f, 0.5f, 1f)),
        Preset("Hip-hop", "Deep bass, crisp hats", listOf(5f, 4.5f, 3f, 1f, -0.5f, -0.5f, 0.5f, 0.5f, 1.5f, 2f)),
        Preset("Electronic", "Big lows and highs", listOf(4.5f, 4f, 2f, 0f, -1.5f, 0f, 0.5f, 2f, 3.5f, 4.5f)),
        Preset("Acoustic", "Warm and natural", listOf(3f, 2.5f, 1.5f, 0.5f, 1f, 1f, 2f, 2.5f, 2.5f, 1.5f)),
        Preset("Classical", "Wide and airy", listOf(3.5f, 3f, 2f, 1f, -0.5f, -0.5f, 0f, 1.5f, 2.5f, 3f)),
        Preset("Jazz", "Smooth and round", listOf(3f, 2f, 1f, 1.5f, -1f, -1f, 0f, 1f, 2f, 3f)),
        Preset("Loudness", "Full sound at low volume", listOf(5f, 4f, 2f, 0f, -1f, -1f, 0f, 1.5f, 3.5f, 4.5f)),
        Preset("Late night", "Gentle, no harsh peaks", listOf(-3f, -2f, -1f, 0f, 1f, 1.5f, 1f, 0f, -1.5f, -2.5f)),
        Preset("Small speakers", "Fuller on laptop speakers", listOf(-4f, -2f, 1.5f, 3f, 2.5f, 1.5f, 1f, 1.5f, 2f, 1f)),
    )

    fun byName(name: String): Preset? = ALL.firstOrNull { it.name.equals(name, ignoreCase = true) }
}

/** All 24 built-in Spotishit sound effect scenes, ported verbatim from SoundScenes.java. */
object SoundScenes {
    data class Scene(val name: String, val hint: String, val config: SoundEffectConfig)

    private fun scene(
        name: String,
        hint: String,
        reverb: Float = 0f,
        room: Float = 0f,
        compress: Float = 0f,
        width: Float = 0f,
        crossfeed: Float = 0f,
        pan: Float = 0f,
        lowpass: Float = 0f,
        highpass: Float = 0f,
        vocal: Float = 0f,
        bass: Float = 0f,
        drive: Float = 0f,
        speed: Float = 0f,
        semitones: Float = 0f,
        linked: Boolean = false,
    ) = Scene(
        name = name,
        hint = hint,
        config = SoundEffectConfig(
            sceneName = name,
            reverbMix = reverb,
            reverbRoom = room,
            compressor = compress,
            stereoWidth = width,
            crossfeed = crossfeed,
            panSpeedHz = pan,
            lowPassHz = lowpass,
            highPassHz = highpass,
            vocalRemover = vocal,
            bassBoostDb = bass,
            drive = drive,
            speed = speed,
            semitones = semitones,
            linkedPitch = linked,
        ),
    )

    val OFF = Scene("Off", "Original unaltered audio", SoundEffectConfig.OFF)

    val ALL: List<Scene> = listOf(
        OFF,
        scene("Slowed + reverb", "Slower, deeper and dreamy", reverb = 0.34f, room = 0.8f, lowpass = 9000f, speed = 0.85f, linked = true),
        scene("Nightcore", "Faster and higher", speed = 1.25f, linked = true),
        scene("Night mode", "Quiet parts louder, loud parts softer", compress = 1f),
        scene("8D audio", "Music circles around your head", reverb = 0.16f, room = 0.5f, pan = 0.11f),
        scene("Sped up", "A little faster and brighter", speed = 1.15f, linked = true),
        scene("Concert hall", "Big live space", reverb = 0.4f, room = 0.9f, width = 0.3f),
        scene("Bass boosted", "Heavy low end with punch", bass = 18f),
        scene("Wide stereo", "Opens up the left and right", width = 0.7f),
        scene("Karaoke", "Turns down centred vocals", vocal = 0.9f),
        scene("Lo-fi", "Soft, warm and relaxed", reverb = 0.1f, room = 0.4f, compress = 0.3f, width = -0.2f, lowpass = 3800f, highpass = 120f, bass = 2f, drive = 0.3f, speed = 0.95f, linked = true),
        scene("Vaporwave", "Slow, hazy and nostalgic", reverb = 0.3f, room = 0.75f, width = 0.2f, lowpass = 6000f, bass = 2f, drive = 0.1f, speed = 0.8f, linked = true),
        scene("Daycore", "Slow and deep, no echo", speed = 0.8f, linked = true),
        scene("Studio room", "A small, tight room", reverb = 0.14f, room = 0.25f),
        scene("Speakers in a room", "Headphones sound like speakers", reverb = 0.06f, room = 0.3f, crossfeed = 0.6f),
        scene("Underwater", "Muffled, like under water", reverb = 0.22f, room = 0.6f, lowpass = 600f, bass = 3f),
        scene("Old radio", "Thin and crunchy", compress = 0.5f, width = -1f, lowpass = 3200f, highpass = 400f, drive = 0.4f),
        scene("Next room", "Like a party through the wall", reverb = 0.25f, room = 0.5f, width = -0.4f, lowpass = 900f, bass = 5f),
        scene("Cinema", "Wide with deep bass", reverb = 0.2f, room = 0.7f, compress = 0.3f, width = 0.4f, bass = 4f),
        scene("Clear voice", "Tighter speech and vocals", compress = 0.6f, highpass = 120f),
        scene("Chipmunk", "High, squeaky voices", semitones = 5f),
        scene("Deep voice", "Low, heavy voices", semitones = -4f),
        scene("Cathedral", "Huge, long echo", reverb = 0.55f, room = 1f, width = 0.2f, lowpass = 7000f),
        scene("Warm tape", "Soft highs, gentle crunch", compress = 0.25f, lowpass = 7500f, highpass = 40f, bass = 2f, drive = 0.22f),
        scene("Mono AM", "Narrow, vintage sound", compress = 0.4f, width = -1f, lowpass = 4500f, highpass = 250f, drive = 0.15f),
    )

    fun byName(name: String): Scene = ALL.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: OFF
}

/**
 * Psychoacoustic bass boost ported from Spotishit's BassBoost.java:
 * extracts 30-120 Hz, compresses & softly saturates it, adds Chebyshev 2nd/3rd harmonics
 * in 90-520 Hz so laptops & earbuds hear deep punch, lifts 150 Hz, cuts 330 Hz mud,
 * and ducks only the added bass on peaks so the master mix never pumps.
 */
class BassBoostProcessor {
    private val low = DoubleArray(5)
    private val floor = DoubleArray(5)
    private val punch = DoubleArray(5)
    private val mud = DoubleArray(5)
    private val harmonicLow = DoubleArray(5)
    private val harmonicHigh = DoubleArray(5)

    private val low1 = DoubleArray(2); private val low2 = DoubleArray(2)
    private val floor1 = DoubleArray(2); private val floor2 = DoubleArray(2)
    private val punch1 = DoubleArray(2); private val punch2 = DoubleArray(2)
    private val mud1 = DoubleArray(2); private val mud2 = DoubleArray(2)
    private val base1 = DoubleArray(2); private val base2 = DoubleArray(2)
    private val dry = DoubleArray(2); private val lift = DoubleArray(2)

    private var hl1 = 0.0; private var hl2 = 0.0
    private var hh1 = 0.0; private var hh2 = 0.0
    private var boost = 0.0; private var saturation = 1.2
    private var second = 0.0; private var third = 0.0
    private var headroom = 1.0; private var applied = 1.0; private var limit = 0.94; private var after = 1.0
    private var envelope = 0.0; private var attack = 0.0; private var release = 0.0
    private var follow = 0.0; private var followAttack = 0.0; private var followRelease = 0.0
    private var duck = 1.0; private var duckRelease = 0.0

    var active: Boolean = false
        private set
    private var configuredDb = Float.NaN
    private var configuredRate = 0

    fun configure(dbRaw: Float, sampleRate: Int) {
        val db = dbRaw.coerceIn(0f, MAX_DB)
        if (db == configuredDb && sampleRate == configuredRate) return
        configuredDb = db
        configuredRate = sampleRate
        active = db >= 0.05f && sampleRate > 0
        if (!active) {
            reset()
            return
        }
        val t = (db / FULL_DB).coerceIn(0f, 1f).toDouble()
        val reach = (db / FULL_DB).toDouble()
        boost = (10.0.pow(db / 20.0) - 1.0) * (1.0 + t)
        val up = min(db.toDouble(), FULL_DB.toDouble())
        val above = max(0.0, db.toDouble() - FULL_DB)
        saturation = 1.2 + 0.05 * up + 0.3 * above
        second = 0.7 * t
        third = 0.45 * t
        headroom = 10.0.pow(-(0.2 * up + 0.3 * above) / 20.0)
        recomputeRoom()

        attack = coeff(0.005, sampleRate)
        release = coeff(0.14, sampleRate)
        followAttack = coeff(0.001, sampleRate)
        followRelease = coeff(0.06, sampleRate)
        duckRelease = coeff(0.08, sampleRate)

        val fs = sampleRate.toDouble()
        FilterDesign.pass(120.0, false, fs, low)
        FilterDesign.pass(30.0, true, fs, floor)
        FilterDesign.pass(90.0, true, fs, harmonicLow)
        FilterDesign.pass(520.0, false, fs, harmonicHigh)
        FilterDesign.peaking(150.0, 6.0 * reach, 0.8, fs, punch)
        FilterDesign.peaking(330.0, -1.0 * t, 1.6, fs, mud)
        reset()
    }

    fun setOutputGain(gain: Double) {
        val next = gain.coerceIn(0.05, 1.0)
        if (abs(next - after) < 1e-4) return
        after = next
        if (active) recomputeRoom()
    }

    private fun recomputeRoom() {
        applied = min(1.0, headroom / max(1e-3, after))
        limit = 0.94 / (applied * after)
    }

    fun reset() {
        low1.fill(0.0); low2.fill(0.0)
        floor1.fill(0.0); floor2.fill(0.0)
        punch1.fill(0.0); punch2.fill(0.0)
        mud1.fill(0.0); mud2.fill(0.0)
        base1.fill(0.0); base2.fill(0.0)
        hl1 = 0.0; hl2 = 0.0; hh1 = 0.0; hh2 = 0.0
        envelope = 0.0; follow = 0.0; duck = 1.0
    }

    fun process(frame: FloatArray, count: Int) {
        var band = 0.0
        for (c in 0 until count) {
            val x = frame[c].toDouble()
            val y = low[0] * x + low1[c]
            low1[c] = low[1] * x - low[3] * y + low2[c]
            low2[c] = low[2] * x - low[4] * y

            val z = floor[0] * y + floor1[c]
            floor1[c] = floor[1] * y - floor[3] * z + floor2[c]
            floor2[c] = floor[2] * y - floor[4] * z
            band += z

            val p = punch[0] * x + punch1[c]
            punch1[c] = punch[1] * x - punch[3] * p + punch2[c]
            punch2[c] = punch[2] * x - punch[4] * p

            val d = mud[0] * p + mud1[c]
            mud1[c] = mud[1] * p - mud[3] * d + mud2[c]
            mud2[c] = mud[2] * p - mud[4] * d

            val b = mud[0] * x + base1[c]
            base1[c] = mud[1] * x - mud[3] * b + base2[c]
            base2[c] = mud[2] * x - mud[4] * b
            dry[c] = b
            lift[c] = d - b
        }
        band /= count
        val level = abs(band)
        envelope += (level - envelope) * if (level > envelope) attack else release
        val squeeze = if (envelope > 0.4) (0.4 / envelope).pow(1.0 - 1.0 / 1.6) else 1.0
        val added = saturation * tanh(band * boost * squeeze / saturation)

        val mag = abs(added)
        follow += (mag - follow) * if (mag > follow) followAttack else followRelease
        val n = if (follow > 1e-7) (added / follow).coerceIn(-1.0, 1.0) else 0.0
        val n2 = n * n
        val harmonics = (second * -2.0 * n2 + third * (3.0 * n - 4.0 * n2 * n)) * follow
        val h = harmonicLow[0] * harmonics + hl1
        hl1 = harmonicLow[1] * harmonics - harmonicLow[3] * h + hl2
        hl2 = harmonicLow[2] * harmonics - harmonicLow[4] * h
        val shaped = harmonicHigh[0] * h + hh1
        hh1 = harmonicHigh[1] * h - harmonicHigh[3] * shaped + hh2
        hh2 = harmonicHigh[2] * h - harmonicHigh[4] * shaped
        val extra = added + shaped

        var allowed = 1.0
        for (c in 0 until count) {
            allowed = min(allowed, allowedShare(dry[c], lift[c] + extra, limit))
        }
        duck = if (allowed < duck) allowed else duck + (allowed - duck) * duckRelease
        for (c in 0 until count) {
            frame[c] = ((dry[c] + duck * (lift[c] + extra)) * applied).toFloat()
        }
    }

    private fun allowedShare(dry: Double, extra: Double, limit: Double): Double {
        val sum = dry + extra
        if (abs(sum) <= limit || extra == 0.0) return 1.0
        if (abs(dry) >= limit) return if (sign(extra) == sign(dry)) 0.0 else 1.0
        val target = if (sum >= 0.0) limit else -limit
        return ((target - dry) / extra).coerceIn(0.0, 1.0)
    }

    private fun coeff(seconds: Double, sr: Int) = 1.0 - exp(-1.0 / (seconds * sr))

    companion object {
        const val MAX_DB = 18f
        const val FULL_DB = 12f
    }
}

/** Dynamic range compressor ported from Spotishit's Compressor.java. */
class CompressorProcessor {
    var active: Boolean = false
        private set
    private var threshold = -12.0
    private var slope = 0.0
    private var makeup = 0.0
    private var attack = 0.0
    private var release = 0.0
    private var envelope = 0.0
    private var gain = 1.0
    private var frames = 0

    fun configure(amountRaw: Float, sampleRate: Int) {
        val amount = amountRaw.coerceIn(0f, 1f)
        active = amount > 0f && sampleRate > 0
        if (!active) {
            gain = 1.0
            envelope = 0.0
            return
        }
        threshold = -12.0 - 16.0 * amount
        slope = 1.0 - 1.0 / (1.5 + 3.5 * amount)
        makeup = -threshold * slope * 0.55
        attack = 1.0 - exp(-1.0 / (0.008 * sampleRate))
        release = 1.0 - exp(-1.0 / (0.3 * sampleRate))
    }

    fun clear() {
        envelope = 0.0
        gain = 1.0
        frames = 0
    }

    fun run(frame: FloatArray, channels: Int, peak: Double): Double {
        val speed = if (peak > envelope) attack else release
        envelope += (peak - envelope) * speed
        if (++frames >= 16) {
            frames = 0
            val over = 20.0 * log10(envelope + 1e-9) - threshold
            gain = 10.0.pow(((if (over > 0) -over * slope else 0.0) + makeup) / 20.0)
        }
        val g = gain.toFloat()
        for (c in 0 until channels) frame[c] *= g
        return peak * gain
    }
}

/** Freeverb 8-comb + 4-allpass stereo reverb with pre-delay ported from Reverb.java. */
class ReverbProcessor {
    private var comb: Array<FloatArray>? = null
    private var pass: Array<FloatArray>? = null
    private var combAt = IntArray(16)
    private var passAt = IntArray(8)
    private var store = FloatArray(16)
    private var pre: FloatArray? = null
    private var preAt = 0
    private var preLength = 0
    private var rate = 0
    private var feedback = 0f
    private var damp = 0f
    var dry: Float = 1f
        private set
    private var wet = 0f
    private var wet1 = 0f
    private var wet2 = 0f

    var outL: Float = 0f
        private set
    var outR: Float = 0f
        private set

    val isOn: Boolean get() = comb != null && wet > 0f

    fun configure(rate: Int, mix: Float, decay: Float, preDelayMs: Float, damping: Float, width: Float): Boolean {
        val amount = mix.coerceIn(0f, 1f)
        val room = decay.coerceIn(0f, 1f)
        if (amount <= 0f || rate <= 0) {
            comb = null; pass = null; pre = null
            wet = 0f; dry = 1f
            return false
        }
        wet = amount * 1.5f
        dry = 1f - amount * 0.3f
        feedback = 0.7f + room * 0.28f
        damp = if (damping <= 0f) 0.2f + (1f - room) * 0.2f else damping.coerceIn(0f, 1f) * 0.9f
        val w = if (width <= 0f) 0.7f else width.coerceIn(0f, 1f)
        wet1 = w / 2f + 0.5f
        wet2 = (1f - w) / 2f

        if (comb == null || this.rate != rate) {
            this.rate = rate
            val scale = rate / 44_100.0
            comb = Array(16) { idx ->
                val side = idx / 8
                val i = idx % 8
                FloatArray(((COMBS[i] + side * SPREAD) * scale).roundToInt().coerceAtLeast(16))
            }
            pass = Array(8) { idx ->
                val side = idx / 4
                val i = idx % 4
                FloatArray(((PASSES[i] + side * SPREAD) * scale).roundToInt().coerceAtLeast(16))
            }
            combAt = IntArray(16)
            passAt = IntArray(8)
            store = FloatArray(16)
            pre = FloatArray(ceil(200.0 / 1000.0 * rate).toInt() + 1)
            preAt = 0
        }
        val preBuf = pre!!
        preLength = min(preBuf.size - 1, (preDelayMs.coerceIn(0f, 200f) / 1000f * rate).roundToInt())
        return true
    }

    fun clear() {
        comb?.forEach { it.fill(0f) }
        pass?.forEach { it.fill(0f) }
        store.fill(0f)
        pre?.fill(0f)
    }

    fun run(l: Float, r: Float) {
        val combArr = comb ?: return
        val passArr = pass ?: return
        val preBuf = pre ?: return

        var input = (l + r) * 0.015f
        preBuf[preAt] = input
        var read = preAt - preLength
        if (read < 0) read += preBuf.size
        input = preBuf[read]
        preAt = if (preAt + 1 == preBuf.size) 0 else preAt + 1

        var left = 0f
        var right = 0f
        for (side in 0..1) {
            var out = 0f
            for (i in 0 until 8) {
                val n = side * 8 + i
                val line = combArr[n]
                val at = combAt[n]
                val value = line[at]
                store[n] = value * (1f - damp) + store[n] * damp
                line[at] = input + store[n] * feedback
                combAt[n] = if (at + 1 == line.size) 0 else at + 1
                out += value
            }
            for (i in 0 until 4) {
                val n = side * 4 + i
                val line = passArr[n]
                val at = passAt[n]
                val buffered = line[at]
                val next = buffered - out
                line[at] = out + buffered * 0.5f
                passAt[n] = if (at + 1 == line.size) 0 else at + 1
                out = next
            }
            if (side == 0) left = out else right = out
        }
        outL = (left * wet1 + right * wet2) * wet
        outR = (right * wet1 + left * wet2) * wet
    }

    companion object {
        private val COMBS = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        private val PASSES = intArrayOf(556, 441, 341, 225)
        private const val SPREAD = 23
    }
}

/**
 * Full Spotishit EffectStage: filters, bass boost, drive saturation, vocal remover,
 * stereo widener, headphone crossfeed, Freeverb stereo reverb, 8D circular panner, and compressor.
 */
class EffectStage {
    val bass = BassBoostProcessor()
    val compressor = CompressorProcessor()
    private val filters = FilterBank(3)
    private val reverb = ReverbProcessor()

    var isOn: Boolean = false
        private set

    private var drive = 0f
    private var driveLevel = 1f
    private var vocal = 0f
    private var width = 0f
    private var crossfeed = 0f
    private var lowSpeed = 0f
    private var vocalLow = 0f
    private var crossfeedLow = 0f
    private var circlePhase = 0.0
    private var circleStep = 0.0

    fun configure(effect: SoundEffectConfig, rate: Int) {
        filters.empty()
        if (rate > 0) {
            val highest = rate * 0.45f
            if (effect.highPassHz >= 20f && effect.highPassHz < highest) {
                FilterDesign.pass(effect.highPassHz.toDouble(), true, rate.toDouble(), filters.add())
            }
            if (effect.lowPassHz >= 200f && effect.lowPassHz < highest) {
                FilterDesign.pass(effect.lowPassHz.toDouble(), false, rate.toDouble(), filters.add())
            }
            if (effect.bassBoostDb <= -0.05f) {
                FilterDesign.lowShelf(90.0, effect.bassBoostDb.toDouble(), rate.toDouble(), filters.add())
            }
        }
        bass.configure(max(0f, effect.bassBoostDb), rate)
        val mix = effect.reverbMix.coerceIn(0f, 1f)
        reverb.configure(rate, mix, effect.reverbRoom, effect.reverbPreDelayMs, effect.reverbDamping, effect.reverbWidth)
        width = effect.stereoWidth.coerceIn(-1f, 1f)
        crossfeed = effect.crossfeed.coerceIn(0f, 1f) * 0.45f
        vocal = effect.vocalRemover.coerceIn(0f, 1f)
        drive = effect.drive.coerceIn(0f, 1f)
        driveLevel = if (drive > 0f) (1.0 / tanh(1.0 + 4.0 * drive)).toFloat() else 1f
        lowSpeed = if (rate > 0) (1.0 - exp(-2.0 * PI * 180.0 / rate)).toFloat() else 0f
        val turns = effect.panSpeedHz.coerceIn(0f, 2f)
        circleStep = if (rate > 0) 2.0 * PI * turns / rate else 0.0
        compressor.configure(effect.compressor.coerceIn(0f, 1f), rate)

        isOn = filters.count > 0 || bass.active || mix > 0f || width != 0f ||
            crossfeed > 0f || vocal > 0f || drive > 0f || circleStep > 0.0 || compressor.active
    }

    fun clear() {
        filters.clear()
        reverb.clear()
        crossfeedLow = 0f
        vocalLow = 0f
        compressor.clear()
        bass.reset()
    }

    fun run(frame: FloatArray, channels: Int) {
        val stereo = channels > 1
        val count = if (stereo) 2 else 1
        if (bass.active) bass.process(frame, count)
        for (c in 0 until count) {
            var x = filters.run(frame[c].toDouble(), c)
            if (drive > 0f) x = tanh(x * (1.0 + 4.0 * drive)) * driveLevel
            frame[c] = x.toFloat()
        }
        if (stereo) {
            if (vocal > 0f) {
                val l = frame[0]; val r = frame[1]
                val mid = (l + r) * 0.5f
                val side = (l - r) * 0.5f
                vocalLow += (mid - vocalLow) * lowSpeed
                frame[0] = l * (1f - vocal) + (side + vocalLow) * vocal
                frame[1] = r * (1f - vocal) + (vocalLow - side) * vocal
            }
            if (width != 0f) {
                val l = frame[0]; val r = frame[1]
                var mid = (l + r) * 0.5f
                val side = (l - r) * 0.5f * if (width > 0f) 1f + width * 1.6f else 1f + width
                if (width > 0f) mid *= 1f - width * 0.12f
                frame[0] = mid + side
                frame[1] = mid - side
            }
            if (crossfeed > 0f) {
                val l = frame[0]; val r = frame[1]
                val diff = (l - r) * 0.5f
                crossfeedLow += (diff - crossfeedLow) * lowSpeed
                val bleed = (diff - crossfeedLow) * crossfeed * 0.4f + crossfeedLow * crossfeed
                frame[0] = l - bleed
                frame[1] = r + bleed
            }
        }
        if (reverb.isOn) {
            val l = frame[0]
            val r = if (stereo) frame[1] else l
            reverb.run(l, r)
            val dryGain = reverb.dry
            frame[0] = l * dryGain + reverb.outL
            if (stereo) frame[1] = r * dryGain + reverb.outR
        }
        if (stereo && circleStep > 0.0) {
            circlePhase += circleStep
            if (circlePhase > 2.0 * PI) circlePhase -= 2.0 * PI
            val pan = sin(circlePhase).toFloat() // -1..1
            val leftGain = cos((pan + 1f) * PI / 4.0).toFloat() * 1.25f
            val rightGain = sin((pan + 1f) * PI / 4.0).toFloat() * 1.25f
            frame[0] *= leftGain
            frame[1] *= rightGain
        }
    }
}
