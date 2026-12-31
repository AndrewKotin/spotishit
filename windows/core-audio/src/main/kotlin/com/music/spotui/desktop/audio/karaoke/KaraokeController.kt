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

import com.music.spotui.desktop.audio.decoder.PcmAudioSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class KaraokeMode {
    OFF,
    PREPARING,
    SIMPLE,
    AI,
}

data class KaraokeState(
    val mode: KaraokeMode = KaraokeMode.OFF,
    val vocalLevel: Float = KaraokeController.DEFAULT_VOCAL_LEVEL,
    val detail: String? = null,
    val progress: Float? = null,
    val modelInstalled: Boolean = false,
    val modelDownloading: Boolean = false,
) {
    val isOn: Boolean get() = mode != KaraokeMode.OFF
}

/**
 * Coordinates real-time AI Karaoke (ONNX UVR-MDX-NET 9482 stem separation with seamless
 * fallback to center-channel band-pass vocal reduction) inside [DualDeckAudioEngine].
 */
class KaraokeController {

    private val stateLock = Any()
    private val _state = MutableStateFlow(KaraokeState())
    val state: StateFlow<KaraokeState> = _state.asStateFlow()

    @Volatile private var modelDir: File = File(System.getProperty("user.home"), ".spotishit-desktop/karaoke")
    @Volatile private var activeStage: KaraokeStage? = null
    @Volatile private var activeStems: KaraokeStems? = null
    @Volatile private var vocalLevel: Float = DEFAULT_VOCAL_LEVEL
    @Volatile private var enabled: Boolean = false
    @Volatile private var simpleAllowed: Boolean = false
    @Volatile private var startedAtMs: Long = 0L
    @Volatile private var readyAnnounced: Boolean = false
    @Volatile private var statusDetail: String? = null
    @Volatile private var downloadProgress: Float? = null
    @Volatile private var modelDownloading: Boolean = false
    @Volatile private var lastMode: KaraokeMode = KaraokeMode.OFF

    private var boundTrackId: String? = null
    private var boundOpener: (() -> PcmAudioSource)? = null

    fun setModelDir(dir: File) {
        synchronized(stateLock) {
            modelDir = dir
            publishLocked()
        }
    }

    /** Called by the audio engine whenever a new deck becomes active. */
    fun onTrackBound(trackId: String?, openSource: (() -> PcmAudioSource)?) {
        synchronized(stateLock) {
            val changed = trackId != boundTrackId
            boundTrackId = trackId
            boundOpener = openSource
            if (enabled && changed) {
                restartSessionLocked()
            } else {
                publishLocked()
            }
        }
    }

    fun toggle() {
        synchronized(stateLock) {
            if (enabled) stopLocked() else startLocked()
        }
    }

    fun start() {
        synchronized(stateLock) {
            if (!enabled) startLocked()
        }
    }

    fun stop() {
        synchronized(stateLock) {
            if (enabled || activeStems != null || activeStage != null) stopLocked()
        }
    }

    fun setVocalLevel(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        vocalLevel = clamped
        synchronized(stateLock) {
            publishLocked()
        }
    }

    fun onSeek() {
        activeStage?.flush()
    }

    /** Downloads UVR-MDX-NET 9482 in the background ahead of first karaoke use. */
    fun prefetchModel(onDone: ((Result<Unit>) -> Unit)? = null) {
        synchronized(stateLock) {
            if (modelDownloading) return
            if (KaraokeModel.installed(modelDir)) {
                publishLocked()
                onDone?.invoke(Result.success(Unit))
                return
            }
            modelDownloading = true
            downloadProgress = 0f
            statusDetail = "Загрузка модели UVR-MDX-NET…"
            publishLocked()
        }
        val targetDir = modelDir
        Thread({
            val res = runCatching {
                KaraokeModel.download(targetDir) { done, total ->
                    val frac = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    val mbDone = (done + 512 * 1024) / (1024 * 1024)
                    val mbTotal = (total + 512 * 1024) / (1024 * 1024)
                    synchronized(stateLock) {
                        downloadProgress = frac
                        statusDetail = "Загрузка модели · $mbDone из $mbTotal МБ"
                        publishLocked()
                    }
                }
            }
            synchronized(stateLock) {
                modelDownloading = false
                downloadProgress = null
                statusDetail = if (res.isSuccess) null else "Ошибка загрузки модели: ${res.exceptionOrNull()?.message}"
                publishLocked()
            }
            onDone?.invoke(res)
        }, "spotishit-karaoke-model-dl").apply {
            isDaemon = true
            start()
        }
    }

