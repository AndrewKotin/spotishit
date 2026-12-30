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
}
