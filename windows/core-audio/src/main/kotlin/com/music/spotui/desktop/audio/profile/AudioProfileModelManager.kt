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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

enum class AudioProfileModelStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    READY,
    ERROR,
}

data class AudioProfileModelState(
    val status: AudioProfileModelStatus = AudioProfileModelStatus.NOT_DOWNLOADED,
    val downloadedFiles: Int = 0,
    val totalFiles: Int = AudioProfileModelManager.MODEL_SPECS.size,
    val progress: Float = 0f,
    val totalBytesOnDisk: Long = 0L,
    val currentFile: String = "",
    val errorMessage: String? = null,
)

data class AudioProfileModelSpec(
    val fileName: String,
    val url: String,
    val label: String?, // null for 56-class Jamendo mood/theme head
    val positiveIndex: Int = 0, // output index in [2] Softmax for binary heads
)

/**
 * Downloads and verifies the official Essentia Discogs-EffNet ONNX bundle
 * (`discogs-effnet-bsdynamic-1.onnx` + 9 binary mood/feature heads + `mtg_jamendo_moodtheme`).
 * Uses JVM default ProxySelector (set by DesktopProxyManager).
 */
class AudioProfileModelManager(
    val modelsDir: File,
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow(computeInitialState())
    val state: StateFlow<AudioProfileModelState> = _state.asStateFlow()

    fun isReady(): Boolean = MODEL_SPECS.all { spec ->
        val f = File(modelsDir, spec.fileName)
        f.isFile && f.length() > 16_384L
    }

    fun fileFor(spec: AudioProfileModelSpec): File = File(modelsDir, spec.fileName)

    fun refreshState() {
        _state.value = computeInitialState()
    }

    private fun computeInitialState(): AudioProfileModelState {
        var readyCount = 0
        var bytes = 0L
        for (spec in MODEL_SPECS) {
            val f = File(modelsDir, spec.fileName)
            if (f.isFile && f.length() > 16_384L) {
                readyCount++
                bytes += f.length()
            }
        }
        return AudioProfileModelState(
            status = if (readyCount == MODEL_SPECS.size) AudioProfileModelStatus.READY else AudioProfileModelStatus.NOT_DOWNLOADED,
            downloadedFiles = readyCount,
            totalFiles = MODEL_SPECS.size,
            progress = readyCount.toFloat() / MODEL_SPECS.size.toFloat(),
            totalBytesOnDisk = bytes,
        )
    }

    suspend fun downloadAll(): Result<Unit> = withContext(Dispatchers.IO) {
        if (_state.value.status == AudioProfileModelStatus.DOWNLOADING) {
            return@withContext Result.success(Unit)
        }
        runCatching {
            modelsDir.mkdirs()
            val total = MODEL_SPECS.size
            var done = 0
            var totalBytes = 0L

            for (spec in MODEL_SPECS) {
                val target = File(modelsDir, spec.fileName)
                if (target.isFile && target.length() > 16_384L) {
                    done++
                    totalBytes += target.length()
                    _state.value = AudioProfileModelState(
                        status = AudioProfileModelStatus.DOWNLOADING,
                        downloadedFiles = done,
                        totalFiles = total,
                        progress = done.toFloat() / total.toFloat(),
                        totalBytesOnDisk = totalBytes,
                        currentFile = spec.fileName,
                    )
                    continue
                }

                _state.value = AudioProfileModelState(
                    status = AudioProfileModelStatus.DOWNLOADING,
                    downloadedFiles = done,
                    totalFiles = total,
                    progress = done.toFloat() / total.toFloat(),
                    totalBytesOnDisk = totalBytes,
                    currentFile = spec.fileName,
                )

                val tmp = File(modelsDir, "${spec.fileName}.tmp")
                val req = Request.Builder()
                    .url(spec.url)
                    .header("User-Agent", "SpotishitDesktop/1.3")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error("HTTP ${resp.code} при загрузке ${spec.fileName}")
                    }
                    val body = resp.body ?: error("Пустой ответ для ${spec.fileName}")
                    val contentLen = body.contentLength()
                    body.byteStream().use { input ->
                        FileOutputStream(tmp).use { output ->
                            val buf = ByteArray(64 * 1024)
                            var fileRead = 0L
                            while (true) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                output.write(buf, 0, r)
                                fileRead += r
                                val frac = if (contentLen > 0L) (fileRead.toFloat() / contentLen.toFloat()).coerceIn(0f, 1f) else 0.5f
                                _state.value = _state.value.copy(
                                    progress = (done + frac) / total.toFloat(),
                                    totalBytesOnDisk = totalBytes + fileRead,
                                )
                            }
                        }
                    }
                }
                if (tmp.length() <= 16_384L) {
                    tmp.delete()
                    error("Повреждённый файл модели: ${spec.fileName}")
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                done++
                totalBytes += target.length()
            }

            _state.value = AudioProfileModelState(
                status = AudioProfileModelStatus.READY,
                downloadedFiles = total,
                totalFiles = total,
                progress = 1f,
                totalBytesOnDisk = totalBytes,
            )
        }.onFailure { err ->
            _state.value = computeInitialState().copy(
                status = AudioProfileModelStatus.ERROR,
                errorMessage = err.message ?: "Не удалось загрузить модели",
            )
        }
    }

    fun deleteModels() {
        MODEL_SPECS.forEach { spec ->
            File(modelsDir, spec.fileName).delete()
            File(modelsDir, "${spec.fileName}.tmp").delete()
        }
        _state.value = computeInitialState()
    }

    companion object {
        const val BACKBONE_FILE = "discogs-effnet-bsdynamic-1.onnx"
        const val JAMENDO_FILE = "mtg_jamendo_moodtheme-discogs-effnet-1.onnx"

        private const val BASE = "https://essentia.upf.edu/models"

        val MODEL_SPECS: List<AudioProfileModelSpec> = listOf(
            AudioProfileModelSpec(
                fileName = BACKBONE_FILE,
                url = "$BASE/feature-extractors/discogs-effnet/$BACKBONE_FILE",
                label = "__backbone__",
            ),
            AudioProfileModelSpec(
                fileName = JAMENDO_FILE,
                url = "$BASE/classification-heads/mtg_jamendo_moodtheme/$JAMENDO_FILE",
                label = null,
            ),
            // Exact positive class indices verified against Essentia *.json metadata:
            AudioProfileModelSpec("mood_relaxed-discogs-effnet-1.onnx", "$BASE/classification-heads/mood_relaxed/mood_relaxed-discogs-effnet-1.onnx", "relaxed", positiveIndex = 1),
            AudioProfileModelSpec("mood_party-discogs-effnet-1.onnx", "$BASE/classification-heads/mood_party/mood_party-discogs-effnet-1.onnx", "party", positiveIndex = 1),
            AudioProfileModelSpec("mood_aggressive-discogs-effnet-1.onnx", "$BASE/classification-heads/mood_aggressive/mood_aggressive-discogs-effnet-1.onnx", "aggressive", positiveIndex = 0),
            AudioProfileModelSpec("mood_happy-discogs-effnet-1.onnx", "$BASE/classification-heads/mood_happy/mood_happy-discogs-effnet-1.onnx", "happy", positiveIndex = 0),
            AudioProfileModelSpec("mood_sad-discogs-effnet-1.onnx", "$BASE/classification-heads/mood_sad/mood_sad-discogs-effnet-1.onnx", "sad", positiveIndex = 1),
            AudioProfileModelSpec("voice_instrumental-discogs-effnet-1.onnx", "$BASE/classification-heads/voice_instrumental/voice_instrumental-discogs-effnet-1.onnx", "voice", positiveIndex = 1),
            AudioProfileModelSpec("danceability-discogs-effnet-1.onnx", "$BASE/classification-heads/danceability/danceability-discogs-effnet-1.onnx", "danceable", positiveIndex = 0),
            AudioProfileModelSpec("mood_acoustic-discogs-effnet-1.onnx", "$BASE/classification-heads/mood_acoustic/mood_acoustic-discogs-effnet-1.onnx", "acoustic", positiveIndex = 0),
            AudioProfileModelSpec("mood_electronic-discogs-effnet-1.onnx", "$BASE/classification-heads/mood_electronic/mood_electronic-discogs-effnet-1.onnx", "electronic", positiveIndex = 0),
        )
    }
}
