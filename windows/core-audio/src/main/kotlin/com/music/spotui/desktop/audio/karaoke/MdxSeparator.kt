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

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.FloatBuffer

/**
 * Separates the vocal from one 44.1 kHz chunk using UVR-MDX-NET 9482 (Ultimate Vocal Remover,
 * MIT licence) on ONNX Runtime for JVM.
 *
 * Not thread-safe; keep one instance per worker thread.
 */
class MdxSeparator(modelPath: String, threads: Int) : Closeable {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        modelPath,
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads.coerceIn(1, 6))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setMemoryPatternOptimization(true)
            setCPUArenaAllocator(true)
        },
    )
    private val inputName = session.inputNames.first()
    private val stft = MdxStft()
    private val spec = FloatArray(4 * MdxStft.DIM_F * MdxStft.DIM_T)
    private val shape = longArrayOf(1, 4, MdxStft.DIM_F.toLong(), MdxStft.DIM_T.toLong())

    /** Writes the separated vocal of [left]/[right] into [vocalLeft]/[vocalRight], all [MdxStft.CHUNK] frames long. */
    fun separate(left: FloatArray, right: FloatArray, vocalLeft: FloatArray, vocalRight: FloatArray) {
        stft.forward(left, right, spec)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(spec), shape).use { input ->
            session.run(mapOf(inputName to input)).use { result ->
                val out = (result.get(0) as OnnxTensor).floatBuffer
                out.rewind()
                out.get(spec, 0, minOf(spec.size, out.remaining()))
            }
        }
        stft.inverse(spec, vocalLeft, vocalRight)
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {
        /** UVR's level correction for this model's vocal before it is subtracted from the mix. */
        const val COMPENSATE = 1.035f
    }
}
