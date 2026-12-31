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

import com.music.spotui.desktop.domain.net.DesktopProxyManager
import com.music.spotui.desktop.platform.windows.WindowsDesktopPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.TimeUnit

enum class BrowserLoginProfile(
    val displayName: String,
    val loginUrl: String,
) {
    SPOTIFY(
        displayName = "Spotify",
        loginUrl = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F",
    ),
    YOUTUBE_MUSIC(
        displayName = "YouTube Music",
        loginUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F",
    ),
    APPLE_MUSIC(
        displayName = "Apple Music",
        loginUrl = "https://music.apple.com/",
    ),
    TIDAL(
        displayName = "Tidal",
        loginUrl = "https://listen.tidal.com/",
    ),
    DEEZER(
        displayName = "Deezer",
        loginUrl = "https://www.deezer.com/login",
    ),
    SOUNDCLOUD(
        displayName = "SoundCloud",
        loginUrl = "https://soundcloud.com/signin",
    ),
    YANDEX_MUSIC(
        displayName = "Яндекс Музыка",
        loginUrl = "https://music.yandex.ru/",
    ),
}

/**
 * Generalized 1-click isolated browser login helper supporting Edge, Chrome, Brave, Vivaldi,
 * Opera, and Yandex Browser on Windows. Automatically propagates the active HTTP proxy from
 * [DesktopProxyManager] so logins work cleanly behind v2RayTun / Clash / v2rayN.
 */
object BrowserSessionLoginHelper {
    private const val MAX_WAIT_MS = 5 * 60 * 1000L

    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    /** Shared persistent browser profile so users only sign in once across launches. */
    fun persistentProfileDir(appDataDir: File): File = File(appDataDir, "browser-login-profile")

    fun clearPersistentProfile(appDataDir: File): Boolean =
        runCatching { persistentProfileDir(appDataDir).deleteRecursively() }.getOrDefault(false)

