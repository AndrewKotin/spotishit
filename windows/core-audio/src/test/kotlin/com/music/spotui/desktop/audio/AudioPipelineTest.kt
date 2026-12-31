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

package com.music.spotui.desktop.audio

import com.music.spotui.desktop.audio.decoder.InMemoryPcmSource
import com.music.spotui.desktop.audio.dsp.BeatSpectrumAnalyzer
import com.music.spotui.desktop.audio.dsp.EqualizerPresets
import com.music.spotui.desktop.audio.dsp.SoundPipeline
import com.music.spotui.desktop.audio.dsp.SoundScenes
import com.music.spotui.desktop.audio.dsp.SpeedPitchProcessor
import com.music.spotui.desktop.audio.mixer.CapturingAudioSink
import com.music.spotui.desktop.audio.mixer.DualDeckAudioEngine
import com.music.spotui.desktop.domain.model.AudioPipelineConfig
import com.music.spotui.desktop.domain.model.EqualizerConfig
import com.music.spotui.desktop.domain.model.LoudnessMode
import com.music.spotui.desktop.domain.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioPipelineTest {

    private fun sineStereo(freqHz: Double, frames: Int, amplitude: Float = 0.5f, rate: Int = 44_100): FloatArray {
        val buf = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * freqHz * i / rate) * amplitude).toFloat()
            buf[i * 2] = s
            buf[i * 2 + 1] = s
        }
        return buf
    }

    @Test
    fun `10-band equalizer boosts target band accurately`() {
        val pipeline = SoundPipeline(sampleRateHz = 44_100, channels = 2)
        val bands = MutableList(10) { 0f }
        bands[5] = 6.0f // 1000 Hz +6 dB
        pipeline.updateConfig(
            AudioPipelineConfig(
                equalizer = EqualizerConfig(enabled = true, bandsDb = bands),
                loudnessMode = LoudnessMode.OFF,
                masterVolume = 1.0f,
            )
        )
        val responseAt1k = pipeline.eqResponseDb(1000.0)
        assertEquals(6.0, responseAt1k, 0.25)
        assertEquals(16, EqualizerPresets.ALL.size)
        assertEquals(25, SoundScenes.ALL.size) // Off + 24 scenes
    }

    @Test
    fun `peak limiter keeps hot signal within safe bounds`() {
        val pipeline = SoundPipeline(sampleRateHz = 44_100, channels = 2)
        pipeline.updateConfig(
            AudioPipelineConfig(
                equalizer = EqualizerConfig(enabled = true, preampDb = 12f),
                loudnessMode = LoudnessMode.OFF,
                masterVolume = 1.0f,
            )
        )
        val hot = sineStereo(440.0, frames = 4410, amplitude = 0.9f)
        pipeline.processBuffer(hot, 4410)
        var maxSample = 0f
        for (sample in hot) maxSample = maxOf(maxSample, abs(sample))
        assertTrue("Peak limiter must constrain output <= 1.0, got $maxSample", maxSample <= 1.0f)
    }

    @Test
    fun `dual deck engine performs sample-accurate gapless transition`() {
        val sink = CapturingAudioSink()
        val engine = DualDeckAudioEngine(sink = sink, sampleRateHz = 44_100)
        engine.updateConfig(AudioPipelineConfig(crossfadeMs = 0, gaplessEnabled = true, loudnessMode = LoudnessMode.OFF, masterVolume = 1.0f))

        val trackA = Track(id = "A", title = "Track A", artist = "Artist", sourceUri = "mem://A", durationMs = 20)
        val trackB = Track(id = "B", title = "Track B", artist = "Artist", sourceUri = "mem://B", durationMs = 20)

        var transitionedId: String? = null
        engine.listener = object : DualDeckAudioEngine.Listener {
            override fun onTrackTransitioned(newTrack: Track, promotedFromStandby: Boolean) {
                transitionedId = newTrack.id
            }
        }

        engine.playDeck(DualDeckAudioEngine.Deck(trackA, InMemoryPcmSource(sineStereo(440.0, 600)), "Local"))
        engine.loadStandby(DualDeckAudioEngine.Deck(trackB, InMemoryPcmSource(sineStereo(880.0, 600)), "Local"))

        val out = FloatArray(512 * 2)
        val sA = FloatArray(512 * 2)
        val sB = FloatArray(512 * 2)

        // Quantum 1: 512 frames from A. Quantum 2: remaining 88 from A + 424 spliced seamlessly from B!
        val q1 = engine.renderQuantum(out, sA, sB, 512)
        val q2 = engine.renderQuantum(out, sA, sB, 512)

        assertEquals(512, q1)
        assertEquals(512, q2)
        assertEquals("B", transitionedId)
        assertEquals(1024L, sink.totalFramesWritten)
    }

    @Test
    fun `dual deck engine executes DJ crossfade overlap seamlessly`() {
        val sink = CapturingAudioSink()
        val engine = DualDeckAudioEngine(sink = sink, sampleRateHz = 44_100)
        engine.updateConfig(AudioPipelineConfig(crossfadeMs = 100, djCrossfadeFilter = true, loudnessMode = LoudnessMode.OFF, masterVolume = 1.0f))

        val frames = 4410 // 100ms
        val trackA = Track(id = "A", title = "Track A", artist = "Artist", sourceUri = "mem://A", durationMs = 100)
        val trackB = Track(id = "B", title = "Track B", artist = "Artist", sourceUri = "mem://B", durationMs = 300)

        var sawCrossfade = false
        var promoted = false
        engine.listener = object : DualDeckAudioEngine.Listener {
            override fun onTrackTransitioned(newTrack: Track, promotedFromStandby: Boolean) {
                if (newTrack.id == "B" && promotedFromStandby) promoted = true
            }
        }

        engine.playDeck(DualDeckAudioEngine.Deck(trackA, InMemoryPcmSource(sineStereo(440.0, frames)), "Local"))
        engine.loadStandby(DualDeckAudioEngine.Deck(trackB, InMemoryPcmSource(sineStereo(880.0, frames * 3)), "Local"))

        val out = FloatArray(512 * 2)
        val sA = FloatArray(512 * 2)
        val sB = FloatArray(512 * 2)

        repeat(12) {
            engine.renderQuantum(out, sA, sB, 512)
            if (engine.snapshot.value.isCrossfading) sawCrossfade = true
        }

        assertTrue("Expected crossfade state during overlap", sawCrossfade)
        assertTrue("Expected standby deck B to be promoted after crossfade", promoted)
    }

    @Test
    fun `speed pitch processor bypasses cleanly at neutral settings`() {
        val processor = SpeedPitchProcessor(44_100)
        val input = sineStereo(440.0, frames = 1024, amplitude = 0.4f)
        val src = InMemoryPcmSource(input)
        val out = FloatArray(512 * 2)
        val read = processor.readFrames(src, out, 512, rawSpeed = 1.0f, rawPitchFactor = 1.0f)
        assertEquals(512, read)
        assertEquals(input[100], out[100], 1e-6f)
    }

    @Test
    fun `linked varispeed stretches and compresses frame count accurately`() {
        val framesIn = 8_820 // 200ms
        val out = FloatArray(512 * 2)

        // 0.5x speed -> ~2x output frames
        val slowProc = SpeedPitchProcessor(44_100)
        val slowSrc = InMemoryPcmSource(sineStereo(440.0, framesIn))
        var slowTotal = 0
        while (true) {
            val n = slowProc.readFrames(slowSrc, out, 512, 0.5f, 0.5f)
            if (n <= 0) break
            slowTotal += n
        }
        assertTrue("Expected ~17640 frames at 0.5x, got $slowTotal", slowTotal in 17_000..18_000)

        // 2.0x speed -> ~0.5x output frames
        val fastProc = SpeedPitchProcessor(44_100)
        val fastSrc = InMemoryPcmSource(sineStereo(440.0, framesIn))
        var fastTotal = 0
        while (true) {
            val n = fastProc.readFrames(fastSrc, out, 512, 2.0f, 2.0f)
            if (n <= 0) break
            fastTotal += n
        }
        assertTrue("Expected ~4410 frames at 2.0x, got $fastTotal", fastTotal in 4_200..4_600)
    }

    @Test
    fun `independent pitch shift produces finite non-silent audio for chipmunk and deep voice`() {
        val framesIn = 12_000
        val out = FloatArray(512 * 2)
        for (semitones in listOf(5f, -4f)) {
            val pitch = Math.pow(2.0, semitones / 12.0).toFloat()
            val proc = SpeedPitchProcessor(44_100)
            val src = InMemoryPcmSource(sineStereo(330.0, framesIn, amplitude = 0.5f))
            var total = 0
            var peak = 0f
            while (true) {
                val n = proc.readFrames(src, out, 512, rawSpeed = 1.0f, rawPitchFactor = pitch)
                if (n <= 0) break
                total += n
                for (i in 0 until n * 2) {
                    assertTrue("Sample must be finite", out[i].isFinite())
                    peak = maxOf(peak, abs(out[i]))
                }
            }
            assertTrue("Pitch shift $semitones st should emit frames, got $total", total > 4_000)
            assertTrue("Pitch shift $semitones st should be non-silent, peak=$peak", peak > 0.1f)
        }
    }

    @Test
    fun `spectrum analyzer stays idle without consumers and activates on acquire`() {
        val sink = CapturingAudioSink()
        val engine = DualDeckAudioEngine(sink = sink, sampleRateHz = 44_100)
        engine.updateConfig(AudioPipelineConfig(loudnessMode = LoudnessMode.OFF, masterVolume = 1.0f))

        val track = Track(id = "SP", title = "Tone", artist = "Test", sourceUri = "mem://SP", durationMs = 500)
        engine.playDeck(DualDeckAudioEngine.Deck(track, InMemoryPcmSource(sineStereo(440.0, 12_000, amplitude = 0.6f)), "Local"))

        val out = FloatArray(512 * 2)
        val sA = FloatArray(512 * 2)
        val sB = FloatArray(512 * 2)

        // Without consumers, spectrumBars must stay completely zeroed
        repeat(4) { engine.renderQuantum(out, sA, sB, 512) }
        assertTrue("Spectrum should remain zeroed when no consumer is active", engine.spectrumBars.value.all { it == 0f })

        // Acquiring a consumer enables analysis on the next throttled tick
        engine.acquireSpectrum()
        assertTrue(engine.isSpectrumActive)
        repeat(4) { engine.renderQuantum(out, sA, sB, 512) }
        assertTrue("Spectrum should populate once acquired", engine.spectrumBars.value.any { it > 0f })

        // Releasing resets spectrum immediately
        engine.releaseSpectrum()
        assertTrue(!engine.isSpectrumActive)
        assertTrue("Spectrum should reset when released", engine.spectrumBars.value.all { it == 0f })
    }

    @Test
    fun `beat spectrum FFT produces lively bars at low volume and stays silent on zeros`() {
        val analyzer = BeatSpectrumAnalyzer(bandCount = 24, sampleRateHz = 44_100)
        val frames = 2048
        val rate = 44_100.0
        // -16 dBFS (~0.1585 peak) multi-tone scaled to 25% master volume -> compensated with 4f
        val toneAmp = 0.1585 * 0.25
        val multiTone = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = (
                (sin(2.0 * PI * 80.0 * i / rate) +
                    sin(2.0 * PI * 1000.0 * i / rate) +
                    sin(2.0 * PI * 8000.0 * i / rate)) * toneAmp
                ).toFloat()
            multiTone[i * 2] = s
            multiTone[i * 2 + 1] = s
        }

        // Feed in 512-frame quanta so the 1024-sample Hann FFT settles smoothly
        var bars = FloatArray(24)
        for (offset in 0 until frames step 512) {
            val chunk = multiTone.copyOfRange(offset * 2, (offset + 512) * 2)
            bars = analyzer.analyze(chunk, 512, 2, gainCompensation = 4f)
        }
        val bassMax = bars.slice(0..5).maxOrNull() ?: 0f
        val midMax = bars.slice(8..15).maxOrNull() ?: 0f
        val trebleMax = bars.slice(16..23).maxOrNull() ?: 0f
        assertTrue("Expected lively bass bar > 0.45, got $bassMax", bassMax > 0.45f)
        assertTrue("Expected lively mid bar > 0.45, got $midMax", midMax > 0.45f)
        assertTrue("Expected lively treble bar > 0.45, got $trebleMax", trebleMax > 0.45f)

        analyzer.reset()
        val silence = FloatArray(1024 * 2)
        val silentBars = analyzer.analyze(silence, 1024, 2, gainCompensation = 4f)
        assertTrue("Silence must stay near zero, max=${silentBars.maxOrNull()}", silentBars.all { it < 0.01f })
    }
}
