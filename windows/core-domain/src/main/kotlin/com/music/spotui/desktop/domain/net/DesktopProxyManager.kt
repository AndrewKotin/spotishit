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

package com.music.spotui.desktop.domain.net

import com.music.spotui.desktop.domain.model.ProxyMode
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

data class SystemProxySnapshot(
    val enabled: Boolean,
    val proxyServer: String,
    val proxyOverride: String = "",
)

data class ProxyEndpoint(
    val type: Proxy.Type,
    val host: String,
    val port: Int,
) {
    fun toJavaProxy(): Proxy = Proxy(type, InetSocketAddress.createUnresolved(host, port))

    fun toUrlString(): String = when (type) {
        Proxy.Type.SOCKS -> "socks5://$host:$port"
        else -> "http://$host:$port"
    }
}

data class ParsedProxyEndpoints(
    val http: ProxyEndpoint? = null,
    val https: ProxyEndpoint? = null,
    val socks: ProxyEndpoint? = null,
    val bypassPatterns: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = http == null && https == null && socks == null

    fun primaryDisplayEndpoint(): ProxyEndpoint? = https ?: http ?: socks

    fun selectFor(scheme: String, host: String): ProxyEndpoint? {
        if (isEmpty || DesktopProxyManager.isBypassed(host, bypassPatterns)) return null
        return when (scheme.lowercase()) {
            "https", "wss" -> https ?: http ?: socks
            "http", "ws" -> http ?: https ?: socks
            "socks", "socks5" -> socks ?: https ?: http
            else -> null
        }
    }
}

/**
 * Central proxy manager shared across the JVM HTTP stack (InnerTube/YouTube Music, Spotify,
 * NewPipe, Orpheon, Google Drive, Lyrics, Artwork, SmartCache) and all FFmpeg child processes
 * (audio playback, music videos, offline downloads).
 *
 * Reads the Windows system proxy (v2RayTun, Clash, v2rayN, Hiddify, Sing-box, etc.) dynamically
 * via [systemProxyReader] with a short cache so toggling VPN/proxy takes effect almost immediately.
 */
object DesktopProxyManager {

    private const val CACHE_TTL_MS = 2_000L
    private val PROXY_ENV_KEYS = listOf(
        "http_proxy", "https_proxy", "all_proxy",
        "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY",
    )

    private val installed = AtomicBoolean(false)

    @Volatile
    var mode: ProxyMode = ProxyMode.SYSTEM
        private set

    @Volatile
    var manualProxyUrl: String = ""
        private set

    /**
     * Pluggable OS reader returning the current system proxy snapshot.
     * On Windows, `Main.kt` binds this to Windows Registry (`HKCU\...\Internet Settings`).
     */
    @Volatile
    var systemProxyReader: () -> SystemProxySnapshot? = { readEnvProxySnapshot() }

