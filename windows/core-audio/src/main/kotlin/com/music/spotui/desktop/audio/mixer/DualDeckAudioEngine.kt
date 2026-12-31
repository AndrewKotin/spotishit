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

package com.music.spotui.desktop.audio.mixer

import com.music.spotui.desktop.audio.decoder.PcmAudioSource
import com.music.spotui.desktop.audio.dsp.BeatSpectrumAnalyzer
import com.music.spotui.desktop.audio.dsp.CrossfadeBiquadFilter
import com.music.spotui.desktop.audio.dsp.LosslessSpectrumAnalyzer
import com.music.spotui.desktop.audio.dsp.LosslessVerdict
import com.music.spotui.desktop.audio.dsp.SoundPipeline
import com.music.spotui.desktop.audio.dsp.SpeedPitchProcessor
import com.music.spotui.desktop.audio.karaoke.KaraokeController
import com.music.spotui.desktop.audio.karaoke.KaraokeMode
import com.music.spotui.desktop.domain.model.AudioPipelineConfig
import com.music.spotui.desktop.domain.model.PlaybackSnapshot
import com.music.spotui.desktop.domain.model.PlaybackStatus
import com.music.spotui.desktop.domain.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Real-time technical telemetry displayed in the Nerd Stats overlay (`Ctrl+I`). */
data class AudioEngineTelemetry(
    val sourceLabel: String = "",
    val codec: String = "",
    val sampleRateHz: Int = 44_100,
    val channels: Int = 2,
    val bitDepth: Int = 16,
    val bitrateKbps: Int = 0,
    val outputDeviceName: String = "System Default",
    val bufferLatencyMs: Int = 90,
    val measuredLufs: Float = Float.NaN,
    val peakLeftDb: Float = -60f,
    val peakRightDb: Float = -60f,
    val dspSummary: String = "Off",
    val crossfadeActive: Boolean = false,
    val automixBpm: Float? = null,
    val losslessVerdict: LosslessVerdict = LosslessVerdict.ANALYZING,
    val estimatedCutoffKhz: Float = 0f,
)

/** Platform-agnostic PCM audio output sink. */
interface AudioSink : Closeable {
    val activeDeviceName: String get() = "System Default"
    fun selectDevice(deviceName: String?) = Unit
    fun open(sampleRateHz: Int, channels: Int)
    fun write(interleavedStereoFloat: FloatArray, frameCount: Int)
    fun flush()
}

/**
 * Standard JVM AudioSink outputting 16-bit stereo PCM to the selected or system default audio device
 * (Windows WASAPI shared mixer via Java Sound, PulseAudio/ALSA on Linux, CoreAudio on macOS).
 */
class JavaSoundAudioSink : AudioSink {
    private var line: SourceDataLine? = null
    private var pcmBytes = ByteArray(4096)

    @Volatile
    private var preferredDeviceName: String? = null

    @Volatile
    override var activeDeviceName: String = "System Default"
        private set

    override fun selectDevice(deviceName: String?) {
        preferredDeviceName = deviceName?.trim()?.takeIf { it.isNotEmpty() }
    }

