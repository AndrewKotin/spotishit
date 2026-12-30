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
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class Block6ServicesTest {

    @Test
    fun `compareVersions handles prefixes, multi-digit segments, and equality`() {
        assertTrue(UpdateChecker.compareVersions("1.1.0", "1.0.9") > 0)
        assertTrue(UpdateChecker.compareVersions("1.0.10", "1.0.2") > 0)
        assertTrue(UpdateChecker.compareVersions("windows-v1.2.0", "1.1.0") > 0)
        assertTrue(UpdateChecker.compareVersions("v1.0.0", "windows-v1.0.1") < 0)
        assertEquals(0, UpdateChecker.compareVersions("windows-v1.1.0", "1.1.0"))
        assertEquals(0, UpdateChecker.compareVersions("v1.1", "1.1.0"))
        assertTrue(UpdateChecker.compareVersions("invalid", "1.0.0") < 0)
    }

    @Test
    fun `resolveExecutable prioritizes custom file then managed binary then fallback`() {
        val tempDir = Files.createTempDirectory("spotishit-ffmpeg-test").toFile()
        try {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val manager = FfmpegBootstrapManager(tempDir, scope)

            // 1. Default fallback when neither custom nor managed exists
            assertEquals("ffmpeg", manager.resolveExecutable("ffmpeg"))
            assertEquals("ffmpeg", manager.resolveExecutable(""))

            // 2. Managed binary picked up once > 1 MB
            manager.managedBinary.parentFile.mkdirs()
            manager.managedBinary.writeBytes(ByteArray(1_100_000))
            assertEquals(manager.managedBinary.absolutePath, manager.resolveExecutable("ffmpeg"))

            // 3. Explicit existing custom binary overrides managed binary
            val custom = File(tempDir, "custom-ffmpeg.exe")
            custom.writeBytes(ByteArray(16))
            assertEquals(custom.absolutePath, manager.resolveExecutable(custom.absolutePath))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `parseSpDcFromCdpResponse extracts sp_dc and sp_key for spotify domain only`() {
        val sampleJson = """
            {
              "id": 3,
              "result": {
                "cookies": [
                  {"name": "sp_dc", "value": "should-ignore-other-domain-1234567890", "domain": ".example.com"},
                  {"name": "sp_dc", "value": "AQB_valid_spotify_token_value_1234567890", "domain": ".spotify.com"},
                  {"name": "sp_key", "value": "key_abc_123", "domain": ".spotify.com"}
                ]
              }
            }
        """.trimIndent()
        val parsed = SpotifyBrowserLoginHelper.parseSpDcFromCdpResponse(sampleJson)
        assertNotNull(parsed)
        assertEquals("sp_dc=AQB_valid_spotify_token_value_1234567890; sp_key=key_abc_123", parsed)

        val emptyJson = """{"id": 4, "result": {"cookies": [{"name": "other", "value": "x", "domain": ".spotify.com"}]}}"""
        assertNull(SpotifyBrowserLoginHelper.parseSpDcFromCdpResponse(emptyJson))
    }
}
