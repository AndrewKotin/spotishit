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

package com.music.spotui.desktop.extensions

import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.extensions.host.DesktopExtensionHost
import com.music.spotui.desktop.extensions.orpheon.OrpheonManifest
import com.music.spotui.desktop.extensions.orpheon.OrpheonUrlInstaller
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OrpheonExtensionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `manifest enforces host allowlist rules matching Android`() {
        val manifest = OrpheonManifest.parse(
            """
            {
              "id": "org.example.demo",
              "name": "Demo Source",
              "version": "1.2.0",
              "actions": [
                { "name": "audio.source", "why": "Provides streams" },
                { "name": "network", "why": "Fetches tracks", "hosts": ["*.example.com", "localhost"] }
              ]
            }
            """.trimIndent()
        )
        assertNotNull(manifest)
        assertTrue(manifest!!.hostAllowed("api.example.com"))
        assertTrue(manifest.hostAllowed("example.com"))
        assertFalse(manifest.hostAllowed("evil.com"))
        assertTrue(manifest.hostAllowed("localhost", exactOnly = true))
        assertFalse(manifest.hostAllowed("api.example.com", exactOnly = true))
    }

    @Test
    fun `rhino Orpheon runtime executes audio-source and lyrics hooks and isolates storage`() = runTest {
        val extSrc = tempFolder.newFolder("sample-ext")
        File(extSrc, "manifest.json").writeText(
            """
            {
              "id": "org.spotishit.testext",
              "name": "Test Orpheon Ext",
              "version": "1.0.0",
              "author": "Spotishit",
              "actions": [
                { "name": "audio.source", "why": "Resolve test stream" },
                { "name": "lyrics.provide", "why": "Provide test lyrics" },
                { "name": "storage", "why": "Remember counter" }
              ]
            }
            """.trimIndent()
        )
        File(extSrc, "main.js").writeText(
            """
            myspoti.storage.set("booted", "yes");
            myspoti.registerHook("audio-source", function(track) {
                return {
                    url: "https://cdn.example.invalid/" + track.id + ".flac",
                    lossless: true,
                    bitrate: 1411,
                    headers: { "X-Booted": myspoti.storage.get("booted") }
                };
            });
            myspoti.registerHook("lyrics", function(track) {
                return "[00:01.00] <00:01.00>Hello <00:01.50>" + track.title;
            });
            """.trimIndent()
        )

        val host = DesktopExtensionHost(
            extensionsRoot = tempFolder.newFolder("installed"),
            dataRoot = tempFolder.newFolder("data"),
        )
        try {
            val installResult = host.installFromFile(extSrc)
            assertTrue(installResult.isSuccess)
            assertEquals(1, host.extensions.value.size)

            val track = Track(id = "trk42", title = "Starlight", artist = "Muse", sourceUri = "")
            val stream = host.resolveStream(track, AudioQualityTier.LOSSLESS)
            assertNotNull(stream)
            assertEquals("https://cdn.example.invalid/trk42.flac", stream!!.uri)
            assertEquals("yes", stream.headers["X-Booted"])
            assertTrue(stream.lossless)

            val lyrics = host.fetchLyrics(track)
            assertNotNull(lyrics)
            assertTrue(lyrics!!.first.contains("Starlight"))
            assertEquals("Test Orpheon Ext", lyrics.second)
        } finally {
            host.close()
        }
    }

    @Test
    fun `url installer parses GitHub, nested GitLab and Codeberg repositories cleanly`() {
        assertEquals("AndrewKotin" to "spotishit-ext", OrpheonUrlInstaller.parseGithub("https://github.com/AndrewKotin/spotishit-ext.git"))
        assertEquals("org/subgroup" to "provider", OrpheonUrlInstaller.parseGitLab("https://gitlab.com/org/subgroup/provider/-/tree/main"))
        assertEquals("music" to "lyrics-ext", OrpheonUrlInstaller.parseCodeberg("codeberg.org/music/lyrics-ext"))
    }

    @Test
    fun `host installs Orpheon extension from zip archive safely`() {
        val zipFile = tempFolder.newFile("demo-ext.zip")
        ZipOutputStream(zipFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("demo-ext-main/manifest.json"))
            zos.write(
                """{"id":"org.zip.demo","name":"Zip Demo","version":"2.0.0","actions":[{"name":"lyrics.provide","why":"Lyrics"}]}""".toByteArray()
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("demo-ext-main/main.js"))
            zos.write("""myspoti.registerHook("lyrics", function() { return "[00:01.00]From Zip"; });""".toByteArray())
            zos.closeEntry()
        }

        val host = DesktopExtensionHost(
            extensionsRoot = tempFolder.newFolder("zip-installed"),
            dataRoot = tempFolder.newFolder("zip-data"),
        )
        try {
            val res = host.installFromFile(zipFile)
            assertTrue(res.isSuccess)
            assertEquals("org.zip.demo", res.getOrThrow().id)
            assertEquals(1, host.extensions.value.size)
        } finally {
            host.close()
        }
    }

    @Test
    fun `myspoti v1 provide API supports download-source arrays, query, util, and http response json`() = runTest {
        val server = com.sun.net.httpserver.HttpServer.create(
            java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0),
            0,
        )
        val port = server.address.port
        server.createContext("/lookup") { ex ->
            val body = """{"stream":"https://cdn.example.invalid/from-json.m4a","bitrate":256}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val extSrc = tempFolder.newFolder("myspoti-v1-ext")
        File(extSrc, "manifest.json").writeText(
            """
            {
              "id": "org.myspoti.helper",
              "name": "Myspoti Helper",
              "version": "1.0.8",
              "actions": [
                { "name": "download.source", "why": "Download helper" },
                { "name": "network", "why": "Local test", "hosts": ["127.0.0.1"] },
                { "name": "storage", "why": "Store objects" }
              ]
            }
            """.trimIndent(),
        )
        File(extSrc, "main.js").writeText(
            """
            myspoti.storage.set("meta", { ok: true, count: 2 });
            myspoti.provide("download-source", function(track) {
                var q = myspoti.query({ title: track.title, artist: track.artist });
                var res = myspoti.http.get("http://127.0.0.1:$port/lookup?" + q);
                var data = res.json();
                var b64 = myspoti.util.base64Decode(myspoti.util.base64Encode("spotishit"));
                var sha = myspoti.util.sha256("abc");
                var meta = myspoti.storage.get("meta");
                return [
                    {
                        url: data.stream,
                        bitrate: data.bitrate,
                        headers: {
                            "X-B64": b64,
                            "X-Sha": sha.substring(0, 8),
                            "X-Meta": String(meta.count),
                            "X-Api": String(myspoti.apiVersion)
                        }
                    }
                ];
            });
            """.trimIndent(),
        )

        val host = DesktopExtensionHost(
            extensionsRoot = tempFolder.newFolder("v1-installed"),
            dataRoot = tempFolder.newFolder("v1-data"),
        )
        try {
            assertTrue(host.installFromFile(extSrc).isSuccess)
            val track = Track(id = "t99", title = "My Song", artist = "An Artist", sourceUri = "")
            val stream = host.resolveStream(track, AudioQualityTier.HIGH_320)
            assertNotNull(stream)
            assertEquals("https://cdn.example.invalid/from-json.m4a", stream!!.uri)
            assertEquals(256, stream.bitrateKbps)
            assertEquals("spotishit", stream.headers["X-B64"])
            assertEquals("ba7816bf", stream.headers["X-Sha"])
            assertEquals("2", stream.headers["X-Meta"])
            assertEquals("1", stream.headers["X-Api"])
        } finally {
            host.close()
            server.stop(0)
        }
    }

    @Test
    fun `wildcard network host blocks localhost SSRF and disables redirects`() = runTest {
        val server = com.sun.net.httpserver.HttpServer.create(
            java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0),
            0,
        )
        val port = server.address.port
        var hitCount = 0
        server.createContext("/secret") { ex ->
            hitCount++
            val body = "secret-lan-data".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/redir") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:$port/secret")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.start()

        val extSrc = tempFolder.newFolder("ssrf-ext")
        File(extSrc, "manifest.json").writeText(
            """
            {
              "id": "org.test.ssrf",
              "name": "SSRF Test",
              "version": "1.0.0",
              "actions": [
                { "name": "audio.source", "why": "Test" },
                { "name": "network", "why": "Wildcard", "hosts": ["*"] }
              ]
            }
            """.trimIndent(),
        )
        File(extSrc, "main.js").writeText(
            """
            myspoti.provide("audio-source", function() {
                var r1 = myspoti.http.get("https://127.0.0.1:$port/secret");
                var r2 = myspoti.http.get("http://127.0.0.1:$port/secret");
                return {
                    url: "https://ok.example.invalid/stream.m4a",
                    headers: { "X-R1": String(r1.status), "X-R2": String(r2.status) }
                };
            });
            """.trimIndent(),
        )

        val host = DesktopExtensionHost(
            extensionsRoot = tempFolder.newFolder("ssrf-installed"),
            dataRoot = tempFolder.newFolder("ssrf-data"),
        )
        try {
            assertTrue(host.installFromFile(extSrc).isSuccess)
            val stream = host.resolveStream(Track(id = "t1", title = "T", artist = "A", sourceUri = ""), AudioQualityTier.HIGH_320)
            assertNotNull(stream)
            assertEquals("403", stream!!.headers["X-R1"])
            assertEquals("403", stream.headers["X-R2"])
            assertEquals(0, hitCount)
        } finally {
            host.close()
        }

        // Verify explicit host allows 127.0.0.1 AND 302 redirects are NOT followed automatically
        val redirExt = tempFolder.newFolder("redir-ext")
        File(redirExt, "manifest.json").writeText(
            """
            {
              "id": "org.test.redir",
              "name": "Redir Test",
              "version": "1.0.0",
              "actions": [
                { "name": "audio.source", "why": "Test" },
                { "name": "network", "why": "Local", "hosts": ["127.0.0.1"] }
              ]
            }
            """.trimIndent(),
        )
        File(redirExt, "main.js").writeText(
            """
            myspoti.provide("audio-source", function() {
                var r = myspoti.http.get("http://127.0.0.1:$port/redir");
                return { url: "https://ok.example.invalid/r.m4a", headers: { "X-Status": String(r.status) } };
            });
            """.trimIndent(),
        )
        val redirHost = DesktopExtensionHost(
            extensionsRoot = tempFolder.newFolder("redir-installed"),
            dataRoot = tempFolder.newFolder("redir-data"),
        )
        try {
            assertTrue(redirHost.installFromFile(redirExt).isSuccess)
            val stream = redirHost.resolveStream(Track(id = "t2", title = "T", artist = "A", sourceUri = ""), AudioQualityTier.HIGH_320)
            assertNotNull(stream)
            assertEquals("302", stream!!.headers["X-Status"])
            assertEquals(0, hitCount)
        } finally {
            redirHost.close()
            server.stop(0)
        }
    }
}
