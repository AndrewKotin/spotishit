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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class KaraokeEngineTest {

    @Test
    fun mdxStftForwardAndInverseReconstructsMiddleAudio() {
        val stft = MdxStft()
        val left = FloatArray(MdxStft.CHUNK)
        val right = FloatArray(MdxStft.CHUNK)
        for (i in 0 until MdxStft.CHUNK) {
            val t = i.toDouble() / MdxStft.SAMPLE_RATE
            left[i] = (0.5 * sin(2.0 * PI * 440.0 * t)).toFloat()
            right[i] = (0.5 * sin(2.0 * PI * 880.0 * t)).toFloat()
        }
        val spec = FloatArray(4 * MdxStft.DIM_F * MdxStft.DIM_T)
        val recL = FloatArray(MdxStft.CHUNK)
        val recR = FloatArray(MdxStft.CHUNK)

        stft.forward(left, right, spec)
        stft.inverse(spec, recL, recR)

        var sumSqErr = 0.0
        var maxErr = 0f
        for (i in MdxStft.TRIM until MdxStft.TRIM + MdxStft.KEEP) {
            val eL = abs(left[i] - recL[i])
            val eR = abs(right[i] - recR[i])
            sumSqErr += eL * eL + eR * eR
            if (eL > maxErr) maxErr = eL
            if (eR > maxErr) maxErr = eR
        }
        val rmse = sqrt(sumSqErr / (2.0 * MdxStft.KEEP))
        assertTrue("Expected low RMSE reconstruction error, got $rmse", rmse < 0.01)
        assertTrue("Expected low max reconstruction error, got $maxErr", maxErr < 0.05f)
    }

    @Test
    fun karaokeStemsCorrelateFindsExactLag() {
        val refLen = 40_000
        val capLen = KaraokeStage.CAPTURE_FRAMES
        val targetLag = 12_345
        val reference = FloatArray(refLen)
        val capture = FloatArray(capLen)
        for (i in 0 until capLen) {
            val t = i.toDouble() / MdxStft.SAMPLE_RATE
            val freq = 300.0 + 1800.0 * (i.toDouble() / capLen)
            val sample = (0.4 * sin(2.0 * PI * freq * t)).toFloat()
            capture[i] = sample
            reference[targetLag + i] = sample
        }
        val match = KaraokeStems.correlate(capture, reference)
        assertNotNull("Expected correlation match", match)
        val (lag, score) = match!!
        assertTrue("Expected lag within ±1 sample of $targetLag, got $lag", abs(lag - targetLag) <= 1)
        assertTrue("Expected correlation score > 0.95, got $score", score > 0.95f)
    }

    @Test
    fun karaokeStageSimpleReductionSuppressesCenterVocalAndPreservesSides() {
        val frames = 16_384
        val sr = 44_100
        val centerBuf = FloatArray(frames * 2)
        val sideBuf = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = (0.5 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat()
            centerBuf[i * 2] = s
            centerBuf[i * 2 + 1] = s
            sideBuf[i * 2] = s
            sideBuf[i * 2 + 1] = -s
        }

        val stageCenter = KaraokeStage(null)
        stageCenter.processBuffer(centerBuf, frames, sr, 0L, 1f, true, targetLevel = 0f, simpleAllowed = true)

        val stageSide = KaraokeStage(null)
        stageSide.processBuffer(sideBuf, frames, sr, 0L, 1f, true, targetLevel = 0f, simpleAllowed = true)

        // Measure steady-state RMS over the last 4096 frames after 50ms crossfade settles
        val start = frames - 4096
        var centerRms = 0.0
        var sideRms = 0.0
        for (i in start until frames) {
            centerRms += centerBuf[i * 2] * centerBuf[i * 2]
            sideRms += sideBuf[i * 2] * sideBuf[i * 2]
        }
        centerRms = sqrt(centerRms / 4096)
        sideRms = sqrt(sideRms / 4096)

        assertTrue("Center vocal should be strongly attenuated, got RMS=$centerRms", centerRms < 0.08)
        assertTrue("Stereo sides should remain preserved, got RMS=$sideRms", sideRms > 0.32)
    }

    @Test
    fun karaokeModelVerifyAndDelete() {
        val dir = Files.createTempDirectory("spotishit-karaoke-test").toFile()
        try {
            assertFalse(KaraokeModel.installed(dir))
            val target = KaraokeModel.file(dir)
            target.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertFalse(KaraokeModel.installed(dir))
            KaraokeModel.removeDamaged(target)
            assertFalse(target.exists())

            val part = File(target.path + ".part")
            part.writeBytes(byteArrayOf(5, 6, 7))
            target.writeBytes(byteArrayOf(8, 9))
            KaraokeModel.delete(dir)
            assertEquals(false, target.exists())
            assertEquals(false, part.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