    override fun open(sampleRateHz: Int, channels: Int) {
        close()
        val format = AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            sampleRateHz.toFloat(),
            16,
            channels,
            channels * 2,
            sampleRateHz.toFloat(),
            false,
        )
        val info = DataLine.Info(SourceDataLine::class.java, format)
        val wanted = preferredDeviceName
        var chosenName: String? = null
        val dataLine: SourceDataLine = if (wanted != null) {
            val matchedInfo = runCatching {
                AudioSystem.getMixerInfo().firstOrNull { mi ->
                    mi.name.equals(wanted, ignoreCase = true) &&
                        runCatching { AudioSystem.getMixer(mi).isLineSupported(info) }.getOrDefault(false)
                }
            }.getOrNull()
            if (matchedInfo != null) {
                val matchedLine = runCatching {
                    AudioSystem.getMixer(matchedInfo).getLine(info) as SourceDataLine
                }.getOrNull()
                if (matchedLine != null) {
                    chosenName = matchedInfo.name
                    matchedLine
                } else {
                    AudioSystem.getLine(info) as SourceDataLine
                }
            } else {
                AudioSystem.getLine(info) as SourceDataLine
            }
        } else {
            AudioSystem.getLine(info) as SourceDataLine
        }
        // ~90ms hardware buffer: responsive volume/EQ/seek without dropouts
        val bufferBytes = (sampleRateHz * channels * 2 * 0.09).roundToInt().coerceAtLeast(8192)
        dataLine.open(format, bufferBytes)
        dataLine.start()
        line = dataLine
        activeDeviceName = chosenName ?: runCatching {
            val mixerDesc = AudioSystem.getMixerInfo()
                .firstOrNull { runCatching { AudioSystem.getMixer(it).isLineSupported(info) }.getOrDefault(false) }
                ?.name
            mixerDesc?.ifBlank { "System Default" } ?: "System Default"
        }.getOrDefault("System Default")
    }

    override fun write(interleavedStereoFloat: FloatArray, frameCount: Int) {
        val out = line ?: return
        val byteCount = frameCount * 4
        if (pcmBytes.size < byteCount) pcmBytes = ByteArray(byteCount)
        var bIdx = 0
        for (i in 0 until frameCount * 2) {
            val s = (interleavedStereoFloat[i].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
            pcmBytes[bIdx++] = (s and 0xFF).toByte()
            pcmBytes[bIdx++] = ((s ushr 8) and 0xFF).toByte()
        }
        out.write(pcmBytes, 0, byteCount)
    }

    override fun flush() {
        line?.flush()
    }

    override fun close() {
        runCatching {
            line?.stop()
            line?.flush()
            line?.close()
        }
        line = null
    }

    companion object {
        /** Lists output mixer names capable of opening a 16-bit stereo PCM [SourceDataLine]. */
        fun listOutputDevices(sampleRateHz: Int = 44_100): List<String> = runCatching {
            val format = AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                sampleRateHz.toFloat(),
                16,
                2,
                4,
                sampleRateHz.toFloat(),
                false,
            )
            val info = DataLine.Info(SourceDataLine::class.java, format)
            AudioSystem.getMixerInfo()
                .asSequence()
                .filter { mi ->
                    val name = mi.name.trim()
                    name.isNotEmpty() && !name.startsWith("Port ", ignoreCase = true)
                }
                .filter { mi ->
                    runCatching { AudioSystem.getMixer(mi).isLineSupported(info) }.getOrDefault(false)
                }
                .map { it.name.trim() }
                .distinct()
                .toList()
        }.getOrDefault(emptyList())
    }
}

/** Deterministic sink capturing output frames for automated unit testing. */
class CapturingAudioSink : AudioSink {
    var totalFramesWritten: Long = 0L
        private set
    var maxPeak: Float = 0f
        private set
    var lastFrameSamples: FloatArray = FloatArray(0)
        private set

    override fun open(sampleRateHz: Int, channels: Int) = Unit

    override fun write(interleavedStereoFloat: FloatArray, frameCount: Int) {
        totalFramesWritten += frameCount
        val count = frameCount * 2
        for (i in 0 until count) {
            val a = kotlin.math.abs(interleavedStereoFloat[i])
            if (a > maxPeak) maxPeak = a
        }
        lastFrameSamples = interleavedStereoFloat.copyOf(count)
    }

    override fun flush() = Unit
    override fun close() = Unit
}

/**
 * Dual-Deck PCM Audio Engine powering Spotishit Desktop:
 * - Holds an Active Deck and a pre-opened Standby Deck
 * - Sample-accurate Gapless transitions (zero silent gap on EOF when crossfadeMs == 0)
 * - Equal-power + 4th-order Butterworth DJ LPF/HPF Crossfade transitions (crossfadeMs > 0)
 * - Full real-time DSP via [SoundPipeline] (10-band EQ, 24 effect scenes, loudness levelling, limiter)
 * - Real-time 24-band spectrum analysis via [BeatSpectrumAnalyzer]
 */
