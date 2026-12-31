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

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.music.spotui.desktop.domain.net.DesktopProxyManager
import com.music.spotui.desktop.domain.recommendation.AUDIO_PROFILE_DIM
import com.music.spotui.desktop.domain.recommendation.AUDIO_PROFILE_VERSION
import com.music.spotui.desktop.domain.recommendation.AudioProfileEdge
import com.music.spotui.desktop.domain.recommendation.AudioProfileEdges
import com.music.spotui.desktop.domain.recommendation.AudioProfileFeatures
import com.music.spotui.desktop.domain.recommendation.AudioProfileMath
import com.music.spotui.desktop.domain.recommendation.JAMENDO_THEMES
import com.music.spotui.desktop.domain.recommendation.TrackAudioProfile
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Native JVM implementation of `dok2d/Madok.Media`'s `audio-profile` worker using
 * bundled FFmpeg (16 kHz mono f32le decode) and ONNX Runtime (`discogs-effnet-bsdynamic-1.onnx`
 * + 9 binary heads + 56-class `mtg_jamendo_moodtheme`).
 *
 * Thread-safe via synchronization around lazy ONNX sessions; runs inference on CPU with 2 threads
 * so background scanning stays responsive.
 */
class AudioProfileAnalyzer(
    val modelManager: AudioProfileModelManager,
    private val ffmpegPathProvider: () -> String?,
) : Closeable {

    private val lock = Any()
    private var backbone: OrtSession? = null
    private var backboneInput: String = ""
    private var backboneOutput: String = ""
    private val heads = LinkedHashMap<AudioProfileModelSpec, Triple<OrtSession, String, String>>()
    private var env: OrtEnvironment? = null

    fun analyzeFile(trackId: String, file: File): Result<TrackAudioProfile> = runCatching {
        check(file.isFile && file.length() > 0L) { "Файл недоступен: ${file.name}" }
        check(modelManager.isReady()) { "ONNX-модели audio-profile ещё не загружены" }

        val ffmpeg = ffmpegPathProvider() ?: error("FFmpeg не найден")
        val pcm = decode16kMono(ffmpeg, file)
        check(pcm.size >= 3 * AudioProfileDsp.SAMPLE_RATE) { "Трек слишком короткий (< 3 с)" }

        val trim = AudioProfileDsp.analyzeLoudnessAndTrim(pcm)
        val music = pcm.copyOfRange(trim.startSample, trim.endSample)
        check(music.size >= 3 * AudioProfileDsp.SAMPLE_RATE) { "Активного звука меньше 3 с" }

        val (patchCount, packedPatches) = AudioProfileDsp.extractEffnetPatches(music)
        check(patchCount > 0) { "Не удалось построить mel-патчи" }

        val (embeddings, mlScores, jamendoScores) = synchronized(lock) {
            ensureSessionsLocked()
            val emb = runBackboneLocked(patchCount, packedPatches)
            val (ml, jam) = runHeadsLocked(patchCount, emb)
            Triple(emb, ml, jam)
        }

        val meanZ = meanNormalize(embeddings, 0, patchCount)
        val startPatchEnd = min(20, patchCount)
        val endPatchStart = max(0, patchCount - 20)
        val startZ = meanNormalize(embeddings, 0, startPatchEnd)
        val endZ = meanNormalize(embeddings, endPatchStart, patchCount)

        val qMean = AudioProfileMath.quantizeVector(meanZ) ?: error("Ошибка квантизации mean_z")
        val qStart = AudioProfileMath.quantizeVector(startZ) ?: error("Ошибка квантизации start_z")
        val qEnd = AudioProfileMath.quantizeVector(endZ) ?: error("Ошибка квантизации end_z")

        val window = 20 * AudioProfileDsp.SAMPLE_RATE
        val startAudio = music.copyOfRange(0, min(window, music.size))
        val endAudio = music.copyOfRange(max(0, music.size - window), music.size)
        val midLen = min(60 * AudioProfileDsp.SAMPLE_RATE, music.size)
        val midOffset = max(0, (music.size - midLen) / 2)
        val midAudio = music.copyOfRange(midOffset, midOffset + midLen)

        val centerRhythm = AudioProfileDsp.computeRhythm(midAudio, includeCycles = true)
        val startRhythm = AudioProfileDsp.computeRhythm(startAudio, includeCycles = false)
        val endRhythm = AudioProfileDsp.computeRhythm(endAudio, includeCycles = false)
        val (startKey, startScale, startKeyStrength) = AudioProfileDsp.estimateKey(startAudio)
        val (endKey, endScale, endKeyStrength) = AudioProfileDsp.estimateKey(endAudio)

        val features = AudioProfileFeatures(
            duration = pcm.size.toDouble() / AudioProfileDsp.SAMPLE_RATE,
            intro = trim.introSec,
            outro = trim.outroSec,
            lufs = trim.lufs,
            spread = trim.spread,
            bpm = centerRhythm.bpm,
            confidence = centerRhythm.confidence,
            onsets = centerRhythm.onsets,
            percival = centerRhythm.percival,
            cycles = centerRhythm.cycles,
            ml = mlScores,
        )
        val edges = AudioProfileEdges(
            start = AudioProfileEdge(
                bpm = startRhythm.bpm,
                confidence = startRhythm.confidence,
                key = startKey,
                scale = startScale,
                keyStrength = startKeyStrength,
                onsets = startRhythm.onsets,
                lu = trim.startLu,
                spread = trim.startSpread,
                bands = AudioProfileDsp.computeBands(startAudio),
            ),
            end = AudioProfileEdge(
                bpm = endRhythm.bpm,
                confidence = endRhythm.confidence,
                key = endKey,
                scale = endScale,
                keyStrength = endKeyStrength,
                onsets = endRhythm.onsets,
                lu = trim.endLu,
                spread = trim.endSpread,
                bands = AudioProfileDsp.computeBands(endAudio),
            ),
        )

        TrackAudioProfile(
            trackId = trackId,
            version = AUDIO_PROFILE_VERSION,
            backend = "cpu",
            features = features,
            themes = jamendoScores,
            edges = edges,
            meanVec = qMean,
            startVec = qStart,
            endVec = qEnd,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    private fun decode16kMono(ffmpegPath: String, file: File): FloatArray {
        val pb = ProcessBuilder(
            ffmpegPath, "-nostdin", "-hide_banner", "-nostats",
            "-threads", "1",
            "-i", file.absolutePath,
            "-map", "0:a:0",
            "-t", "3600",
            "-ar", AudioProfileDsp.SAMPLE_RATE.toString(),
            "-ac", "1",
            "-f", "f32le",
            "pipe:1",
        )
        DesktopProxyManager.applyToProcessBuilder(pb, file.toURI().toString())
        pb.redirectError(ProcessBuilder.Redirect.DISCARD)

        val proc = pb.start()
        val bytes = proc.inputStream.use { it.readBytes() }
        val finished = proc.waitFor(120, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            error("Таймаут декодирования FFmpeg")
        }
        check(proc.exitValue() == 0 && bytes.size >= 4) { "FFmpeg не смог декодировать ${file.name}" }

        val floatCount = bytes.size / 4
        val floats = FloatArray(floatCount)
        ByteBuffer.wrap(bytes, 0, floatCount * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
        return floats
    }

    private fun ensureSessionsLocked() {
        if (backbone != null && heads.size == AudioProfileModelManager.MODEL_SPECS.size - 1) return
        val ort = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setMemoryPatternOptimization(true)
        }
        if (backbone == null) {
            val spec = AudioProfileModelManager.MODEL_SPECS.first()
            val s = ort.createSession(modelManager.fileFor(spec).absolutePath, opts)
            backbone = s
            backboneInput = s.inputNames.first()
            backboneOutput = s.outputNames.firstOrNull { it.endsWith(":1") || it.contains("embedding", ignoreCase = true) }
                ?: s.outputNames.elementAtOrNull(1)
                ?: s.outputNames.first()
        }
        for (spec in AudioProfileModelManager.MODEL_SPECS.drop(1)) {
            if (spec in heads) continue
            val s = ort.createSession(modelManager.fileFor(spec).absolutePath, opts)
            val inName = s.inputNames.first()
            val outName = if (spec.label == null) {
                s.outputNames.firstOrNull { it.contains("Sigmoid", ignoreCase = true) } ?: s.outputNames.first()
            } else {
                s.outputNames.firstOrNull { it.contains("Softmax", ignoreCase = true) } ?: s.outputNames.first()
            }
            heads[spec] = Triple(s, inName, outName)
        }
    }

    private fun runBackboneLocked(patchCount: Int, packedPatches: FloatArray): FloatArray {
        val ort = env!!
        val session = backbone!!
        val patchFloats = AudioProfileDsp.PATCH_FRAMES * AudioProfileDsp.MEL_BANDS
        val batchSize = 32
        val embeddings = FloatArray(patchCount * AUDIO_PROFILE_DIM)

        var start = 0
        while (start < patchCount) {
            val n = min(batchSize, patchCount - start)
            val buf = FloatBuffer.wrap(packedPatches, start * patchFloats, n * patchFloats)
            val shape = longArrayOf(n.toLong(), AudioProfileDsp.PATCH_FRAMES.toLong(), AudioProfileDsp.MEL_BANDS.toLong())
            OnnxTensor.createTensor(ort, buf, shape).use { input ->
                session.run(mapOf(backboneInput to input), setOf(backboneOutput)).use { results ->
                    val tensor = (results.get(backboneOutput).orElse(results.get(0))) as OnnxTensor
                    val out = tensor.floatBuffer
                    out.rewind()
                    out.get(embeddings, start * AUDIO_PROFILE_DIM, n * AUDIO_PROFILE_DIM)
                }
            }
            start += n
        }
        return embeddings
    }

    private fun runHeadsLocked(patchCount: Int, embeddings: FloatArray): Pair<Map<String, Double>, FloatArray> {
        val ort = env!!
        val mlScores = LinkedHashMap<String, Double>()
        val jamendoScores = FloatArray(JAMENDO_THEMES.size)
        val shape = longArrayOf(patchCount.toLong(), AUDIO_PROFILE_DIM.toLong())

        OnnxTensor.createTensor(ort, FloatBuffer.wrap(embeddings), shape).use { input ->
            for ((spec, triple) in heads) {
                val (session, inName, outName) = triple
                session.run(mapOf(inName to input), setOf(outName)).use { results ->
                    val tensor = (results.get(outName).orElse(results.get(0))) as OnnxTensor
                    val fb = tensor.floatBuffer
                    fb.rewind()
                    if (spec.label == null) {
                        val cols = JAMENDO_THEMES.size
                        val acc = DoubleArray(cols)
                        for (r in 0 until patchCount) {
                            for (c in 0 until cols) {
                                if (fb.hasRemaining()) acc[c] += fb.get().toDouble()
                            }
                        }
                        for (c in 0 until cols) {
                            jamendoScores[c] = (acc[c] / patchCount).toFloat().coerceIn(0f, 1f)
                        }
                    } else {
                        val idx = spec.positiveIndex.coerceIn(0, 1)
                        var sum = 0.0
                        for (r in 0 until patchCount) {
                            val v0 = if (fb.hasRemaining()) fb.get().toDouble() else 0.0
                            val v1 = if (fb.hasRemaining()) fb.get().toDouble() else 0.0
                            sum += if (idx == 0) v0 else v1
                        }
                        mlScores[spec.label] = (sum / patchCount).coerceIn(0.0, 1.0)
                    }
                }
            }
        }
        return mlScores to jamendoScores
    }

    private fun meanNormalize(embeddings: FloatArray, fromRow: Int, toRow: Int): FloatArray {
        val count = max(1, toRow - fromRow)
        val out = FloatArray(AUDIO_PROFILE_DIM)
        for (r in fromRow until toRow) {
            val off = r * AUDIO_PROFILE_DIM
            for (c in 0 until AUDIO_PROFILE_DIM) {
                out[c] += embeddings[off + c]
            }
        }
        var normSq = 0.0
        for (c in 0 until AUDIO_PROFILE_DIM) {
            val v = out[c] / count
            out[c] = v
            normSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(normSq).toFloat()
        if (norm > 0f) {
            for (c in 0 until AUDIO_PROFILE_DIM) out[c] /= norm
        }
        return out
    }

    override fun close() {
        synchronized(lock) {
            runCatching { backbone?.close() }
            backbone = null
            heads.values.forEach { (s, _, _) -> runCatching { s.close() } }
            heads.clear()
        }
    }
}
