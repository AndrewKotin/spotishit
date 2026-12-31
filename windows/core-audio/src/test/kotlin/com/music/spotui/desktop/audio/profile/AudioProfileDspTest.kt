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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class AudioProfileDspTest {

    private fun sineWave(freqHz: Double, durationSec: Double, amp: Double = 0.5): FloatArray {
        val n = (durationSec * AudioProfileDsp.SAMPLE_RATE).toInt()
        return FloatArray(n) { i ->
            (amp * sin(2.0 * PI * freqHz * i / AudioProfileDsp.SAMPLE_RATE)).toFloat()
        }
    }

    @Test
    fun extractEffnetPatchesProducesValidNormalizedDimensions() {
        val audio = sineWave(440.0, 5.0)
        val (count, packed) = AudioProfileDsp.extractEffnetPatches(audio)
        assertTrue("Expected at least 2 patches, got $count", count >= 2)
        assertEquals(count * AudioProfileDsp.PATCH_FRAMES * AudioProfileDsp.MEL_BANDS, packed.size)
        assertTrue(packed.all { it.isFinite() && it >= 0f })
    }

    @Test
    fun computeBandsSeparatesLowAndHighFrequencies() {
        val bass = AudioProfileDsp.computeBands(sineWave(100.0, 2.0))
        val treble = AudioProfileDsp.computeBands(sineWave(4000.0, 2.0))
        assertEquals(4, bass.size)
        assertTrue("Expected bass energy in band 0, got $bass", bass[0] > 0.8)
        assertTrue("Expected treble energy in band 3, got $treble", treble[3] > 0.8)
    }

    @Test
    fun computeRhythmDetects120BpmPulse() {
        val sr = AudioProfileDsp.SAMPLE_RATE
        val dur = 10.0
        val n = (dur * sr).toInt()
        val audio = FloatArray(n)
        val beatSamples = (sr * 0.5).toInt() // 120 BPM
        for (b in 0 until n step beatSamples) {
            for (k in 0 until minOf(1200, n - b)) {
                val env = exp(-k.toDouble() / 220.0)
                audio[b + k] = (env * sin(2.0 * PI * 120.0 * k / sr)).toFloat()
            }
        }
        val rhythm = AudioProfileDsp.computeRhythm(audio, includeCycles = true)
        assertTrue("Expected BPM near 120 (or 60/240), got ${rhythm.bpm}", rhythm.bpm in 112.0..128.0 || rhythm.bpm in 56.0..64.0)
        assertTrue("Expected positive onset rate, got ${rhythm.onsets}", rhythm.onsets > 1.0)
        assertTrue(rhythm.cycles.isNotEmpty())
    }

    @Test
    fun analyzeLoudnessAndTrimDetectsIntroAndOutroSilence() {
        val sr = AudioProfileDsp.SAMPLE_RATE
        val intro = FloatArray(sr * 2) // 2s silence
        val body = sineWave(440.0, 4.0, amp = 0.4)
        val outro = FloatArray(sr * 2) // 2s silence
        val combined = intro + body + outro

        val res = AudioProfileDsp.analyzeLoudnessAndTrim(combined)
        assertTrue("Expected intro > 1s, got ${res.introSec}", res.introSec > 1.0)
        assertTrue("Expected outro > 1s, got ${res.outroSec}", res.outroSec > 1.0)
        assertTrue("Expected finite LUFS > -30, got ${res.lufs}", res.lufs > -30.0)
    }

    @Test
    fun estimateKeyIdentifiesAMajorTriad() {
        val sr = AudioProfileDsp.SAMPLE_RATE
        val n = sr * 3
        val audio = FloatArray(n) { i ->
            val t = i.toDouble() / sr
            ((sin(2.0 * PI * 220.0 * t) + sin(2.0 * PI * 277.18 * t) + sin(2.0 * PI * 329.63 * t)) / 3.5).toFloat()
        }
        val (key, scale, strength) = AudioProfileDsp.estimateKey(audio)
        assertEquals("A", key)
        assertEquals("major", scale)
        assertTrue("Expected strong correlation, got $strength", strength > 0.5)
    }
}