class DualDeckAudioEngine(
    private val sink: AudioSink = JavaSoundAudioSink(),
    val sampleRateHz: Int = 44_100,
) : Closeable {

    data class Deck(
        val track: Track,
        val source: PcmAudioSource,
        val sourceLabel: String,
        val knownTrackLufs: Float? = null,
        val knownAlbumLufs: Float? = null,
        val automixPlan: AutomixTransitionPlan? = null,
        val openKaraokeSource: (() -> PcmAudioSource)? = null,
    )

    interface Listener {
        fun onStandbyNeeded(currentTrack: Track) {}
        fun onTrackTransitioned(newTrack: Track, promotedFromStandby: Boolean) {}
        fun onTrackEnded(track: Track) {}
        fun onLoudnessMeasured(track: Track, integratedLufs: Float) {}
        fun onPlaybackError(track: Track?, message: String) {}
    }

    private val lock = Any()
    private val running = AtomicBoolean(false)
    private var audioThread: Thread? = null

    val pipeline = SoundPipeline(sampleRateHz, channels = 2)
    val karaoke = KaraokeController()
    private val spectrum = BeatSpectrumAnalyzer(bandCount = 24, sampleRateHz = sampleRateHz)
    private val losslessAnalyzer = LosslessSpectrumAnalyzer(sampleRateHz)
    private var activeSpeedPitch = SpeedPitchProcessor(sampleRateHz)
    private var standbySpeedPitch = SpeedPitchProcessor(sampleRateHz)

    @Volatile
    private var externalFadeGain: Float = 1.0f

    @Volatile
    private var lastTelemetryPublishNs: Long = 0L

    private var smoothedPeakL: Float = 0f
    private var smoothedPeakR: Float = 0f

    private var activeDeck: Deck? = null
    private var standbyDeck: Deck? = null
    private var standbyRequestedForTrackId: String? = null

    @Volatile
    private var lastSnapshotPublishNs: Long = 0L

    private val spectrumConsumers = AtomicInteger(0)

    @Volatile
    private var lastSpectrumPublishNs: Long = 0L

    val isSpectrumActive: Boolean get() = spectrumConsumers.get() > 0

    fun acquireSpectrum() {
        spectrumConsumers.incrementAndGet()
    }

    fun releaseSpectrum() {
        val remaining = spectrumConsumers.updateAndGet { (it - 1).coerceAtLeast(0) }
        if (remaining == 0) {
            synchronized(lock) {
                spectrum.reset()
            }
            _spectrumBars.value = FloatArray(24)
        }
    }

    private var config: AudioPipelineConfig = AudioPipelineConfig()
    private var currentOutputDeviceName: String = ""
    private var playing = false

    // Crossfade runtime state
    private var crossfading = false
    private var crossfadeElapsedFrames = 0L
    private var crossfadeTotalFrames = 0L
    private val outgoingFilter = CrossfadeBiquadFilter()
    private val incomingFilter = CrossfadeBiquadFilter()

    var listener: Listener? = null

    private val _snapshot = MutableStateFlow(PlaybackSnapshot())
    val snapshot: StateFlow<PlaybackSnapshot> = _snapshot.asStateFlow()

    private val _spectrumBars = MutableStateFlow(FloatArray(24))
    val spectrumBars: StateFlow<FloatArray> = _spectrumBars.asStateFlow()

    private val _telemetry = MutableStateFlow(AudioEngineTelemetry(sampleRateHz = sampleRateHz))
    val telemetry: StateFlow<AudioEngineTelemetry> = _telemetry.asStateFlow()

    /** Smooth external gain multiplier (e.g. Sleep Timer fade-out) applied without touching saved masterVolume. */
    fun setFadeMultiplier(gain: Float) {
        externalFadeGain = gain.coerceIn(0f, 1f)
    }

    /** Switches the active audio output device cleanly without losing playback position. */
    fun setOutputDevice(deviceName: String) {
        val normalized = deviceName.trim()
        synchronized(lock) {
            if (normalized == currentOutputDeviceName && running.get()) return
            currentOutputDeviceName = normalized
            sink.selectDevice(normalized.ifEmpty { null })
            if (running.get()) {
                runCatching {
                    sink.open(sampleRateHz, 2)
                }.onFailure { err ->
                    System.err.println("[AudioEngine] Failed to switch output device '$normalized': ${err.message}")
                    sink.selectDevice(null)
                    runCatching { sink.open(sampleRateHz, 2) }
                }
                publishTelemetryLocked(force = true)
            }
        }
    }

    fun updateConfig(newConfig: AudioPipelineConfig) {
        val deviceChanged: Boolean
        synchronized(lock) {
            config = newConfig
            pipeline.updateConfig(newConfig)
            val (speed, pitch) = effectiveSpeedAndPitch(newConfig)
            // Keep volume, speed & pitch synchronized immediately even while idle or paused.
            _snapshot.value = _snapshot.value.copy(volume = newConfig.masterVolume, speed = speed, pitch = pitch)
            deviceChanged = newConfig.outputDeviceName.trim() != currentOutputDeviceName
        }
        if (deviceChanged) {
            setOutputDevice(newConfig.outputDeviceName)
        }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            sink.open(sampleRateHz, 2)
        } catch (t: Throwable) {
            running.set(false)
            System.err.println("[AudioEngine] Failed to open audio device: ${t.message}")
            listener?.onPlaybackError(null, "Audio output unavailable: ${t.message}")
            return
        }
        audioThread = Thread(::pumpLoop, "spotishit-audio-mixer").apply {
            priority = Thread.MAX_PRIORITY - 1
            isDaemon = true
            start()
        }
    }

    /** Immediately enters BUFFERING state while resolving a stream or opening a file. */
    fun setBuffering(track: Track, sourceLabel: String = "Resolving stream…") {
        synchronized(lock) {
            playing = false
            crossfading = false
            karaoke.stop()
            reportAndCloseActive()
            closeStandbyLocked()
            sink.flush()
            spectrum.reset()
            _spectrumBars.value = FloatArray(24)
            _snapshot.value = PlaybackSnapshot(
                status = PlaybackStatus.BUFFERING,
                currentTrack = track,
                positionMs = 0L,
                durationMs = track.durationMs,
                volume = config.masterVolume,
                speed = if (config.effect.speed > 0f) config.effect.speed else 1f,
                activeSourceLabel = sourceLabel,
            )
            lastSnapshotPublishNs = System.nanoTime()
        }
    }

    fun setError(track: Track?, message: String) {
        synchronized(lock) {
            playing = false
            crossfading = false
            _snapshot.value = _snapshot.value.copy(
                status = PlaybackStatus.ERROR,
                currentTrack = track ?: _snapshot.value.currentTrack,
                errorMessage = message,
                volume = config.masterVolume,
            )
            lastSnapshotPublishNs = System.nanoTime()
        }
    }

    fun playDeck(deck: Deck, autoPlay: Boolean = true) {
        synchronized(lock) {
            reportAndCloseActive()
            closeStandbyLocked()
            activeDeck = deck
            standbyRequestedForTrackId = null
            crossfading = false
            crossfadeElapsedFrames = 0L
            outgoingFilter.reset()
            incomingFilter.reset()
            activeSpeedPitch.reset()
            losslessAnalyzer.reset()
            smoothedPeakL = 0f
            smoothedPeakR = 0f
            externalFadeGain = 1.0f
            pipeline.clearState()
            pipeline.beginTrack(deck.knownTrackLufs, deck.knownAlbumLufs)
            playing = autoPlay
            karaoke.onTrackBound(deck.track.id, deck.openKaraokeSource)
            sink.flush()
            publishSnapshotLocked(if (autoPlay) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED)
            publishTelemetryLocked(force = true)
        }
    }

    /** Pre-loads the next track onto the standby deck for zero-latency gapless or crossfade transition. */
    fun loadStandby(deck: Deck) {
        synchronized(lock) {
            closeStandbyLocked()
            standbyDeck = deck
            publishSnapshotLocked(_snapshot.value.status)
        }
    }

    fun clearStandby() {
        synchronized(lock) {
            closeStandbyLocked()
            standbyRequestedForTrackId = null
        }
    }

    fun setPlaying(shouldPlay: Boolean) {
        synchronized(lock) {
            if (activeDeck == null) return
            playing = shouldPlay
            if (shouldPlay && externalFadeGain < 0.05f) {
                externalFadeGain = 1.0f
            }
            if (!shouldPlay) {
                sink.flush()
                spectrum.reset()
                _spectrumBars.value = FloatArray(24)
            }
            publishSnapshotLocked(if (shouldPlay) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED)
        }
    }

    fun seekToMs(positionMs: Long) {
        synchronized(lock) {
            val deck = activeDeck ?: return
            if (crossfading) {
                crossfading = false
                crossfadeElapsedFrames = 0L
                outgoingFilter.reset()
                incomingFilter.reset()
            }
            deck.source.seekToMs(positionMs.coerceAtLeast(0L))
            karaoke.onSeek()
            activeSpeedPitch.reset()
            pipeline.clearState()
            sink.flush()
            publishSnapshotLocked(if (playing) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED)
        }
    }

    fun stop() {
        synchronized(lock) {
            playing = false
            crossfading = false
            karaoke.stop()
            reportAndCloseActive()
            closeStandbyLocked()
            sink.flush()
            spectrum.reset()
            _spectrumBars.value = FloatArray(24)
            _snapshot.value = PlaybackSnapshot(status = PlaybackStatus.IDLE, volume = config.masterVolume)
        }
    }

    /**
     * Renders a single audio quantum (512 frames). Exposed internally so unit tests can drive
     * the dual-deck mixer deterministically without real-time sleeps.
     */
    internal fun renderQuantum(
        outBuf: FloatArray,
        scratchA: FloatArray,
        scratchB: FloatArray,
        quantumFrames: Int = QUANTUM_FRAMES,
    ): Int {
        var askStandbyFor: Track? = null
        var transitionedTo: Pair<Track, Boolean>? = null
        var endedTrack: Track? = null
        var renderedFrames = 0
        var barsToPublish: FloatArray? = null

        synchronized(lock) {
            val deckA = activeDeck
            if (!playing || deckA == null) return 0

            val (speed, pitch) = effectiveSpeedAndPitch(config)
            val duration = deckA.source.durationMs.takeIf { it > 0L } ?: deckA.track.durationMs
            val pos = deckA.source.positionMs
            val rawRemaining = if (duration > 0L) (duration - pos).coerceAtLeast(0L) else Long.MAX_VALUE
            val remaining = if (rawRemaining == Long.MAX_VALUE) Long.MAX_VALUE else CrossfadeTiming.clockTime(rawRemaining, speed)
            val automixPlan = if (config.automixEnabled) (standbyDeck?.automixPlan ?: deckA.automixPlan) else null
            val fadeMs = if (automixPlan != null && automixPlan.crossfadeMs > 0) automixPlan.crossfadeMs else config.crossfadeMs
            val useDjFilter = if (automixPlan != null) automixPlan.djFilter else config.djCrossfadeFilter

            // Trigger standby preparation ahead of track boundary
            if (standbyDeck == null && standbyRequestedForTrackId != deckA.track.id) {
                if (CrossfadeTiming.shouldPrepareStandby(fadeMs, pos, remaining, hasNext = true)) {
                    standbyRequestedForTrackId = deckA.track.id
                    askStandbyFor = deckA.track
                }
            }

            val wasCrossfading = crossfading
            // Start crossfade when entering the configured overlap window
            val deckB = standbyDeck
            if (!crossfading && deckB != null && fadeMs > 0) {
                val effFade = CrossfadeTiming.effectiveFadeMs(fadeMs, deckB.source.durationMs.takeIf { it > 0 } ?: deckB.track.durationMs)
                if (CrossfadeTiming.shouldStartCrossfade(effFade, remaining, standbyReady = true)) {
                    crossfading = true
                    crossfadeElapsedFrames = 0L
                    crossfadeTotalFrames = ((effFade.toLong() * sampleRateHz) / 1000L).coerceAtLeast(1L)
                    outgoingFilter.reset()
                    incomingFilter.reset()
                }
            }

            if (crossfading && deckB != null) {
                val readA = activeSpeedPitch.readFrames(deckA.source, scratchA, quantumFrames, speed, pitch)
                val readB = standbySpeedPitch.readFrames(deckB.source, scratchB, quantumFrames, speed, pitch)
                val frames = maxOf(readA.coerceAtLeast(0), readB.coerceAtLeast(0))
                if (frames <= 0) {
                    // Promote deck B
                    val promoted = promoteStandbyLocked()
                    if (promoted != null) transitionedTo = promoted to true
                    return 0
                }
                val progressMid = ((crossfadeElapsedFrames + frames / 2).toFloat() / crossfadeTotalFrames.toFloat()).coerceIn(0f, 1f)
                if (useDjFilter) {
                    // Exponential DJ sweep: outgoing LPF 20k -> 220 Hz, incoming HPF 1800 -> 20 Hz
                    val lpfHz = (20_000.0 * (220.0 / 20_000.0).pow(progressMid.toDouble())).toFloat()
                    val hpfHz = (1_800.0 * (20.0 / 1_800.0).pow(progressMid.toDouble())).toFloat()
                    outgoingFilter.update(lpfHz, sampleRateHz, CrossfadeBiquadFilter.Type.LOW_PASS)
                    incomingFilter.update(hpfHz, sampleRateHz, CrossfadeBiquadFilter.Type.HIGH_PASS)
                }

                for (i in 0 until frames) {
                    val t = ((crossfadeElapsedFrames + i).toFloat() / crossfadeTotalFrames.toFloat()).coerceIn(0f, 1f)
                    // Equal-power crossfade curve
                    val gainOut = cos(t * PI / 2.0).toFloat()
                    val gainIn = sin(t * PI / 2.0).toFloat()

                    var aL = if (i < readA) scratchA[i * 2] else 0f
                    var aR = if (i < readA) scratchA[i * 2 + 1] else 0f
                    var bL = if (i < readB) scratchB[i * 2] else 0f
                    var bR = if (i < readB) scratchB[i * 2 + 1] else 0f

                    if (useDjFilter) {
                        outgoingFilter.processStereo(aL.toDouble(), aR.toDouble())
                        aL = outgoingFilter.outLeft.toFloat()
                        aR = outgoingFilter.outRight.toFloat()
                        incomingFilter.processStereo(bL.toDouble(), bR.toDouble())
                        bL = incomingFilter.outLeft.toFloat()
                        bR = incomingFilter.outRight.toFloat()
                    }
                    outBuf[i * 2] = aL * gainOut + bL * gainIn
                    outBuf[i * 2 + 1] = aR * gainOut + bR * gainIn
                }
                crossfadeElapsedFrames += frames
                renderedFrames = frames

                if (crossfadeElapsedFrames >= crossfadeTotalFrames || readA < 0) {
                    val promoted = promoteStandbyLocked()
                    if (promoted != null) transitionedTo = promoted to true
                }
            } else {
                // Normal single-deck playback with sample-accurate gapless splicing on EOF
                val readA = activeSpeedPitch.readFrames(deckA.source, outBuf, quantumFrames, speed, pitch)
                if (readA > 0) {
                    renderedFrames = readA
                    if (readA < quantumFrames && config.gaplessEnabled && standbyDeck != null) {
                        val remainder = quantumFrames - readA
                        val promoted = promoteStandbyLocked()
                        if (promoted != null) {
                            transitionedTo = promoted to true
                            val nextDeck = activeDeck
                            if (nextDeck != null) {
                                val readNext = activeSpeedPitch.readFrames(nextDeck.source, scratchB, remainder, speed, pitch)
                                if (readNext > 0) {
                                    System.arraycopy(scratchB, 0, outBuf, readA * 2, readNext * 2)
                                    renderedFrames += readNext
                                }
                            }
                        }
                    }
                } else {
                    // Active deck reached EOF
                    if (config.gaplessEnabled && standbyDeck != null) {
                        val promoted = promoteStandbyLocked()
                        if (promoted != null) {
                            transitionedTo = promoted to true
                            val nextDeck = activeDeck
                            if (nextDeck != null) {
                                val readNext = activeSpeedPitch.readFrames(nextDeck.source, outBuf, quantumFrames, speed, pitch)
                                if (readNext > 0) renderedFrames = readNext
                            }
                        }
                    } else {
                        val finished = deckA.track
                        reportAndCloseActive()
                        playing = false
                        endedTrack = finished
                        publishSnapshotLocked(PlaybackStatus.ENDED)
                    }
                }
            }

            if (renderedFrames > 0) {
                // Analyze raw decoded stereo signal before karaoke/DSP/EQ/limiter alters HF content
                losslessAnalyzer.analyze(outBuf, renderedFrames)
                val karaokePosMs = activeDeck?.source?.positionMs ?: pos
                karaoke.processBuffer(outBuf, renderedFrames, sampleRateHz, karaokePosMs, speed, playing)
                pipeline.processBuffer(outBuf, renderedFrames)
                val fadeGain = externalFadeGain
                if (fadeGain < 0.999f) {
                    val samples = renderedFrames * 2
                    for (i in 0 until samples) {
                        outBuf[i] *= fadeGain
                    }
                }
                if (spectrumConsumers.get() > 0) {
                    val effVol = config.masterVolume * fadeGain
                    val spectrumGainComp = if (effVol > 0.02f) (1f / effVol).coerceAtMost(25f) else 0f
                    spectrum.pushSamples(outBuf, renderedFrames, 2, spectrumGainComp)
                    val specNowNs = System.nanoTime()
                    if (specNowNs - lastSpectrumPublishNs >= SPECTRUM_INTERVAL_NS) {
                        lastSpectrumPublishNs = specNowNs
                        barsToPublish = spectrum.computeBars()
                    }
                }
                var peakL = 0f
                var peakR = 0f
                for (i in 0 until renderedFrames) {
                    val l = abs(outBuf[i * 2])
                    val r = abs(outBuf[i * 2 + 1])
                    if (l > peakL) peakL = l
                    if (r > peakR) peakR = r
                }
                smoothedPeakL = maxOf(peakL, smoothedPeakL * 0.85f)
                smoothedPeakR = maxOf(peakR, smoothedPeakR * 0.85f)

                val nowNs = System.nanoTime()
                val stateChanged = (crossfading != wasCrossfading) || (transitionedTo != null)
                if (stateChanged || nowNs - lastSnapshotPublishNs >= SNAPSHOT_INTERVAL_NS) {
                    publishSnapshotLocked(PlaybackStatus.PLAYING)
                }
                if (stateChanged || nowNs - lastTelemetryPublishNs >= TELEMETRY_INTERVAL_NS) {
                    publishTelemetryLocked(force = true)
                }
            }
        }

        // Emit callbacks outside the audio lock to avoid deadlocks
        askStandbyFor?.let { listener?.onStandbyNeeded(it) }
        transitionedTo?.let { (t, fromStandby) -> listener?.onTrackTransitioned(t, fromStandby) }
        endedTrack?.let { listener?.onTrackEnded(it) }

        if (renderedFrames > 0) {
            sink.write(outBuf, renderedFrames)
            barsToPublish?.let { _spectrumBars.value = it }
        }
        return renderedFrames
    }

    private fun pumpLoop() {
        val outBuf = FloatArray(QUANTUM_FRAMES * 2)
        val scratchA = FloatArray(QUANTUM_FRAMES * 2)
        val scratchB = FloatArray(QUANTUM_FRAMES * 2)
        while (running.get()) {
            val rendered = try {
                renderQuantum(outBuf, scratchA, scratchB, QUANTUM_FRAMES)
            } catch (t: Throwable) {
                val track = synchronized(lock) { activeDeck?.track }
                listener?.onPlaybackError(track, t.message ?: "Audio decoding error")
                synchronized(lock) {
                    playing = false
                    publishSnapshotLocked(PlaybackStatus.ERROR, error = t.message)
                }
                0
            }
            if (rendered == 0) {
                try {
                    Thread.sleep(15)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    private fun promoteStandbyLocked(): Track? {
        val next = standbyDeck ?: return null
        reportAndCloseActive()
        activeDeck = next
        standbyDeck = null
        val oldActiveSp = activeSpeedPitch
        activeSpeedPitch = standbySpeedPitch
        oldActiveSp.reset()
        standbySpeedPitch = oldActiveSp
        standbyRequestedForTrackId = null
        crossfading = false
        crossfadeElapsedFrames = 0L
        outgoingFilter.reset()
        incomingFilter.reset()
        losslessAnalyzer.reset()
        karaoke.onTrackBound(next.track.id, next.openKaraokeSource)
        pipeline.beginTrack(next.knownTrackLufs, next.knownAlbumLufs)
        publishSnapshotLocked(PlaybackStatus.PLAYING)
        publishTelemetryLocked(force = true)
        return next.track
    }

    private fun reportAndCloseActive() {
        val old = activeDeck ?: return
        val measuredFrames = pipeline.loudnessMeter.measuredFrames
        if (measuredFrames >= sampleRateHz * 15L) {
            val integrated = pipeline.loudnessMeter.integratedLufs()
            if (!integrated.isNaN()) {
                listener?.onLoudnessMeasured(old.track, integrated)
            }
        }
        runCatching { old.source.close() }
        activeDeck = null
    }

    private fun closeStandbyLocked() {
        runCatching { standbyDeck?.source?.close() }
        standbyDeck = null
        standbySpeedPitch.reset()
    }

    /** Displays a restored idle/paused session track before the user presses Play. */
    fun setRestoredPreview(track: Track, positionMs: Long) {
        synchronized(lock) {
            if (activeDeck != null || playing) return
            _snapshot.value = PlaybackSnapshot(
                status = PlaybackStatus.PAUSED,
                currentTrack = track,
                positionMs = positionMs.coerceIn(0L, track.durationMs.takeIf { it > 0L } ?: positionMs),
                durationMs = track.durationMs,
                volume = config.masterVolume,
                speed = effectiveSpeedAndPitch(config).first,
                pitch = effectiveSpeedAndPitch(config).second,
                activeSourceLabel = "Restored session",
            )
            lastSnapshotPublishNs = System.nanoTime()
        }
    }

    private fun effectiveSpeedAndPitch(cfg: AudioPipelineConfig): Pair<Float, Float> {
        val speed = if (cfg.effect.speed > 0f) cfg.effect.speed.coerceIn(0.5f, 2.0f) else 1.0f
        val pitch = if (cfg.effect.linkedPitch) {
            speed
        } else {
            2.0.pow(cfg.effect.semitones.coerceIn(-12f, 12f) / 12.0).toFloat().coerceIn(0.5f, 2.0f)
        }
        return speed to pitch
    }

    private fun publishSnapshotLocked(status: PlaybackStatus, error: String? = null) {
        lastSnapshotPublishNs = System.nanoTime()
        val deck = activeDeck
        val dur = deck?.source?.durationMs?.takeIf { it > 0L } ?: deck?.track?.durationMs ?: 0L
        val pos = deck?.source?.positionMs ?: 0L
        val cfProg = if (crossfading && crossfadeTotalFrames > 0L) {
            (crossfadeElapsedFrames.toFloat() / crossfadeTotalFrames.toFloat()).coerceIn(0f, 1f)
        } else 0f
        val (speed, pitch) = effectiveSpeedAndPitch(config)
        _snapshot.value = PlaybackSnapshot(
            status = status,
            currentTrack = deck?.track,
            positionMs = pos,
            durationMs = dur,
            volume = config.masterVolume,
            speed = speed,
            pitch = pitch,
            isCrossfading = crossfading,
            crossfadeProgress = cfProg,
            standbyReadyTrackId = standbyDeck?.track?.id,
            measuredLufs = pipeline.loudnessMeter.currentLufs(),
            activeSourceLabel = deck?.sourceLabel.orEmpty(),
            errorMessage = error,
        )
    }

    private fun publishTelemetryLocked(force: Boolean = false) {
        val nowNs = System.nanoTime()
        if (!force && nowNs - lastTelemetryPublishNs < TELEMETRY_INTERVAL_NS) return
        lastTelemetryPublishNs = nowNs
        val deck = activeDeck
        val track = deck?.track
        val losslessRes = losslessAnalyzer.result()
        val dspParts = buildList {
            when (karaoke.state.value.mode) {
                KaraokeMode.AI -> add("AI Караоке")
                KaraokeMode.SIMPLE -> add("Караоке (баз.)")
                KaraokeMode.PREPARING -> add("Караоке (подготовка)")
                KaraokeMode.OFF -> Unit
            }
            if (config.equalizer.enabled) add("EQ (${config.equalizer.presetName})")
            if (config.effect.isActive) add(config.effect.sceneName)
            if (config.loudnessMode != com.music.spotui.desktop.domain.model.LoudnessMode.OFF) add("LUFS ${config.loudnessTarget.targetLufs.toInt()}")
            if (config.automixEnabled) add("Automix")
        }
        val toDb: (Float) -> Float = { amp ->
            if (amp <= 0.0001f) -60f else (20.0 * log10(amp.toDouble())).toFloat().coerceIn(-60f, 0f)
        }
        _telemetry.value = AudioEngineTelemetry(
            sourceLabel = deck?.sourceLabel.orEmpty(),
            codec = track?.codec.orEmpty().ifBlank { deck?.sourceLabel?.substringAfter("· ", "") ?: "" },
            sampleRateHz = track?.sampleRateHz?.takeIf { it > 0 } ?: sampleRateHz,
            channels = 2,
            bitDepth = track?.bitDepth?.takeIf { it > 0 } ?: 16,
            bitrateKbps = track?.bitrateKbps ?: 0,
            outputDeviceName = sink.activeDeviceName,
            bufferLatencyMs = 90,
            measuredLufs = pipeline.loudnessMeter.currentLufs(),
            peakLeftDb = toDb(smoothedPeakL),
            peakRightDb = toDb(smoothedPeakR),
            dspSummary = if (dspParts.isEmpty()) "Direct / Bypass" else dspParts.joinToString(" · "),
            crossfadeActive = crossfading,
            automixBpm = deck?.automixPlan?.tempoBpm,
            losslessVerdict = losslessRes.verdict,
            estimatedCutoffKhz = losslessRes.estimatedCutoffKhz,
        )
    }

    override fun close() {
        running.set(false)
        audioThread?.interrupt()
        karaoke.stop()
        stop()
        sink.close()
    }

    companion object {
        const val QUANTUM_FRAMES = 512
        private const val SNAPSHOT_INTERVAL_NS = 65_000_000L // ~15 Hz to keep Compose UI responsive
        private const val SPECTRUM_INTERVAL_NS = 33_000_000L // ~30 Hz when a visualizer is mounted
        private const val TELEMETRY_INTERVAL_NS = 500_000_000L // 2 Hz for Nerd Stats HUD
    }
}
