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

import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.SongItem
import com.metrolist.spotify.models.SpotifyImage
import com.metrolist.spotify.models.SpotifySimpleAlbum
import com.metrolist.spotify.models.SpotifySimpleArtist
import com.metrolist.spotify.models.SpotifyTrack
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.toDesktopTrack
import com.music.spotui.desktop.streaming.scrobble.LastFmService
import com.music.spotui.desktop.streaming.scrobble.ScrobbleSession
import com.music.spotui.desktop.streaming.scrobble.ScrobbleTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StreamingModuleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `cookie parser handles raw sp_dc and full Cookie headers`() {
        val raw = "AQA_example_cookie_value_1234567890_abcdef"
        assertEquals(raw to "", SpotifySessionManager.parseCookieInput(raw))

        val header = "Cookie: sp_t=xyz; sp_dc=AQA_token_val_999; sp_key=KEY_888; other=1"
        assertEquals("AQA_token_val_999" to "KEY_888", SpotifySessionManager.parseCookieInput(header))

        val curl = """curl 'https://open.spotify.com/' -H 'cookie: sp_dc=AQA_curl_token_777; sp_key=KEY_CURL;'"""
        assertEquals("AQA_curl_token_777" to "KEY_CURL", SpotifySessionManager.parseCookieInput(curl))

        val jsonArr = """[{"name":"sp_key","value":"KEY_JSON"},{"name":"sp_dc","value":"AQA_json_token_555"}]"""
        assertEquals("AQA_json_token_555" to "KEY_JSON", SpotifySessionManager.parseCookieInput(jsonArr))

        val netscape = ".spotify.com\tTRUE\t/\tTRUE\t1900000000\tsp_dc\tAQA_netscape_333\n.spotify.com\tTRUE\t/\tTRUE\t1900000000\tsp_key\tKEY_NET"
        assertEquals("AQA_netscape_333" to "KEY_NET", SpotifySessionManager.parseCookieInput(netscape))
    }

    @Test
    fun `scrobble session enforces threshold, ignores pauses and seeks, detects replay`() {
        val session = ScrobbleSession()
        val shortTrack = { ScrobbleTrack(artist = "A", title = "Intro", durationMs = 25_000L) }
        val evShort1 = session.onSample("s1", shortTrack, positionMs = 0L, durationMs = 25_000L, nowMs = 0L)
        assertTrue(evShort1.single() is ScrobbleSession.Event.NowPlaying)
        assertTrue(session.onSample("s1", shortTrack, positionMs = 24_000L, durationMs = 25_000L, nowMs = 24_000L).isEmpty())

        val song = { ScrobbleTrack(artist = "M83", title = "Midnight City", durationMs = 180_000L) }
        var now = 100_000L
        assertTrue(session.onSample("m1", song, positionMs = 0L, durationMs = 180_000L, nowMs = now).single() is ScrobbleSession.Event.NowPlaying)
        // Seek forward to 170s immediately — real playback time is only 5s, must NOT scrobble
        now += 5_000L
        assertTrue(session.onSample("m1", song, positionMs = 170_000L, durationMs = 180_000L, nowMs = now).isEmpty())
        // Pause for 60s — paused time must NOT count
        session.onStopped()
        now += 60_000L
        assertTrue(session.onSample("m1", song, positionMs = 170_000L, durationMs = 180_000L, nowMs = now).single() is ScrobbleSession.Event.NowPlaying)
        // Play 85s more in 5s steps -> total real played = 5 + 85 = 90s == half of 180s -> qualifies!
        var gotListen = 0
        repeat(17) {
            now += 5_000L
            val evs = session.onSample("m1", song, positionMs = 170_000L, durationMs = 180_000L, nowMs = now)
            gotListen += evs.count { it is ScrobbleSession.Event.Listen }
        }
        assertEquals(1, gotListen)

        // Replay back to 0s starts a fresh NowPlaying event
        now += 2_000L
        val replayEv = session.onSample("m1", song, positionMs = 1_000L, durationMs = 180_000L, nowMs = now)
        assertTrue(replayEv.any { it is ScrobbleSession.Event.NowPlaying })
    }

    @Test
    fun `lastfm signature hashes sorted params excluding format and callback`() {
        val sig1 = LastFmService.signature(
            mapOf("method" to "auth.getToken", "api_key" to "KEY123", "format" to "json", "callback" to "ignored"),
            "SECRET",
        )
        val sig2 = LastFmService.signature(
            mapOf("api_key" to "KEY123", "method" to "auth.getToken"),
            "SECRET",
        )
        assertEquals(sig2, sig1)
        assertEquals(32, sig1.length)
    }

    @Test
    fun `spotify track maps cleanly to desktop streaming Track`() {
        val st = SpotifyTrack(
            id = "2Fxmhks0bxGSBdJ92vM42m",
            name = "bad guy",
            artists = listOf(SpotifySimpleArtist(id = "a1", name = "Billie Eilish")),
            album = SpotifySimpleAlbum(
                id = "alb1",
                name = "WHEN WE ALL FALL ASLEEP, WHERE DO WE GO?",
                images = listOf(
                    SpotifyImage(url = "https://img/small.jpg", width = 64, height = 64),
                    SpotifyImage(url = "https://img/large.jpg", width = 640, height = 640),
                ),
            ),
            durationMs = 194_088,
        )
        val dt = st.toDesktopTrack()
        assertEquals("spotify:2Fxmhks0bxGSBdJ92vM42m", dt.id)
        assertEquals(TrackSourceType.STREAM, dt.sourceType)
        assertEquals("https://img/large.jpg", dt.artworkUrl)
        assertEquals(194_088L, dt.durationMs)
        assertEquals("Billie Eilish", dt.artist)
    }

    @Test
    fun `youtube scorer rejects cover and picks exact studio recording`() {
        val track = Track(
            id = "spotify:1",
            title = "Get Lucky",
            artist = "Daft Punk, Pharrell Williams",
            durationMs = 248_000L,
            sourceUri = "spotify:track:1",
            sourceType = TrackSourceType.STREAM,
        )
        val cover = SongItem(
            id = "cover1",
            title = "Get Lucky (Acoustic Cover)",
            artists = listOf(Artist("Random Singer", null)),
            duration = 250,
            thumbnail = "",
        )
        val exact = SongItem(
            id = "exact1",
            title = "Get Lucky",
            artists = listOf(Artist("Daft Punk", null), Artist("Pharrell Williams", null)),
            duration = 248,
            thumbnail = "",
        )
        val wrongLen = SongItem(
            id = "long1",
            title = "Get Lucky",
            artists = listOf(Artist("Daft Punk", null)),
            duration = 600,
            thumbnail = "",
        )
        val picked = YouTubeStreamResolver.pickBestMatch(track, listOf(cover, wrongLen, exact))
        assertNotNull(picked)
        assertEquals("exact1", picked!!.id)
    }

    @Test
    fun `youtube video map persists and reloads across resolver instances`() {
        val mapFile = File(tempFolder.root, "yt-map.json")
        val first = YouTubeStreamResolver(videoMapFile = mapFile)
        first.putVideoIdMapping("spotify:abc", "vid12345")
        first.putVideoIdMapping("spotify:xyz", "vid67890")
        assertTrue(mapFile.isFile)

        val reloaded = YouTubeStreamResolver(videoMapFile = mapFile)
        assertEquals("vid12345", reloaded.getMappedVideoId("spotify:abc"))
        assertEquals("vid67890", reloaded.getMappedVideoId("spotify:xyz"))
        assertNull(reloaded.getMappedVideoId("spotify:missing"))
    }

    @Test
    fun `ttl lru cache expires entries, evicts eldest and supports invalidation`() {
        var fakeTime = 1_000L
        val cache = TtlLruCache<String, String>(maxEntries = 2, ttlMs = 500L, clockMs = { fakeTime })

        cache.put("a", "1")
        cache.put("b", "2")
        assertEquals("1", cache.get("a")) // Touch "a" so "b" is LRU
        cache.put("c", "3") // Evicts "b"
        assertNull(cache.get("b"))
        assertEquals("1", cache.get("a"))
        assertEquals("3", cache.get("c"))

        fakeTime += 600L // Past TTL
        assertNull(cache.get("a"))

        cache.put("d", "4")
        cache.remove("d")
        assertNull(cache.get("d"))
    }
}