    @Volatile
    private var cachedEndpoints: ParsedProxyEndpoints? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    val proxySelector: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val u = uri ?: return listOf(Proxy.NO_PROXY)
            val scheme = u.scheme?.lowercase().orEmpty()
            if (scheme !in setOf("http", "https", "ws", "wss")) {
                return listOf(Proxy.NO_PROXY)
            }
            val host = u.host?.lowercase().orEmpty()
            if (host.isBlank() || isLoopbackHost(host)) {
                return listOf(Proxy.NO_PROXY)
            }
            val endpoint = currentEndpoints().selectFor(scheme, host) ?: return listOf(Proxy.NO_PROXY)
            return listOf(endpoint.toJavaProxy())
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            // Leave failover to the caller; do not permanently blacklist loopback proxy ports.
        }
    }

    fun configure(mode: ProxyMode, manualUrl: String) {
        this.mode = mode
        this.manualProxyUrl = manualUrl.trim()
        invalidateCache()
    }

    fun invalidateCache() {
        cachedEndpoints = null
        cachedAtMs = 0L
    }

    fun installAsJvmDefault() {
        System.setProperty("java.net.useSystemProxies", "true")
        if (installed.compareAndSet(false, true)) {
            ProxySelector.setDefault(proxySelector)
        }
    }

    /** Returns an HTTP proxy URL (`http://host:port`) suitable for FFmpeg, or `null` if direct / SOCKS-only. */
    fun resolveFfmpegHttpProxy(targetUrl: String): String? {
        if (mode == ProxyMode.DIRECT) return null
        val uri = runCatching { URI(targetUrl) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank() || isLoopbackHost(host)) return null
        val endpoints = currentEndpoints()
        if (isBypassed(host, endpoints.bypassPatterns)) return null
        val candidate = when (scheme) {
            "https" -> endpoints.https ?: endpoints.http
            else -> endpoints.http ?: endpoints.https
        } ?: return null
        return if (candidate.type == Proxy.Type.HTTP) candidate.toUrlString() else null
    }

    /** Propagates the active HTTP proxy (or strips inherited proxy vars in `DIRECT` mode) into an FFmpeg process. */
    fun applyToProcessBuilder(pb: ProcessBuilder, targetUrl: String) {
        val env = pb.environment()
        if (mode == ProxyMode.DIRECT) {
            PROXY_ENV_KEYS.forEach { env.remove(it) }
            return
        }
        val proxyUrl = resolveFfmpegHttpProxy(targetUrl)
        if (proxyUrl != null) {
            env["http_proxy"] = proxyUrl
            env["https_proxy"] = proxyUrl
            env["HTTP_PROXY"] = proxyUrl
            env["HTTPS_PROXY"] = proxyUrl
            env["no_proxy"] = "localhost,127.0.0.1"
            env["NO_PROXY"] = "localhost,127.0.0.1"
        }
    }

    fun describeActiveStatus(): String = when (mode) {
        ProxyMode.DIRECT -> "Прямое подключение (без прокси)"
        ProxyMode.MANUAL -> {
            val parsed = parseWindowsProxyServer(manualProxyUrl)
            val primary = parsed.primaryDisplayEndpoint()
            if (primary != null) {
                "Ручной прокси: ${primary.toUrlString()}" +
                    if (primary.type == Proxy.Type.SOCKS) " (FFmpeg поддерживает только HTTP)" else ""
            } else {
                "Ручной прокси не задан — прямое подключение"
            }
        }
        ProxyMode.SYSTEM -> {
            val parsed = currentEndpoints()
            val primary = parsed.http ?: parsed.https ?: parsed.socks
            if (primary != null) {
                "Системный прокси: ${primary.toUrlString()}" +
                    if (parsed.http == null && parsed.https == null && parsed.socks != null) {
                        " (только SOCKS — для FFmpeg нужен HTTP-порт)"
                    } else ""
            } else {
                "Системный прокси выключен — прямое подключение"
            }
        }
    }

    internal fun currentEndpoints(): ParsedProxyEndpoints = when (mode) {
        ProxyMode.DIRECT -> ParsedProxyEndpoints()
        ProxyMode.MANUAL -> parseWindowsProxyServer(manualProxyUrl)
        ProxyMode.SYSTEM -> {
            val now = System.currentTimeMillis()
            val existing = cachedEndpoints
            if (existing != null && now - cachedAtMs < CACHE_TTL_MS) {
                existing
            } else {
                val snapshot = runCatching { systemProxyReader() }.getOrNull()
                val resolved = when {
                    snapshot != null && snapshot.enabled && snapshot.proxyServer.isNotBlank() ->
                        parseWindowsProxyServer(snapshot.proxyServer, snapshot.proxyOverride)
                    else -> {
                        val envSnap = readEnvProxySnapshot()
                        if (envSnap != null && envSnap.enabled) {
                            parseWindowsProxyServer(envSnap.proxyServer, envSnap.proxyOverride)
                        } else {
                            ParsedProxyEndpoints()
                        }
                    }
                }
                cachedEndpoints = resolved
                cachedAtMs = now
                resolved
            }
        }
    }

    internal fun readEnvProxySnapshot(): SystemProxySnapshot? {
        val https = System.getenv("HTTPS_PROXY") ?: System.getenv("https_proxy")
        val http = System.getenv("HTTP_PROXY") ?: System.getenv("http_proxy")
        val all = System.getenv("ALL_PROXY") ?: System.getenv("all_proxy")
        val noProxy = System.getenv("NO_PROXY") ?: System.getenv("no_proxy") ?: ""

        val parts = buildList {
            if (!http.isNullOrBlank()) add("http=${http.trim()}")
            if (!https.isNullOrBlank()) add("https=${https.trim()}")
            if (http.isNullOrBlank() && https.isNullOrBlank() && !all.isNullOrBlank()) {
                add(all.trim())
            }
        }
        if (parts.isEmpty()) return null
        return SystemProxySnapshot(enabled = true, proxyServer = parts.joinToString(";"), proxyOverride = noProxy)
    }

    /**
     * Parses Windows `ProxyServer` strings as well as standard URL formats:
     * - `"127.0.0.1:10809"`
     * - `"http=127.0.0.1:10809;https=127.0.0.1:10809;socks=127.0.0.1:10808"`
     * - `"http://127.0.0.1:7890"` / `"socks5://127.0.0.1:10808"`
     */
    internal fun parseWindowsProxyServer(raw: String, overrideRaw: String = ""): ParsedProxyEndpoints {
        val trimmed = raw.trim()
        val bypass = overrideRaw
            .split(';', ',')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        if (trimmed.isEmpty()) return ParsedProxyEndpoints(bypassPatterns = bypass)

        var http: ProxyEndpoint? = null
        var https: ProxyEndpoint? = null
        var socks: ProxyEndpoint? = null

        val segments = trimmed.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        for (segment in segments) {
            val eq = segment.indexOf('=')
            if (eq > 0 && !segment.substring(0, eq).contains("://")) {
                val key = segment.substring(0, eq).trim().lowercase()
                val value = segment.substring(eq + 1).trim()
                val defaultType = if (key.startsWith("socks")) Proxy.Type.SOCKS else Proxy.Type.HTTP
                val ep = parseSingleEndpoint(value, defaultType) ?: continue
                when (key) {
                    "http" -> http = ep
                    "https" -> https = ep
                    "socks", "socks4", "socks5" -> socks = ep
                }
            } else {
                val ep = parseSingleEndpoint(segment, Proxy.Type.HTTP) ?: continue
                if (ep.type == Proxy.Type.SOCKS) {
                    if (socks == null) socks = ep
                } else {
                    if (http == null) http = ep
                    if (https == null) https = ep
                }
            }
        }
        return ParsedProxyEndpoints(http = http, https = https, socks = socks, bypassPatterns = bypass)
    }

    private fun parseSingleEndpoint(value: String, defaultType: Proxy.Type): ProxyEndpoint? {
        val cleaned = value.trim()
        if (cleaned.isEmpty()) return null
        val withScheme = if (cleaned.contains("://")) cleaned else {
            val prefix = if (defaultType == Proxy.Type.SOCKS) "socks5://" else "http://"
            "$prefix$cleaned"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        val type = when {
            scheme.startsWith("socks") -> Proxy.Type.SOCKS
            scheme == "http" || scheme == "https" -> Proxy.Type.HTTP
            else -> defaultType
        }
        val host = uri.host?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val port = uri.port.takeIf { it in 1..65535 } ?: when (type) {
            Proxy.Type.SOCKS -> 1080
            else -> 8080
        }
        return ProxyEndpoint(type = type, host = host, port = port)
    }

    internal fun isLoopbackHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        return h == "localhost" || h == "127.0.0.1" || h == "::1" || h == "0.0.0.0" || h.endsWith(".localhost")
    }

    internal fun isBypassed(host: String, patterns: List<String>): Boolean {
        if (patterns.isEmpty()) return false
        val h = host.lowercase().trim('[', ']')
        for (pattern in patterns) {
            when {
                pattern == "<local>" -> if (!h.contains('.')) return true
                pattern == "*" -> return true
                pattern.contains('*') -> {
                    val regex = pattern
                        .split('*')
                        .joinToString(".*") { Regex.escape(it) }
                        .let { Regex("^$it$", RegexOption.IGNORE_CASE) }
                    if (regex.matches(h)) return true
                }
                h == pattern -> return true
            }
        }
        return false
    }
}
