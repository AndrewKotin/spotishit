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

package com.music.spotui.desktop.state

import com.music.spotui.desktop.audio.dsp.LosslessSpectrumAnalyzer
import com.music.spotui.desktop.audio.dsp.LosslessVerdict
import com.music.spotui.desktop.audio.mixer.AutomixPlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class Wave1FeaturesTest {

    @Test
    fun `LosslessSpectrumAnalyzer distinguishes lossy shelf from true full-band audio`() {
        val sr = 44_100
        val frames = sr * 2
        val lossyBuf = FloatArray(frames * 2)
        val hiResBuf = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / sr
            val s12k = (0.35 * sin(2.0 * PI * 12_000.0 * t)).toFloat()
            val s19k = (0.20 * sin(2.0 * PI * 19_500.0 * t)).toFloat()
            lossyBuf[i * 2] = s12k
            lossyBuf[i * 2 + 1] = s12k
            hiResBuf[i * 2] = s12k + s19k
            hiResBuf[i * 2 + 1] = s12k + s19k
        }

        val analyzer = LosslessSpectrumAnalyzer(sr)
        for (off in 0 until frames step 512) {
            val chunk = minOf(512, frames - off)
            analyzer.analyze(lossyBuf.copyOfRange(off * 2, (off + chunk) * 2), chunk)
        }
        assertEquals(LosslessVerdict.LOSSY_SHELF, analyzer.result().verdict)

        analyzer.reset()
        for (off in 0 until frames step 512) {
            val chunk = minOf(512, frames - off)
            analyzer.analyze(hiResBuf.copyOfRange(off * 2, (off + chunk) * 2), chunk)
        }
        assertEquals(LosslessVerdict.TRUE_LOSSLESS, analyzer.result().verdict)
    }

    @Test
    fun `AutomixPlanner computes bar-aligned crossfade and safe fallback`() {
        val matched = AutomixPlanner.planTransition(
            outgoingDurationMs = 200_000L,
            outgoingBpm = 128f,
            incomingBpm = 126f,
        )
        assertTrue(matched.djFilter)
        assertTrue(matched.crossfadeMs in 3_000..10_000)

        val fallback = AutomixPlanner.planTransition(
            outgoingDurationMs = 180_000L,
            outgoingBpm = null,
            incomingBpm = null,
        )
        assertEquals(5_500, fallback.crossfadeMs)
    }

    @Test
    fun `SleepTimerManager arms consumes end-of-track and cancels cleanly`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var lastFade = 1f
        val timer = SleepTimerManager(
            scope = scope,
            onFadeMultiplier = { lastFade = it },
            onTriggerPause = {},
        )
        assertFalse(timer.consumeEndOfTrackIfArmed())

        timer.startEndOfTrack()
        assertEquals(SleepTimerMode.END_OF_TRACK, timer.state.value.mode)
        assertTrue(timer.consumeEndOfTrackIfArmed())
        assertEquals(SleepTimerMode.OFF, timer.state.value.mode)
        assertFalse(timer.consumeEndOfTrackIfArmed())

        timer.startEndOfTrack()
        timer.cancel()
        assertEquals(SleepTimerMode.OFF, timer.state.value.mode)
        assertEquals(1f, lastFade, 0.001f)
    }
}