    fun copyToClipboard(text: String): Boolean = runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        true
    }.getOrDefault(false)

    fun openInDefaultBrowser(url: String): Boolean {
        val opened = runCatching {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(URI(url))
                true
            } else false
        }.getOrDefault(false)
        if (opened) return true
        return if (WindowsDesktopPlatform.isWindowsOs()) {
            runCatching {
                ProcessBuilder("cmd", "/c", "start", "", url).start()
                true
            }.getOrDefault(false)
        } else false
    }

    fun findSupportedBrowser(preferredProgId: String? = null): File? {
        val pf86 = System.getenv("ProgramFiles(x86)").orEmpty()
        val pf = System.getenv("ProgramFiles").orEmpty()
        val localAppData = System.getenv("LOCALAPPDATA").orEmpty()

        val chrome = listOf(
            File(pf, "Google\\Chrome\\Application\\chrome.exe"),
            File(pf86, "Google\\Chrome\\Application\\chrome.exe"),
            File(localAppData, "Google\\Chrome\\Application\\chrome.exe"),
        )
        val brave = listOf(
            File(pf, "BraveSoftware\\Brave-Browser\\Application\\brave.exe"),
            File(localAppData, "BraveSoftware\\Brave-Browser\\Application\\brave.exe"),
        )
        val vivaldi = listOf(
            File(localAppData, "Vivaldi\\Application\\vivaldi.exe"),
            File(pf, "Vivaldi\\Application\\vivaldi.exe"),
        )
        val opera = listOf(
            File(localAppData, "Programs\\Opera\\opera.exe"),
            File(localAppData, "Programs\\Opera GX\\opera.exe"),
        )
        val yandex = listOf(
            File(localAppData, "Yandex\\YandexBrowser\\Application\\browser.exe"),
            File(pf86, "Yandex\\YandexBrowser\\Application\\browser.exe"),
        )
        val edge = listOf(
            File(pf86, "Microsoft\\Edge\\Application\\msedge.exe"),
            File(pf, "Microsoft\\Edge\\Application\\msedge.exe"),
        )

        val prog = preferredProgId?.lowercase().orEmpty()
        val prioritized = buildList {
            when {
                "chrome" in prog -> addAll(chrome)
                "brave" in prog -> addAll(brave)
                "vivaldi" in prog -> addAll(vivaldi)
                "opera" in prog -> addAll(opera)
                "yandex" in prog -> addAll(yandex)
                "edge" in prog -> addAll(edge)
            }
            addAll(chrome)
            addAll(brave)
            addAll(vivaldi)
            addAll(opera)
            addAll(yandex)
            addAll(edge)
        }
        return prioritized.firstOrNull { it.isFile }
    }

    internal fun buildBrowserLaunchArgs(
        browserPath: String,
        loginUrl: String,
        userDataDir: String,
        debugPort: Int,
        proxyUrl: String? = null,
    ): List<String> = buildList {
        add(browserPath)
        add("--new-window")
        add("--window-size=1100,780")
        add("--user-data-dir=$userDataDir")
        add("--remote-debugging-port=$debugPort")
        add("--remote-allow-origins=*")
        add("--no-first-run")
        add("--no-default-browser-check")
        if (!proxyUrl.isNullOrBlank()) {
            add("--proxy-server=$proxyUrl")
        }
        add(loginUrl)
    }

    fun isSupportedBrowserAvailable(): Boolean {
        val progId = if (WindowsDesktopPlatform.isWindowsOs()) WindowsDesktopPlatform.detectDefaultBrowserProgId() else null
        return findSupportedBrowser(progId) != null
    }

    suspend fun launchAndCaptureSession(
        profile: BrowserLoginProfile,
        appDataDir: File,
        onStatus: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        val progId = if (WindowsDesktopPlatform.isWindowsOs()) WindowsDesktopPlatform.detectDefaultBrowserProgId() else null
        val browser = findSupportedBrowser(progId)
            ?: return@withContext Result.failure(
                IllegalStateException("Не найден совместимый браузер (Chrome, Brave, Vivaldi, Opera, Яндекс, Edge)"),
            )

        val port = runCatching { ServerSocket(0).use { it.localPort } }
            .getOrElse { return@withContext Result.failure(it) }
        val profileDir = persistentProfileDir(appDataDir).apply { mkdirs() }

        var process: Process? = null
        var webSocket: WebSocket? = null

        try {
            onStatus("Открывается браузер для входа в ${profile.displayName} (${browser.nameWithoutExtension})…")
            val proxyUrl = DesktopProxyManager.resolveFfmpegHttpProxy(profile.loginUrl)
            val cmd = buildBrowserLaunchArgs(
                browserPath = browser.absolutePath,
                loginUrl = profile.loginUrl,
                userDataDir = profileDir.absolutePath,
                debugPort = port,
                proxyUrl = proxyUrl,
            )
            process = ProcessBuilder(cmd).start()

            val wsUrl = waitForDebuggerWsUrl(port, process)
                ?: return@withContext Result.failure(
                    IllegalStateException("Не удалось подключиться к окну входа ${profile.displayName}"),
                )

            onStatus("Войдите в свой аккаунт ${profile.displayName} в открывшемся окне…")
            val captured = CompletableDeferred<String>()
            var lastReqId = 0

            val listener = object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val extracted = parseSessionFromCdpResponse(profile, text)
                    if (extracted != null) {
                        captured.complete(extracted)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    // Handled by process.isAlive check in loop
                }
            }

            webSocket = httpClient.newWebSocket(Request.Builder().url(wsUrl).build(), listener)

            val deadline = System.currentTimeMillis() + MAX_WAIT_MS
            while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
                if (captured.isCompleted) {
                    return@withContext Result.success(captured.await())
                }
                if (!process.isAlive) {
                    return@withContext Result.failure(
                        IllegalStateException("Окно входа ${profile.displayName} закрыто до завершения авторизации"),
                    )
                }
                lastReqId++
                webSocket.send("""{"id":$lastReqId,"method":"Storage.getCookies"}""")
                val hit = withTimeoutOrNull(1_200L) { captured.await() }
                if (hit != null) {
                    return@withContext Result.success(hit)
                }
            }

            Result.failure(IllegalStateException("Время ожидания входа ${profile.displayName} истекло"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { webSocket?.close(1000, "done") }
            runCatching {
                process?.let { p ->
                    p.destroy()
                    if (!p.waitFor(2, TimeUnit.SECONDS)) {
                        p.destroyForcibly()
                    }
                }
            }
        }
    }

    private suspend fun waitForDebuggerWsUrl(port: Int, process: Process): String? {
        val url = "http://127.0.0.1:$port/json/version"
        val deadline = System.currentTimeMillis() + 10_000L
        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
            if (!process.isAlive) return null
            val ws = runCatching {
                httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    json.parseToJsonElement(body).jsonObject["webSocketDebuggerUrl"]?.jsonPrimitive?.content
                }
            }.getOrNull()
            if (!ws.isNullOrBlank()) return ws
            delay(250L)
        }
        return null
    }

    internal fun parseSessionFromCdpResponse(profile: BrowserLoginProfile, rawJson: String): String? = runCatching {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val cookies = root["result"]?.jsonObject?.get("cookies")?.jsonArray ?: return null
        val collected = LinkedHashMap<String, String>()
        val targetDomain = when (profile) {
            BrowserLoginProfile.SPOTIFY -> "spotify.com"
            BrowserLoginProfile.YOUTUBE_MUSIC -> "youtube.com"
            BrowserLoginProfile.APPLE_MUSIC -> "apple.com"
            BrowserLoginProfile.TIDAL -> "tidal.com"
            BrowserLoginProfile.DEEZER -> "deezer.com"
            BrowserLoginProfile.SOUNDCLOUD -> "soundcloud.com"
            BrowserLoginProfile.YANDEX_MUSIC -> "yandex.ru"
        }
        for (elem in cookies) {
            val c = elem.jsonObject
            val domain = c["domain"]?.jsonPrimitive?.content.orEmpty()
            if (!domain.contains(targetDomain, ignoreCase = true)) continue
            val name = c["name"]?.jsonPrimitive?.content.orEmpty()
            val value = c["value"]?.jsonPrimitive?.content.orEmpty()
            if (name.isNotBlank() && value.isNotBlank()) {
                collected[name] = value
            }
        }
        when (profile) {
            BrowserLoginProfile.SPOTIFY -> {
                val spDc = collected["sp_dc"]?.takeIf { it.length >= 20 } ?: return null
                val spKey = collected["sp_key"]
                if (!spKey.isNullOrBlank()) "sp_dc=$spDc; sp_key=$spKey" else "sp_dc=$spDc"
            }
            BrowserLoginProfile.YOUTUBE_MUSIC -> {
                val hasSapisid = collected.containsKey("SAPISID") || collected.containsKey("__Secure-3PAPISID")
                val hasSid = collected.containsKey("SID") || collected.containsKey("HSID") || collected.containsKey("__Secure-3PSID")
                if (!hasSapisid || !hasSid) return null
                collected.entries.joinToString("; ") { "${it.key}=${it.value}" }
            }
            BrowserLoginProfile.DEEZER -> {
                val arl = collected["arl"]?.takeIf { it.length >= 40 } ?: return null
                "arl=$arl"
            }
            BrowserLoginProfile.SOUNDCLOUD -> {
                val token = collected["oauth_token"]?.takeIf { it.length >= 10 } ?: return null
                "oauth_token=$token"
            }
            BrowserLoginProfile.APPLE_MUSIC -> {
                val token = collected["media-user-token"]?.takeIf { it.length >= 10 } ?: return null
                "media-user-token=$token"
            }
            BrowserLoginProfile.TIDAL -> {
                val authCookie = listOf("token", "tidal_session", "oAuthToken", "_tidal_session")
                    .firstOrNull { !collected[it].isNullOrBlank() && collected[it]!!.length >= 10 }
                if (authCookie != null) {
                    collected.entries.joinToString("; ") { "${it.key}=${it.value}" }
                } else null
            }
            BrowserLoginProfile.YANDEX_MUSIC -> {
                val sid = collected["Session_id"]?.takeIf { it.length >= 15 } ?: return null
                if (sid.isNotBlank()) {
                    collected.entries.joinToString("; ") { "${it.key}=${it.value}" }
                } else null
            }
        }
    }.getOrNull()
}
