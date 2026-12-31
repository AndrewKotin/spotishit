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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Lightweight background reachability monitor for Windows desktop.
 * Uses fast TCP probes to well-known endpoints with zero DNS/HTTP overhead when offline.
 */
class NetworkMonitor(
    private val scope: CoroutineScope,
    private val checkIntervalMs: Long = 25_000L,
    private val timeoutMs: Int = 2_500,
) {
    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                _isOnline.value = probeConnectivity()
                delay(checkIntervalMs)
            }
        }
    }

    /** Triggers an immediate connectivity recheck on the IO dispatcher. */
    fun recheckNow(onResult: ((Boolean) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val online = probeConnectivity()
            _isOnline.value = online
            onResult?.invoke(online)
        }
    }

    private suspend fun probeConnectivity(): Boolean = withContext(Dispatchers.IO) {
        tryConnect("1.1.1.1", 443) || tryConnect("open.spotify.com", 443)
    }

    private fun tryConnect(host: String, port: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            true
        }
    }.getOrDefault(false)
}
