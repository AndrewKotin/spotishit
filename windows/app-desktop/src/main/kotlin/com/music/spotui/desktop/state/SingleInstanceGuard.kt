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

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileLock
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Prevents multiple `Spotishit.exe` instances from running simultaneously and stacking duplicate
 * icons in the Windows system tray. Subsequent launches forward a `SHOW` (plus optional file
 * paths) signal to the primary instance over loopback and exit immediately.
 */
class SingleInstanceGuard(
    private val appDataDir: File,
) : Closeable {

    private val lockFile = File(appDataDir, "spotishit.lock")
    private val portFile = File(appDataDir, "spotishit.port")
    private val closed = AtomicBoolean(false)

    private var raf: RandomAccessFile? = null
    private var fileLock: FileLock? = null
    private var serverSocket: ServerSocket? = null
    private var serverThread: Thread? = null

    @Volatile
    private var activationHandler: ((List<File>) -> Unit)? = null

    @Volatile
    private var pendingActivationFiles: List<File>? = null

    /**
     * Attempts to claim the single-instance lock.
     * - Returns `true` if this process is now the primary instance (listening on loopback).
     * - Returns `false` if another instance already holds the lock and was notified.
     */
    fun tryAcquireOrNotify(
        externalFiles: List<File> = emptyList(),
        onActivation: ((List<File>) -> Unit)? = null,
    ): Boolean {
        if (onActivation != null) {
            activationHandler = onActivation
        }
        appDataDir.mkdirs()

        val opened = runCatching { RandomAccessFile(lockFile, "rw") }.getOrNull()
        val acquired = if (opened != null) {
            runCatching { opened.channel.tryLock() }.getOrNull()
        } else {
            null
        }

        if (acquired == null) {
            runCatching { opened?.close() }
            notifyExistingInstance(externalFiles)
            return false
        }

        raf = opened
        fileLock = acquired
        startActivationServer()
        return true
    }

    /** Installs the UI activation callback and replays any activation received before binding. */
    fun setActivationHandler(handler: (List<File>) -> Unit) {
        activationHandler = handler
        val pending = pendingActivationFiles
        pendingActivationFiles = null
        if (pending != null) {
            handler(pending)
        }
    }

    private fun startActivationServer() {
        runCatching {
            val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
            serverSocket = server
            portFile.writeText(server.localPort.toString(), StandardCharsets.UTF_8)
            serverThread = Thread({
                while (!closed.get() && !server.isClosed) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    runCatching { handleClient(client) }
                }
            }, "spotishit-single-instance").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 1_500
            val lines = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8).readLines()
            if (lines.firstOrNull() != "SHOW") return
            val files = lines.drop(1)
                .filter { it.startsWith("FILE:") }
                .map { File(it.removePrefix("FILE:")) }
                .filter { it.isFile }
            val handler = activationHandler
            if (handler != null) {
                handler(files)
            } else {
                pendingActivationFiles = files
            }
        }
    }

    private fun notifyExistingInstance(externalFiles: List<File>) {
        val payload = buildString {
            append("SHOW\n")
            for (f in externalFiles) {
                append("FILE:").append(f.absolutePath).append('\n')
            }
        }.toByteArray(StandardCharsets.UTF_8)

        repeat(4) { attempt ->
            val port = if (portFile.isFile) {
                runCatching { portFile.readText(StandardCharsets.UTF_8).trim().toInt() }.getOrNull()
            } else null
            if (port != null && port in 1..65535) {
                val sent = runCatching {
                    Socket().use { sock ->
                        sock.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_500)
                        sock.soTimeout = 1_500
                        sock.getOutputStream().use { out ->
                            out.write(payload)
                            out.flush()
                        }
                    }
                    true
                }.getOrDefault(false)
                if (sent) return
            }
            if (attempt < 3) {
                runCatching { Thread.sleep(150L) }
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { portFile.delete() }
        runCatching { fileLock?.release() }
        fileLock = null
        runCatching { raf?.close() }
        raf = null
    }
}
