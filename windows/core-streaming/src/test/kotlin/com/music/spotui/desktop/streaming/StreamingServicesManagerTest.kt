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

package com.music.spotui.desktop.streaming

import com.metrolist.innertube.YouTube
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class StreamingServicesManagerTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private var plexPollCount = 0
    private var tidalPollCount = 0
    private var jellyfinQcPollCount = 0

    @Before
    fun setUp() {
        plexPollCount = 0
        tidalPollCount = 0
        jellyfinQcPollCount = 0
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val port = server.address.port
        baseUrl = "http://127.0.0.1:$port"

        server.createContext("/Users/AuthenticateByName") { ex ->
            val body = String(ex.requestBody.readBytes(), StandardCharsets.UTF_8)
            if (body.contains("goodpass")) {
                respondJson(ex, 200, """{"AccessToken":"jf-token-123","User":{"Name":"Andrew","Id":"u-42"}}""")
            } else {
                respondJson(ex, 401, """{"Message":"Invalid credentials"}""")
            }
        }

        server.createContext("/rest/ping.view") { ex ->
            val q = ex.requestURI.rawQuery.orEmpty()
            val params = q.split('&').associate {
                val i = it.indexOf('=')
                if (i <= 0) it to "" else it.substring(0, i) to it.substring(i + 1)
            }
            val expectedToken = StreamingServicesManager.md5Hex("subpass${params["s"].orEmpty()}")
            if (params["u"] == "andrew" && params["t"] == expectedToken) {
                respondJson(ex, 200, """{"subsonic-response":{"status":"ok","version":"1.16.1"}}""")
            } else {
                respondJson(ex, 200, """{"subsonic-response":{"status":"failed","error":{"code":40,"message":"Wrong username or password"}}}""")
            }
        }

        server.createContext("/api/v2/pins") { ex ->
            if (ex.requestMethod == "POST") {
                respondJson(ex, 201, """{"id":777,"code":"ABCD"}""")
            } else {
                plexPollCount++
                if (plexPollCount >= 2) {
                    respondJson(ex, 200, """{"id":777,"code":"ABCD","authToken":"plex-tok-999"}""")
                } else {
                    respondJson(ex, 200, """{"id":777,"code":"ABCD","authToken":null}""")
                }
            }
        }

        server.createContext("/api/v2/user") { ex ->
            val tok = ex.requestHeaders.getFirst("X-Plex-Token")
            if (tok == "plex-tok-999") {
                respondJson(ex, 200, """{"username":"plexandrew","title":"Andrew P."}""")
            } else {
                respondJson(ex, 401, """{"errors":[{"message":"Unauthorized"}]}""")
            }
        }

        server.createContext("/v1/oauth2/device_authorization") { ex ->
            respondJson(ex, 200, """{"deviceCode":"dev-123","userCode":"TIDAL-7","verificationUriComplete":"link.tidal.com/TIDAL-7"}""")
        }

        server.createContext("/v1/oauth2/token") { ex ->
            tidalPollCount++
            if (tidalPollCount >= 2) {
                respondJson(ex, 200, """{"access_token":"tidal-tok-555","user":{"username":"tidalandrew","userId":"77"}}""")
            } else {
                respondJson(ex, 400, """{"error":"authorization_pending"}""")
            }
        }

        server.createContext("/QuickConnect/Initiate") { ex ->
            respondJson(ex, 200, """{"Secret":"qc-sec-1","Code":"482910"}""")
        }

        server.createContext("/QuickConnect/Connect") { ex ->
            jellyfinQcPollCount++
            respondJson(ex, 200, """{"Authenticated":${jellyfinQcPollCount >= 2}}""")
        }

        server.createContext("/Users/AuthenticateWithQuickConnect") { ex ->
            respondJson(ex, 200, """{"AccessToken":"jf-qc-tok","User":{"Name":"AndrewQC","Id":"u-qc"}}""")
        }

        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
        YouTube.cookie = null
        YouTube.useLoginForBrowse = false
    }

    @Test
    fun connectsJellyfinSubsonicPlexAndYouTubeMusic() = runTest {
        val tempDir = Files.createTempDirectory("spotishit-services-test-").toFile()
        try {
            val storeFile = tempDir.resolve("services-auth.json")
            val manager = StreamingServicesManager(
                storeFile = storeFile,
                plexBaseUrl = baseUrl,
                tidalAuthBaseUrl = baseUrl,
            )

            // Jellyfin wrong password fails, correct succeeds
            assertTrue(manager.connectJellyfin(baseUrl, "andrew", "bad").isFailure)
            val jf = manager.connectJellyfin(baseUrl, "andrew", "goodpass").getOrThrow()
            assertEquals("jf-token-123", jf.token)
            assertEquals("Andrew", jf.accountLabel)

            // Subsonic salted MD5 ping succeeds
            val sub = manager.connectSubsonic(baseUrl, "andrew", "subpass").getOrThrow()
            assertEquals("andrew", sub.accountLabel)
            assertTrue(manager.state.value.isConnected(StreamingServiceId.SUBSONIC))

            // Plex PIN OAuth polls and fetches username
            var openedUrl = ""
            val plex = manager.connectPlexWithPin(
                openBrowser = { openedUrl = it },
                pollIntervalMs = 20L,
                maxWaitMs = 2_000L,
            ).getOrThrow()
            assertTrue(openedUrl.contains("ABCD"))
            assertEquals("plex-tok-999", plex.token)
            assertEquals("plexandrew", plex.accountLabel)

            // YouTube Music applies cookie to InnerTube YouTube singleton and persists across reload
            val ytRes = manager.connectYouTubeMusic("SAPISID=abc123; SID=sid999")
            assertTrue(ytRes.isSuccess)
            assertEquals("SAPISID=abc123; SID=sid999", YouTube.cookie)
            assertTrue(YouTube.useLoginForBrowse)

            // Reload manager from disk
            YouTube.cookie = null
            YouTube.useLoginForBrowse = false
            val reloaded = StreamingServicesManager(storeFile = storeFile, plexBaseUrl = baseUrl)
            assertTrue(reloaded.state.value.isConnected(StreamingServiceId.JELLYFIN))
            assertTrue(reloaded.state.value.isConnected(StreamingServiceId.PLEX))
            assertEquals("SAPISID=abc123; SID=sid999", YouTube.cookie)
            assertTrue(YouTube.useLoginForBrowse)

            reloaded.disconnect(StreamingServiceId.YOUTUBE_MUSIC)
            assertFalse(reloaded.state.value.isConnected(StreamingServiceId.YOUTUBE_MUSIC))
            assertNull(YouTube.cookie)

            // Tidal Device Code OAuth flow
            var tidalUrl = ""
            val tidal = manager.connectTidalWithDeviceCode(
                openBrowser = { tidalUrl = it },
                pollIntervalMs = 20L,
                maxWaitMs = 2_000L,
            ).getOrThrow()
            assertEquals("https://link.tidal.com/TIDAL-7", tidalUrl)
            assertEquals("tidal-tok-555", tidal.token)
            assertEquals("tidalandrew", tidal.accountLabel)

            // Jellyfin Quick Connect flow
            var jfUrl = ""
            val jfQc = manager.connectJellyfinWithQuickConnect(
                serverUrl = baseUrl,
                openBrowser = { jfUrl = it },
                pollIntervalMs = 20L,
                maxWaitMs = 2_000L,
            ).getOrThrow()
            assertEquals("$baseUrl/web/#/quickconnect", jfUrl)
            assertEquals("jf-qc-tok", jfQc.token)
            assertEquals("AndrewQC", jfQc.accountLabel)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun respondJson(ex: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
