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

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * The vocal separation model karaoke uses: UVR-MDX-NET 9482 from the Ultimate Vocal Remover
 * project's public model release (MIT licence). Downloaded once on first use into `modelDir`
 * with resumable HTTP Range transfers, pinned by exact byte size and SHA-256 checksum.
 */
object KaraokeModel {
    const val URL = "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/UVR_MDXNET_9482.onnx"
    const val SIZE = 29_704_436L
    const val SHA256 = "f4f365207c56deb115bceedff3ad8fe98a751c745f9e370cecec6226b8b47184"
    private const val NAME = "UVR_MDXNET_9482.onnx"

    fun file(modelDir: File): File = File(modelDir, NAME)

    /** True when the verified model file is present on disk. */
    fun installed(modelDir: File): Boolean = file(modelDir).let { it.isFile && it.length() == SIZE }

    /** Downloads and verifies the model on a worker thread. */
    @Synchronized
    fun download(modelDir: File, progress: (Long, Long) -> Unit) {
        if (!installed(modelDir)) {
            fetch(URL, file(modelDir), SIZE, SHA256, progress)
        }
    }

    /** Removes both the model and any partial download file. */
    @Synchronized
    fun delete(modelDir: File) {
        val target = file(modelDir)
        runCatching { target.delete() }
        runCatching { File(target.path + ".part").delete() }
    }

    /**
     * Stores the file at [address] as [target] when it has [size] bytes and matches [sha256].
     * Interrupted transfers stay in a `.part` sibling file so the next call resumes via Range.
     */
    internal fun fetch(address: String, target: File, size: Long, sha256: String, progress: (Long, Long) -> Unit) {
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        if (part.exists() && part.length() >= size) part.delete()
        val connection = open(address, if (part.exists()) part.length() else 0L)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val continued = connection.responseCode == HttpURLConnection.HTTP_PARTIAL && part.exists()
            var done = if (continued) part.length() else 0L
            if (continued) digest.updateWith(part)
            connection.inputStream.use { input ->
                FileOutputStream(part, continued).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var last = done
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        if (done > size) break
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        if (done - last >= 256 * 1024) {
                            last = done
                            progress(done, size)
                        }
                    }
                }
            }
            if (done < size) throw IOException("Загрузка модели прервана до завершения")
            if (done > size || digest.hex() != sha256) {
                part.delete()
                throw IOException("Контрольная сумма модели не совпадает с опубликованным файлом")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw IOException("Не удалось сохранить файл модели")
            progress(size, size)
        } finally {
            connection.disconnect()
        }
    }

    private fun open(address: String, from: Long): HttpURLConnection {
        var current = address
        repeat(6) {
            val connection = (URI(current).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Spotishit-Desktop")
                if (from > 0L) setRequestProperty("Range", "bytes=$from-")
            }
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK || (code == HttpURLConnection.HTTP_PARTIAL && from > 0L)) {
                return connection
            }
            val next = connection.getHeaderField("Location")
            connection.disconnect()
            if (code !in 300..399) throw IOException("Сервер вернул HTTP $code при загрузке модели")
            if (next == null) throw IOException("Редирект без адреса при загрузке модели")
            current = URI(current).resolve(next).toString()
            require(current.startsWith("https://")) { "Модель загружается только по HTTPS" }
        }
        throw IOException("Слишком много редиректов при загрузке модели")
    }

    /**
     * Removes [target] when its SHA-256 does not match [sha256], so the next start downloads a clean copy.
     */
    internal fun removeDamaged(target: File, sha256: String = SHA256) {
        if (!target.isFile) return
        val stored = runCatching {
            MessageDigest.getInstance("SHA-256").apply { updateWith(target) }.hex()
        }.getOrNull()
        if (stored != sha256) {
            runCatching { target.delete() }
        }
    }

    private fun MessageDigest.updateWith(file: File) {
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                update(buf, 0, n)
            }
        }
    }

    private fun MessageDigest.hex(): String =
        digest().joinToString("") { "%02x".format(it) }
}
