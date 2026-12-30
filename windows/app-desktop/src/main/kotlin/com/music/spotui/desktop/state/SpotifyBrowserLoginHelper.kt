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
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

/**
 * Interactive 1-click Spotify login helper that launches a visible Edge/Chrome/Brave app window
 * pointing to the official `accounts.spotify.com` login page using an isolated temporary profile.
 *
 * Once the user finishes signing in, it reads the resulting `sp_dc` cookie over the local
 * debugging socket of that temporary window, closes the window, and deletes the temp profile.
 */
object SpotifyBrowserLoginHelper {
    private const val LOGIN_URL = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
    private const val MAX_WAIT_MS = 5 * 60 * 1000L

    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    fun findSupportedBrowser(): File? {
        val pf86 = System.getenv("ProgramFiles(x86)").orEmpty()
        val pf = System.getenv("ProgramFiles").orEmpty()
        val localAppData = System.getenv("LOCALAPPDATA").orEmpty()

        val candidates = listOf(
            File(pf86, "Microsoft\\Edge\\Application\\msedge.exe"),
            File(pf, "Microsoft\\Edge\\Application\\msedge.exe"),
            File(pf, "Google\\Chrome\\Application\\chrome.exe"),
            File(pf86, "Google\\Chrome\\Application\\chrome.exe"),
            File(localAppData, "Google\\Chrome\\Application\\chrome.exe"),
            File(pf, "BraveSoftware\\Brave-Browser\\Application\\brave.exe"),
        )
        return candidates.firstOrNull { it.isFile }
    }

    fun isSupportedBrowserAvailable(): Boolean = findSupportedBrowser() != null

    suspend fun launchAndCaptureCookie(
        appDataDir: File,
        onStatus: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        val browser = findSupportedBrowser()
            ?: return@withContext Result.failure(IllegalStateException("Не найден Microsoft Edge, Chrome или Brave"))

        val port = runCatching { ServerSocket(0).use { it.localPort } }
            .getOrElse { return@withContext Result.failure(it) }
        val tmpDir = File(appDataDir, "tmp-spotify-login-${System.currentTimeMillis()}").apply { mkdirs() }

        var process: Process? = null
        var webSocket: WebSocket? = null

        try {
            onStatus("Открывается окно входа Spotify (${browser.nameWithoutExtension})…")
            val cmd = listOf(
                browser.absolutePath,
                "--app=$LOGIN_URL",
                "--user-data-dir=${tmpDir.absolutePath}",
                "--remote-debugging-port=$port",
                "--remote-allow-origins=*",
                "--window-size=520,760",
                "--no-first-run",
                "--no-default-browser-check",
                "--disable-background-networking",
            )
            process = ProcessBuilder(cmd).start()

            val wsUrl = waitForDebuggerWsUrl(port, process)
                ?: return@withContext Result.failure(
                    IllegalStateException("Не удалось подключиться к окну входа. Попробуйте способ через буфер обмена."),
                )

            onStatus("Войдите в свой аккаунт Spotify в открывшемся окне…")
            val foundCookie = CompletableDeferred<String>()
            var lastReqId = 0

            val listener = object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val extracted = parseSpDcFromCdpResponse(text)
                    if (extracted != null) {
                        foundCookie.complete(extracted)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    // Window may have been closed by user; outer loop handles process exit
                }
            }

            webSocket = httpClient.newWebSocket(Request.Builder().url(wsUrl).build(), listener)

            val deadline = System.currentTimeMillis() + MAX_WAIT_MS
            while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
                if (foundCookie.isCompleted) {
                    return@withContext Result.success(foundCookie.await())
                }
                if (!process.isAlive) {
                    return@withContext Result.failure(IllegalStateException("Окно входа было закрыто до завершения авторизации"))
                }
                lastReqId++
                webSocket.send("""{"id":$lastReqId,"method":"Storage.getCookies"}""")
                val hit = withTimeoutOrNull(1_200L) { foundCookie.await() }
                if (hit != null) {
                    return@withContext Result.success(hit)
                }
            }

            Result.failure(IllegalStateException("Время ожидания входа истекло"))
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
            // Wait briefly for Windows file locks to release before deleting temp browser profile
            runCatching {
                Thread.sleep(400L)
                tmpDir.deleteRecursively()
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
                    val body = resp.body.string()
                    json.parseToJsonElement(body).jsonObject["webSocketDebuggerUrl"]?.jsonPrimitive?.content
                }
            }.getOrNull()
            if (!ws.isNullOrBlank()) return ws
            delay(250L)
        }
        return null
    }

    internal fun parseSpDcFromCdpResponse(rawJson: String): String? = runCatching {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val cookies = root["result"]?.jsonObject?.get("cookies")?.jsonArray ?: return null
        var spDc: String? = null
        var spKey: String? = null
        for (elem in cookies) {
            val c = elem.jsonObject
            val domain = c["domain"]?.jsonPrimitive?.content.orEmpty()
            if (!domain.contains("spotify.com", ignoreCase = true)) continue
            val name = c["name"]?.jsonPrimitive?.content.orEmpty()
            val value = c["value"]?.jsonPrimitive?.content.orEmpty()
            if (name == "sp_dc" && value.length >= 20) spDc = value
            if (name == "sp_key" && value.isNotBlank()) spKey = value
        }
        if (spDc == null) return null
        if (!spKey.isNullOrBlank()) "sp_dc=$spDc; sp_key=$spKey" else "sp_dc=$spDc"
    }.getOrNull()
}
