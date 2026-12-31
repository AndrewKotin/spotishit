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

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class GoogleDriveServiceTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val receivedRequests = CopyOnWriteArrayList<RecordedRequest>()
    private var lastUploadedBytes: ByteArray = ByteArray(0)
    private var nextDeleteCode: Int = 204
    private var homeFolderExists: Boolean = false

    private data class RecordedRequest(
        val method: String,
        val path: String,
        val query: String,
        val auth: String?,
        val bodyText: String,
    )

    @Before
    fun setUp() {
        receivedRequests.clear()
        lastUploadedBytes = ByteArray(0)
        nextDeleteCode = 204
        homeFolderExists = false

        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val port = server.address.port
        baseUrl = "http://127.0.0.1:$port"

        server.createContext("/drive/v3/about") { ex ->
            val raw = ex.requestBody.readBytes()
            receivedRequests += RecordedRequest(ex.requestMethod, ex.requestURI.path, ex.requestURI.rawQuery.orEmpty(), ex.requestHeaders.getFirst("Authorization"), String(raw))
            respondJson(
                ex,
                200,
                """{"user":{"displayName":"Andrew","emailAddress":"andrew@example.com","photoLink":"https://example.com/p.png"},"storageQuota":{"usage":"1048576","limit":"16106127360"}}""",
            )
        }

        server.createContext("/drive/v3/files") { ex ->
            val raw = ex.requestBody.readBytes()
            val path = ex.requestURI.path
            val query = ex.requestURI.rawQuery.orEmpty()
            receivedRequests += RecordedRequest(ex.requestMethod, path, query, ex.requestHeaders.getFirst("Authorization"), String(raw, StandardCharsets.UTF_8))

            when {
                ex.requestMethod == "DELETE" -> {
                    ex.sendResponseHeaders(nextDeleteCode, -1)
                    ex.close()
                }
                ex.requestMethod == "GET" && query.contains("alt=media") -> {
                    val data = "hello-backup-json".toByteArray(StandardCharsets.UTF_8)
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, data.size.toLong())
                    ex.responseBody.use { it.write(data) }
                }
                ex.requestMethod == "GET" -> {
                    val filesJson = when {
                        query.contains("home") && !homeFolderExists -> "[]"
                        query.contains("home") && homeFolderExists ->
                            """[{"id":"folder-home","name":"Spotishit","mimeType":"application/vnd.google-apps.folder","appProperties":{"kind":"home"}}]"""
                        query.contains("song") ->
                            """[{"id":"song-1","name":"01 Track.m4a","size":"2048","modifiedTime":"2026-12-31T10:00:00Z","description":"My Song\nMy Artist\nMy Album","appProperties":{"kind":"song","track":"sp123","source":"orpheon","tier":"high","asset":"a1","container":"m4a","quality":"AAC 256","ms":"180000","explicit":"1","cover":"https://img/c.jpg"}}]"""
                        else -> "[]"
                    }
                    respondJson(ex, 200, """{"files":$filesJson}""")
                }
                ex.requestMethod == "POST" -> {
                    homeFolderExists = true
                    respondJson(
                        ex,
                        200,
                        """{"id":"folder-home","name":"Spotishit","mimeType":"application/vnd.google-apps.folder","appProperties":{"kind":"home"}}""",
                    )
                }
                else -> respondJson(ex, 405, """{"error":{"message":"Method not allowed"}}""")
            }
        }

        server.createContext("/upload/drive/v3/files") { ex ->
            val raw = ex.requestBody.readBytes()
            val query = ex.requestURI.rawQuery.orEmpty()
            receivedRequests += RecordedRequest(ex.requestMethod, ex.requestURI.path, query, ex.requestHeaders.getFirst("Authorization"), String(raw, StandardCharsets.UTF_8))
            if (query.contains("uploadType=resumable")) {
                ex.responseHeaders.add("Location", "$baseUrl/resumable-session/abc")
                ex.sendResponseHeaders(200, -1)
                ex.close()
            } else {
                respondJson(
                    ex,
                    200,
                    """{"id":"backup-1","name":"PC backup.json","size":"${raw.size}","modifiedTime":"2026-12-31T12:00:00Z","appProperties":{"kind":"backup","device":"win-1","model":"Windows PC","phone":"MYPC"}}""",
                )
            }
        }

        server.createContext("/resumable-session/abc") { ex ->
            val raw = ex.requestBody.readBytes()
            lastUploadedBytes = raw
            receivedRequests += RecordedRequest(ex.requestMethod, ex.requestURI.path, "", ex.requestHeaders.getFirst("Authorization"), "")
            respondJson(
                ex,
                200,
                """{"id":"song-uploaded","name":"Track.m4a","size":"${raw.size}","modifiedTime":"2026-12-31T12:05:00Z","description":"Song\nArtist\nAlbum","appProperties":{"kind":"song","track":"t1","source":"desktop","tier":"high","container":"m4a","ms":"120000"}}""",
            )
        }

        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun apiClientHandlesAboutFoldersUploadsReadsListsAndDeletes() {
        val client = GoogleDriveApiClient(tokenProvider = { "test-token" }, baseUrl = baseUrl)

        val account = client.about()
        assertEquals("Andrew", account.displayName)
        assertEquals("andrew@example.com", account.email)
        assertEquals(1048576L, account.usedBytes)
        assertEquals(16106127360L, account.limitBytes)

        val createdHome = client.ensureHomeFolder()
        assertEquals("folder-home", createdHome.id)
        val existingHome = client.ensureHomeFolder()
        assertEquals("folder-home", existingHome.id)

        val backup = client.writeMultipart(
            name = "PC backup.json",
            mimeType = "application/json",
            bytes = """{"ok":true}""".toByteArray(StandardCharsets.UTF_8),
            appProperties = mapOf("kind" to "backup", "device" to "win-1"),
            parentId = createdHome.id,
        )
        assertEquals("backup-1", backup.id)

        val tmpAudio: File = Files.createTempFile("spotishit-drive-test-", ".m4a").toFile()
        try {
            val payload = ByteArray(1024) { (it % 127).toByte() }
            tmpAudio.writeBytes(payload)
            var lastProgress = 0f
            val uploaded = client.uploadResumable(
                name = "Track.m4a",
                mimeType = "audio/mp4",
                file = tmpAudio,
                appProperties = mapOf("kind" to "song", "track" to "t1"),
                parentId = createdHome.id,
                description = "Song\nArtist\nAlbum",
                onProgress = { lastProgress = it },
            )
            assertEquals("song-uploaded", uploaded.id)
            assertArrayEquals(payload, lastUploadedBytes)
            assertEquals(1f, lastProgress, 0.01f)
        } finally {
            tmpAudio.delete()
        }

        val bytes = client.readBytes("backup-1")
        assertEquals("hello-backup-json", String(bytes, StandardCharsets.UTF_8))

        val songs = client.listByKinds(listOf(GoogleDriveApiClient.KIND_SONG))
        assertEquals(1, songs.size)
        assertEquals("sp123", songs.first().appProperties["track"])

        client.delete("backup-1")
        nextDeleteCode = 404
        client.delete("already-gone")

        assertTrue(receivedRequests.all { it.auth == "Bearer test-token" })
    }

    @Test
    fun parseCloudSongSupportsAndroidDriveSongsFormat() {
        val androidEntry = DriveFileEntry(
            id = "drv-99",
            name = "03 Midnight.flac",
            sizeBytes = 32_000_000L,
            modifiedTime = "2026-12-30T18:30:00Z",
            mimeType = "audio/flac",
            description = "Midnight\nM83\nHurry Up, We're Dreaming",
            appProperties = mapOf(
                "kind" to "song",
                "track" to "spotify-track-xyz",
                "source" to "tidal",
                "tier" to "lossless",
                "rules" to "v2",
                "asset" to "asset-42",
                "container" to "flac",
                "quality" to "FLAC 24-bit",
                "ms" to "245000",
                "explicit" to "1",
                "cover" to "https://i.scdn.co/image/cover123",
                "chosen" to "1",
            ),
        )

        val parsed = GoogleDriveApiClient.parseCloudSong(androidEntry)
        assertNotNull(parsed)
        parsed!!
        assertEquals("drv-99", parsed.fileId)
        assertEquals("spotify-track-xyz", parsed.trackId)
        assertEquals("Midnight", parsed.title)
        assertEquals("M83", parsed.artist)
        assertEquals("Hurry Up, We're Dreaming", parsed.album)
        assertEquals("flac", parsed.container)
        assertEquals("FLAC 24-bit", parsed.quality)
        assertEquals("tidal", parsed.sourceProvider)
        assertEquals("lossless", parsed.tier)
        assertEquals("v2", parsed.rules)
        assertEquals("asset-42", parsed.asset)
        assertEquals(245000L, parsed.durationMs)
        assertTrue(parsed.explicit)
        assertEquals("https://i.scdn.co/image/cover123", parsed.coverUrl)
        assertEquals(32_000_000L, parsed.sizeBytes)
        assertTrue(parsed.changedAtMs > 0L)
    }

    private fun respondJson(ex: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