    /** Deletes the downloaded ONNX model file and stops active AI stem workers. */
    fun deleteModel() {
        synchronized(stateLock) {
            if (enabled) stopLocked()
            KaraokeModel.delete(modelDir)
            downloadProgress = null
            statusDetail = null
            publishLocked()
        }
    }

    /** Processes one audio quantum in place. Lock-free on steady state. */
    fun processBuffer(
        interleaved: FloatArray,
        frameCount: Int,
        sampleRateHz: Int,
        positionMs: Long,
        speed: Float,
        playing: Boolean,
    ) {
        if (!enabled) return
        val stage = activeStage ?: return
        if (!simpleAllowed && System.currentTimeMillis() - startedAtMs >= SIMPLE_AFTER_MS) {
            simpleAllowed = true
        }
        stage.processBuffer(
            interleaved = interleaved,
            frameCount = frameCount,
            sampleRateHz = sampleRateHz,
            positionMs = positionMs,
            speed = speed,
            playing = playing,
            targetLevel = vocalLevel,
            simpleAllowed = simpleAllowed,
        )
        val computedMode = computeMode(stage)
        if (computedMode != lastMode) {
            lastMode = computedMode
            synchronized(stateLock) { publishLocked() }
        }
    }

    private fun startLocked() {
        enabled = true
        restartSessionLocked()
    }

    private fun restartSessionLocked() {
        activeStems?.stop()
        activeStems = null
        activeStage = null
        readyAnnounced = false
        downloadProgress = null
        startedAtMs = System.currentTimeMillis()
        val opener = boundOpener
        if (opener == null) {
            simpleAllowed = true
            statusDetail = "Базовое подавление вокала"
            activeStage = KaraokeStage(null)
            publishLocked()
            return
        }
        simpleAllowed = false
        statusDetail = if (KaraokeModel.installed(modelDir)) {
            "Разделение вокала (ONNX)…"
        } else {
            "Подготовка модели UVR-MDX-NET…"
        }
        val stems = KaraokeStems(
            modelDir = modelDir,
            openSource = opener,
            events = object : KaraokeStems.Events {
                override fun preparing(stage: String, done: Long, total: Long) {
                    val mbDone = (done + 512 * 1024) / (1024 * 1024)
                    val mbTotal = (total + 512 * 1024) / (1024 * 1024)
                    synchronized(stateLock) {
                        modelDownloading = true
                        downloadProgress = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                        statusDetail = "Загрузка модели · $mbDone из $mbTotal МБ"
                        publishLocked()
                    }
                }

                override fun ready() {
                    synchronized(stateLock) {
                        modelDownloading = false
                        readyAnnounced = true
                        downloadProgress = null
                        statusDetail = null
                        publishLocked()
                    }
                }

                override fun failed(reason: String) {
                    synchronized(stateLock) {
                        modelDownloading = false
                        simpleAllowed = true
                        downloadProgress = null
                        statusDetail = "Базовое подавление (AI недоступен)"
                        publishLocked()
                    }
                }
            },
        )
        activeStems = stems
        activeStage = KaraokeStage(stems)
        stems.start()
        publishLocked()
    }

    private fun stopLocked() {
        enabled = false
        activeStems?.stop()
        activeStems = null
        activeStage = null
        readyAnnounced = false
        simpleAllowed = false
        downloadProgress = null
        statusDetail = null
        lastMode = KaraokeMode.OFF
        publishLocked()
    }

    private fun computeMode(stage: KaraokeStage?): KaraokeMode = when {
        !enabled -> KaraokeMode.OFF
        stage?.separating == true -> KaraokeMode.AI
        simpleAllowed -> KaraokeMode.SIMPLE
        else -> KaraokeMode.PREPARING
    }

    private fun publishLocked() {
        val mode = computeMode(activeStage)
        lastMode = mode
        val detail = when (mode) {
            KaraokeMode.OFF -> if (modelDownloading) statusDetail else null
            KaraokeMode.AI -> null
            KaraokeMode.PREPARING -> statusDetail ?: "Разделение вокала (ONNX)…"
            KaraokeMode.SIMPLE -> statusDetail ?: if (readyAnnounced) {
                "Выравнивание вокала…"
            } else {
                "Базовое подавление до готовности AI"
            }
        }
        val next = KaraokeState(
            mode = mode,
            vocalLevel = vocalLevel,
            detail = detail,
            progress = downloadProgress.takeIf { mode != KaraokeMode.AI },
            modelInstalled = KaraokeModel.installed(modelDir),
            modelDownloading = modelDownloading,
        )
        if (next != _state.value) _state.value = next
    }

    companion object {
        const val DEFAULT_VOCAL_LEVEL = 0.1f
        const val SIMPLE_AFTER_MS = 6_000L
    }
}
