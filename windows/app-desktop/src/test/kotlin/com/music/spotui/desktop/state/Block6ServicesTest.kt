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

import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.ui.shell.formatReleaseDateRu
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

    @Test
    fun `BrowserSessionLoginHelper parses YouTube Music, Deezer, SoundCloud and Apple Music cookies`() {
        val ytJson = """
            {"result":{"cookies":[
              {"name":"SAPISID","value":"sap123456","domain":".youtube.com"},
              {"name":"SID","value":"sid123456","domain":".youtube.com"},
              {"name":"other","value":"ignore","domain":".example.com"}
            ]}}
        """.trimIndent()
        val yt = BrowserSessionLoginHelper.parseSessionFromCdpResponse(BrowserLoginProfile.YOUTUBE_MUSIC, ytJson)
        assertNotNull(yt)
        assertTrue(yt!!.contains("SAPISID=sap123456"))
        assertTrue(yt.contains("SID=sid123456"))

        val arlValue = "a".repeat(64)
        val dzJson = """{"result":{"cookies":[{"name":"arl","value":"$arlValue","domain":".deezer.com"}]}}"""
        assertEquals("arl=$arlValue", BrowserSessionLoginHelper.parseSessionFromCdpResponse(BrowserLoginProfile.DEEZER, dzJson))

        val scJson = """{"result":{"cookies":[{"name":"oauth_token","value":"2-123456-789012-abc","domain":".soundcloud.com"}]}}"""
        assertEquals("oauth_token=2-123456-789012-abc", BrowserSessionLoginHelper.parseSessionFromCdpResponse(BrowserLoginProfile.SOUNDCLOUD, scJson))

        val amJson = """{"result":{"cookies":[{"name":"media-user-token","value":"apple-token-12345678","domain":".music.apple.com"}]}}"""
        assertEquals("media-user-token=apple-token-12345678", BrowserSessionLoginHelper.parseSessionFromCdpResponse(BrowserLoginProfile.APPLE_MUSIC, amJson))

        val ymJson = """{"result":{"cookies":[{"name":"Session_id","value":"3:1234567890.5.0.1234567890","domain":".yandex.ru"},{"name":"yandex_login","value":"user","domain":".yandex.ru"}]}}"""
        val ym = BrowserSessionLoginHelper.parseSessionFromCdpResponse(BrowserLoginProfile.YANDEX_MUSIC, ymJson)
        assertNotNull(ym)
        assertTrue(ym!!.contains("Session_id=3:1234567890"))
    }

    @Test
    fun `BrowserSessionLoginHelper launches full browser window with optional proxy`() {
        val args = BrowserSessionLoginHelper.buildBrowserLaunchArgs(
            browserPath = "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
            loginUrl = BrowserLoginProfile.YOUTUBE_MUSIC.loginUrl,
            userDataDir = "C:\\tmp\\profile",
            debugPort = 9222,
            proxyUrl = "http://127.0.0.1:10809",
        )
        assertTrue(args.contains("--new-window"))
        assertTrue(args.none { it.startsWith("--app=") })
        assertTrue(args.contains("--proxy-server=http://127.0.0.1:10809"))
        assertEquals(BrowserLoginProfile.YOUTUBE_MUSIC.loginUrl, args.last())

        val tempDir = Files.createTempDirectory("spotishit-profile-test-").toFile()
        try {
            val profile = BrowserSessionLoginHelper.persistentProfileDir(tempDir)
            assertEquals(profile, BrowserSessionLoginHelper.persistentProfileDir(tempDir))
            profile.mkdirs()
            profile.resolve("marker.txt").writeText("keep")
            assertTrue(BrowserSessionLoginHelper.clearPersistentProfile(tempDir))
            assertTrue(!profile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `formatReleaseDateRu formats ISO day, month, year and fallback cleanly`() {
        assertEquals("28 сентября 2018", formatReleaseDateRu("2018-09-28T00:00:00Z"))
        assertEquals("Сентябрь 2018", formatReleaseDateRu("2018-09"))
        assertEquals("2018", formatReleaseDateRu("2018"))
        assertEquals("2020", formatReleaseDateRu(null, fallbackYear = 2020))
        assertNull(formatReleaseDateRu(null, fallbackYear = 0))
    }

    @Test
    fun `ShareLinkBuilder builds direct Spotify links and search fallback for local files`() {
        val spTrack = Track(
            id = "spotify:4cOdK2wGLETKBW3PvgPWqT",
            title = "Never Gonna Give You Up",
            artist = "Rick Astley",
            sourceUri = "spotify:track:4cOdK2wGLETKBW3PvgPWqT",
            sourceType = TrackSourceType.STREAM,
            spotifyTrackId = "4cOdK2wGLETKBW3PvgPWqT",
        )
        val direct = ShareLinkBuilder.forTrack(spTrack)
        assertTrue(direct.isDirect)
        assertEquals("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT", direct.url)

        val uriOnly = spTrack.copy(spotifyTrackId = null)
        assertEquals("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT", ShareLinkBuilder.forTrack(uriOnly).url)

        val httpTrack = Track(
            id = "ext:1",
            title = "Demo",
            artist = "Artist",
            sourceUri = "https://example.com/song",
            sourceType = TrackSourceType.STREAM,
        )
        val httpLink = ShareLinkBuilder.forTrack(httpTrack)
        assertTrue(httpLink.isDirect)
        assertEquals("https://example.com/song", httpLink.url)

        val localTrack = Track(
            id = "local:1",
            title = "Сказка",
            artist = "IC3PEAK",
            sourceUri = "file:///C:/Music/skazka.flac",
            sourceType = TrackSourceType.LOCAL,
        )
        val fallback = ShareLinkBuilder.forTrack(localTrack)
        assertTrue(!fallback.isDirect)
        assertTrue(fallback.url.startsWith("https://open.spotify.com/search/IC3PEAK%20"))

        assertEquals("https://open.spotify.com/album/alb1", ShareLinkBuilder.forAlbum("alb1"))
        assertEquals("https://open.spotify.com/artist/art1", ShareLinkBuilder.forArtist("art1"))
        assertEquals("https://open.spotify.com/playlist/pl1", ShareLinkBuilder.forPlaylist("pl1"))
    }
}
