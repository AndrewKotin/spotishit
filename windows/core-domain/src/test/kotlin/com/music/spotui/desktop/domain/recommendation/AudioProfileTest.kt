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

package com.music.spotui.desktop.domain.recommendation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class AudioProfileTest {

    private fun makeVec(seed: Int): FloatArray {
        val rng = Random(seed)
        return FloatArray(AUDIO_PROFILE_DIM) { (rng.nextFloat() * 2f - 1f) }
    }

    private fun makeProfile(
        id: String,
        vec: ByteArray,
        ml: Map<String, Double>,
        bpm: Double = 120.0,
        key: String = "C",
        scale: String = "major",
        onsets: Double = 2.5,
        lu: Double = -12.0,
        themes: FloatArray = FloatArray(JAMENDO_THEMES.size),
        endVec: ByteArray = vec,
        startVec: ByteArray = vec,
        cycles: List<List<Double>> = emptyList(),
        percival: Double = bpm,
    ): TrackAudioProfile {
        val edge = AudioProfileEdge(
            bpm = bpm,
            confidence = 2.0,
            key = key,
            scale = scale,
            keyStrength = 0.8,
            onsets = onsets,
            lu = lu,
            spread = 3.0,
            bands = listOf(0.3, 0.3, 0.25, 0.15),
        )
        return TrackAudioProfile(
            trackId = id,
            features = AudioProfileFeatures(
                duration = 180.0,
                intro = 0.5,
                outro = 0.5,
                lufs = lu,
                spread = 3.0,
                bpm = bpm,
                confidence = 2.0,
                onsets = onsets,
                percival = percival,
                cycles = cycles,
                ml = ml,
            ),
            themes = themes,
            edges = AudioProfileEdges(start = edge, end = edge),
            meanVec = vec,
            startVec = startVec,
            endVec = endVec,
        )
    }

    @Test
    fun quantizeAndCosinePreserveSimilarityAccurately() {
        val a = makeVec(1)
        val b = FloatArray(AUDIO_PROFILE_DIM) { i -> a[i] * 0.99f + sin(i * 0.1f) * 0.01f }
        val c = makeVec(999)

        val qa = AudioProfileMath.quantizeVector(a)
        val qb = AudioProfileMath.quantizeVector(b)
        val qc = AudioProfileMath.quantizeVector(c)
        assertNotNull(qa)
        assertNotNull(qb)
        assertNotNull(qc)

        assertEquals(1.0, AudioProfileMath.cosine(qa!!, qa), 1e-6)
        assertTrue(AudioProfileMath.cosine(qa, qb!!) > 0.99)
        assertTrue(kotlin.math.abs(AudioProfileMath.cosine(qa, qc!!)) < 0.20)
    }

    @Test
    fun keyAffinityFollowsCamelotWheelRules() {
        assertEquals(1.0, AudioProfileMath.keyAffinity("C", "major", "C", "major"), 1e-6)
        assertEquals(0.75, AudioProfileMath.keyAffinity("C", "major", "A", "minor"), 1e-6)
        assertEquals(0.5, AudioProfileMath.keyAffinity("C", "major", "G", "major"), 1e-6)
        assertEquals(0.25, AudioProfileMath.keyAffinity("C", "major", "C", "minor"), 1e-6)
        assertEquals(0.0, AudioProfileMath.keyAffinity("C", "major", "F#", "major"), 1e-6)
    }

    @Test
    fun fastPulseDetectsHalfTimeBreakbeat() {
        val dnb = AudioProfileFeatures(
            bpm = 87.0,
            confidence = 1.5,
            onsets = 5.2,
            percival = 174.0,
            cycles = listOf(listOf(174.0, 0.55)),
        )
        assertTrue(AudioProfileMath.fastPulse(dnb) >= 0.65)

        val ballad = AudioProfileFeatures(
            bpm = 72.0,
            confidence = 1.2,
            onsets = 1.5,
            percival = 72.0,
            cycles = listOf(listOf(72.0, 0.45)),
        )
        assertEquals(0.0, AudioProfileMath.fastPulse(ballad), 1e-6)
    }

    @Test
    fun moodScoreSeparatesRelaxDriveWorkPartyAndSport() {
        val vec = AudioProfileMath.quantizeVector(makeVec(7))!!
        val calmThemes = FloatArray(JAMENDO_THEMES.size).apply {
            this[JAMENDO_THEMES.indexOf("calm")] = 0.25f
            this[JAMENDO_THEMES.indexOf("background")] = 0.20f
        }
        val calmTrack = makeProfile(
            id = "calm",
            vec = vec,
            ml = mapOf("relaxed" to 0.92, "aggressive" to 0.03, "party" to 0.05, "danceable" to 0.12, "voice" to 0.10, "acoustic" to 0.85),
            bpm = 78.0,
            onsets = 1.8,
            themes = calmThemes,
        )
        val hypeThemes = FloatArray(JAMENDO_THEMES.size).apply {
            this[JAMENDO_THEMES.indexOf("energetic")] = 0.30f
            this[JAMENDO_THEMES.indexOf("powerful")] = 0.20f
            this[JAMENDO_THEMES.indexOf("party")] = 0.25f
            this[JAMENDO_THEMES.indexOf("sport")] = 0.25f
        }
        val hypeTrack = makeProfile(
            id = "hype",
            vec = vec,
            ml = mapOf("relaxed" to 0.05, "aggressive" to 0.88, "party" to 0.85, "danceable" to 0.90, "happy" to 0.65, "voice" to 0.50),
            bpm = 132.0,
            onsets = 5.0,
            themes = hypeThemes,
        )

        assertTrue(AudioProfileMath.moodScore(calmTrack, "relax") > AudioProfileMath.moodScore(hypeTrack, "relax"))
        assertTrue(AudioProfileMath.moodScore(calmTrack, "work") > AudioProfileMath.moodScore(hypeTrack, "work"))
        assertTrue(AudioProfileMath.moodScore(hypeTrack, "drive") > AudioProfileMath.moodScore(calmTrack, "drive"))
        assertTrue(AudioProfileMath.moodScore(hypeTrack, "party") > AudioProfileMath.moodScore(calmTrack, "party"))
        assertTrue(AudioProfileMath.moodScore(hypeTrack, "sport") > AudioProfileMath.moodScore(calmTrack, "sport"))
    }

    @Test
    fun orderBySoundGroupsCompatibleTransitions() {
        val vA = AudioProfileMath.quantizeVector(FloatArray(AUDIO_PROFILE_DIM) { i -> cos(i * 0.05f) })!!
        val vB = AudioProfileMath.quantizeVector(FloatArray(AUDIO_PROFILE_DIM) { i -> sin(i * 0.05f) })!!

        val profiles = mapOf(
            "a1" to makeProfile("a1", vA, emptyMap(), bpm = 120.0, key = "C", scale = "major", lu = -12.0),
            "b1" to makeProfile("b1", vB, emptyMap(), bpm = 85.0, key = "F#", scale = "minor", lu = -20.0),
            "a2" to makeProfile("a2", vA, emptyMap(), bpm = 120.0, key = "C", scale = "major", lu = -12.0),
            "b2" to makeProfile("b2", vB, emptyMap(), bpm = 85.0, key = "F#", scale = "minor", lu = -20.0),
        )
        val ids = mutableListOf("a1", "b1", "a2", "b2")
        AudioProfileMath.orderBySound(ids, profiles)
        // Anchor index 0 stays "a1", and "a2" swaps right next to it for the smooth transition.
        assertEquals("a1", ids[0])
        assertEquals("a2", ids[1])
    }
}
