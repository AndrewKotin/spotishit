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

import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.AudioSourceSettings
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.ports.ResolvedStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class MultiSourceStreamResolverTest {

    private fun sampleTrack() = Track(
        id = "t-1",
        title = "Aurora",
        artist = "Nova",
        durationMs = 200_000L,
        sourceUri = "spotify:track:t-1",
    )

    @Test
    fun `raceFirstValid returns fastest non-null stream and cancels slower tasks`() = runTest {
        val slowCancelled = AtomicBoolean(false)
        val orchestrator = MultiSourceStreamResolver(
            personalServerResolver = PersonalServerStreamResolver(),
            youtubeResolver = YouTubeStreamResolver(),
            soundCloudResolver = SoundCloudStreamResolver(),
            audiusResolver = AudiusStreamResolver(),
            internetArchiveResolver = InternetArchiveStreamResolver(),
            ytDlpResolver = YtDlpFallbackResolver(),
        )
        val winner = orchestrator.raceFirstValid(
            tasks = listOf(
                {
                    try {
                        delay(5_000L)
                        ResolvedStream("https://slow", emptyMap(), "slow", "Slow")
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        slowCancelled.set(true)
                        throw e
                    }
                },
                {
                    delay(10L)
                    null
                },
                {
                    delay(40L)
                    ResolvedStream("https://fast", emptyMap(), "fast", "Fast")
                },
            ),
            timeoutMs = 2_000L,
        )
        assertNotNull(winner)
        assertEquals("fast", winner!!.providerId)
        assertTrue("Slower sibling task should be cancelled", slowCancelled.get())
    }

    @Test
    fun `AudiusStreamResolver picks streamable matching track and skips unlisted`() {
        val resolver = AudiusStreamResolver()
        val raw = """
            {"data":[
              {"id":"unlisted1","title":"Aurora","duration":200,"is_streamable":true,"is_unlisted":true,"user":{"name":"Nova"}},
              {"id":"blocked1","title":"Aurora","duration":200,"is_streamable":false,"is_unlisted":false,"user":{"name":"Nova"}},
              {"id":"ok1","title":"Aurora","duration":201,"is_streamable":true,"is_unlisted":false,"user":{"name":"Nova"}}
            ]}
        """.trimIndent()
        assertEquals("ok1", resolver.parseBestTrackId(raw, sampleTrack()))
    }

    @Test
    fun `InternetArchiveStreamResolver enforces open CC licenses and rejects restricted files`() {
        assertEquals("CC0 1.0", InternetArchiveStreamResolver.parseLicense("https://creativecommons.org/publicdomain/zero/1.0/"))
        assertEquals("CC BY 4.0", InternetArchiveStreamResolver.parseLicense("http://creativecommons.org/licenses/by/4.0"))
        assertEquals("CC BY-SA 3.0", InternetArchiveStreamResolver.parseLicense("https://creativecommons.org/licenses/by-sa/3.0/"))
        assertNull(InternetArchiveStreamResolver.parseLicense("https://creativecommons.org/licenses/by-nc-nd/4.0/"))
        assertNull(InternetArchiveStreamResolver.parseLicense("https://creativecommons.org.evil.test/licenses/by/4.0/"))

        val resolver = InternetArchiveStreamResolver()
        val validMeta = """
            {
              "metadata":{"mediatype":"audio","title":"Aurora","creator":"Nova","licenseurl":"https://creativecommons.org/licenses/by/4.0/"},
              "files":[
                {"name":"01 Aurora.flac","title":"Aurora","creator":"Nova","length":"200.0"},
                {"name":"02 Secret.mp3","title":"Aurora","creator":"Nova","length":"200.0","private":true}
              ]
            }
        """.trimIndent()
        val stream = resolver.pickAudioStream(validMeta, "https://archive.org", "nova-aurora", sampleTrack(), lowData = false)
        assertNotNull(stream)
        assertTrue(stream!!.lossless)
        assertEquals("builtin.archive", stream.providerId)
        assertTrue(stream.uri.endsWith("01%20Aurora.flac"))

        val restrictedMeta = validMeta.replace("\"creator\":\"Nova\",", "\"creator\":\"Nova\",\"access-restricted-item\":\"true\",")
        assertNull(resolver.pickAudioStream(restrictedMeta, "https://archive.org", "nova-aurora", sampleTrack(), lowData = false))
    }

    @Test
    fun `SoundCloudStreamResolver rejects SNIP policy and preview transcodings`() {
        val resolver = SoundCloudStreamResolver()
        val searchJson = """
            {"collection":[
              {
                "kind":"track","title":"Aurora","policy":"SNIP","streamable":true,"full_duration":200000,
                "user":{"username":"Nova"},
                "media":{"transcodings":[{"url":"https://api-v2.soundcloud.com/media/1","preset":"mp3_1_0","snipped":false,"format":{"protocol":"progressive","mime_type":"audio/mpeg"}}]}
              },
              {
                "kind":"track","title":"Aurora","policy":"ALLOW","streamable":true,"full_duration":200000,
                "user":{"username":"Nova"},
                "media":{"transcodings":[
                  {"url":"https://api-v2.soundcloud.com/media/snip","preset":"mp3_1_0","snipped":true,"format":{"protocol":"progressive","mime_type":"audio/mpeg"}},
                  {"url":"https://api-v2.soundcloud.com/media/abr","preset":"abr_sq","snipped":false,"format":{"protocol":"hls","mime_type":"audio/ogg; codecs=\"opus\""}},
                  {"url":"https://api-v2.soundcloud.com/media/full","preset":"mp3_1_0","snipped":false,"format":{"protocol":"progressive","mime_type":"audio/mpeg"}}
                ]}
              }
            ]}
        """.trimIndent()

        val best = resolver.parseBestFullTrack(searchJson, sampleTrack())
        assertNotNull(best)
        val tcs = Json.parseToJsonElement(
            """[
              {"url":"https://api-v2.soundcloud.com/media/snip","preset":"mp3_1_0","snipped":true,"format":{"protocol":"progressive","mime_type":"audio/mpeg"}},
              {"url":"https://api-v2.soundcloud.com/media/abr","preset":"abr_sq","snipped":false,"format":{"protocol":"hls","mime_type":"audio/ogg; codecs=\"opus\""}},
              {"url":"https://api-v2.soundcloud.com/media/full","preset":"mp3_1_0","snipped":false,"format":{"protocol":"progressive","mime_type":"audio/mpeg"}}
            ]""",
        ).jsonArray
        val picked = resolver.pickTranscodings(tcs, lowData = false)
        assertEquals(1, picked.size)
        assertEquals("https://api-v2.soundcloud.com/media/full", picked.first().url)
    }

    @Test
    fun `PersonalServerStreamResolver parses Jellyfin and Subsonic lossless responses`() {
        val resolver = PersonalServerStreamResolver()
        val jfRaw = """
            {"Items":[{
              "Type":"Audio","Id":"jf-123","Name":"Aurora","Artists":["Nova"],"RunTimeTicks":2000000000,
              "MediaSources":[{"Id":"jf-123","Container":"flac","MediaStreams":[{"Type":"Audio","Codec":"flac","BitRate":920000}]}]
            }]}
        """.trimIndent()
        val jfStream = resolver.parseJellyfinMatch(jfRaw, "https://jf.local", "MediaBrowser Token=\"abc\"", sampleTrack())
        assertNotNull(jfStream)
        assertTrue(jfStream!!.lossless)
        assertEquals("server.jellyfin", jfStream.providerId)
        assertTrue(jfStream.providerLabel.contains("FLAC"))

        val subRaw = """
            {"subsonic-response":{"status":"ok","searchResult3":{"song":[
              {"id":"s-9","title":"Aurora","artist":"Nova","duration":200,"suffix":"flac","bitRate":950}
            ]}}}
        """.trimIndent()
        val subStream = resolver.parseSubsonicMatch(subRaw, "https://sub.local", "u=me&t=t&s=s", AudioQualityTier.LOSSLESS, sampleTrack())
        assertNotNull(subStream)
        assertTrue(subStream!!.lossless)
        assertEquals("server.subsonic", subStream.providerId)
    }

    @Test
    fun `PersonalServerStreamResolver parsePlexServerEndpoint prefers owned non-relay local or https connection`() {
        val resolver = PersonalServerStreamResolver()
        val resourcesJson = """
            [
              {
                "provides": "client",
                "owned": true,
                "accessToken": "client-tok",
                "connections": [{"uri": "https://client.local:32400", "local": true, "relay": false, "protocol": "https"}]
              },
              {
                "provides": "server",
                "owned": false,
                "accessToken": "shared-tok",
                "connections": [{"uri": "https://shared.example.com:32400", "local": false, "relay": false, "protocol": "https"}]
              },
              {
                "provides": "server",
                "owned": true,
                "accessToken": "owner-server-tok",
                "connections": [
                  {"uri": "https://relay.plex.direct:8443", "local": false, "relay": true, "protocol": "https"},
                  {"uri": "https://remote.plex.direct:32400", "local": false, "relay": false, "protocol": "https"},
                  {"uri": "http://192.168.1.50:32400", "local": true, "relay": false, "protocol": "http"}
                ]
              }
            ]
        """.trimIndent()
        val ep = resolver.parsePlexServerEndpoint(resourcesJson, fallbackToken = "fallback")
        assertNotNull(ep)
        assertEquals("http://192.168.1.50:32400", ep!!.baseUrl)
        assertEquals("owner-server-tok", ep.accessToken)
    }

    @Test
    fun `AudiusStreamResolver invalidateStream clears cached entry safely`() {
        val resolver = AudiusStreamResolver(verifyStreamReachable = false)
        resolver.invalidateStream("t-1")
        resolver.invalidateStream("missing")
    }

    @Test
    fun `MultiSourceStreamResolver skips extension when failed and respects AudioSourceSettings`() = runTest {
        val orchestrator = MultiSourceStreamResolver(
            personalServerResolver = PersonalServerStreamResolver(),
            youtubeResolver = YouTubeStreamResolver(),
            soundCloudResolver = SoundCloudStreamResolver(),
            audiusResolver = AudiusStreamResolver(),
            internetArchiveResolver = InternetArchiveStreamResolver(),
            ytDlpResolver = YtDlpFallbackResolver(),
        )
        var extCalls = 0
        val res = orchestrator.resolveStream(
            track = sampleTrack(),
            quality = AudioQualityTier.HIGH_320,
            settings = AudioSourceSettings(
                personalServersEnabled = false,
                orpheonEnabled = true,
                youtubeEnabled = false,
                soundcloudEnabled = false,
                audiusEnabled = false,
                internetArchiveEnabled = false,
                ytDlpFallbackEnabled = false,
            ),
            sessions = emptyMap(),
            failedProviders = setOf("extension"),
            extensionResolver = { _, _ ->
                extCalls++
                ResolvedStream("https://ext", emptyMap(), "orpheon.test", "Orpheon")
            },
        )
        assertNull(res)
        assertEquals(0, extCalls)

        val disabled = orchestrator.resolveStream(
            track = sampleTrack(),
            quality = AudioQualityTier.HIGH_320,
            settings = AudioSourceSettings(
                personalServersEnabled = false,
                orpheonEnabled = false,
                youtubeEnabled = false,
                soundcloudEnabled = false,
                audiusEnabled = false,
                internetArchiveEnabled = false,
                ytDlpFallbackEnabled = false,
            ),
            sessions = emptyMap(),
            extensionResolver = { _, _ ->
                extCalls++
                ResolvedStream("https://ext", emptyMap(), "orpheon.test", "Orpheon")
            },
        )
        assertNull(disabled)
        assertEquals(0, extCalls)
    }

    @Test
    fun `YandexMusicStreamResolver signs download URL and parses search and tracks`() {
        val xml = """
            <download-info>
              <host>s1.storage.yandex.net</host>
              <path>/rmusic/U123/audio.mp3</path>
              <ts>00060a1b</ts>
              <region>-1</region>
              <s>abc123salt</s>
            </download-info>
        """.trimIndent()
        val signed = YandexMusicStreamResolver.buildSignedDownloadUrl(xml, "mp3")
        assertNotNull(signed)
        assertTrue(signed!!.startsWith("https://s1.storage.yandex.net/get-mp3/"))
        assertTrue(signed.endsWith("/00060a1b/rmusic/U123/audio.mp3"))

        val ym = YandexMusicStreamResolver()
        val searchJson = """
            {"result":{"tracks":{"results":[
              {"id":"42","title":"Aurora","durationMs":200000,"available":true,"artists":[{"name":"Nova"}]},
              {"id":"99","title":"Aurora","durationMs":200000,"available":false,"artists":[{"name":"Nova"}]}
            ]}}}
        """.trimIndent()
        assertEquals("42", ym.parseSearchBestTrackId(searchJson, sampleTrack()))

        val tracksJson = """
            {"result":[
              {"id":"42","title":"Aurora","durationMs":200000,"artists":[{"name":"Nova"}],"albums":[{"title":"Sky","year":2024,"coverUri":"avatars.yandex.net/get-music-content/1/%%"}]}
            ]}
        """.trimIndent()
        val tracks = ym.parseTracksResponse(tracksJson)
        assertEquals(1, tracks.size)
        assertEquals("ym:42", tracks[0].id)
        assertEquals("", tracks[0].sourceUri)
        assertEquals("https://avatars.yandex.net/get-music-content/1/400x400", tracks[0].artworkUrl)
    }

    @Test
    fun `ConnectedLibraryService parses personal servers and external streaming services`() {
        val lib = ConnectedLibraryService(PersonalServerStreamResolver(), YandexMusicStreamResolver())

        val jf = lib.parseJellyfinLibrary(
            """{"Items":[{"Type":"Audio","Id":"j1","Name":"Aurora","Artists":["Nova"],"Album":"Sky","ProductionYear":2024,"RunTimeTicks":2000000000,"MediaSources":[{"Container":"flac"}]}]}""",
            "https://jf.local",
        )
        assertEquals(1, jf.size)
        assertEquals("jf:j1", jf[0].id)
        assertTrue(jf[0].lossless)
        assertEquals("", jf[0].sourceUri)

        val sub = lib.parseSubsonicLibrary(
            """{"subsonic-response":{"status":"ok","starred2":{"song":[{"id":"s1","title":"Aurora","artist":"Nova","album":"Sky","duration":200,"suffix":"flac","bitRate":900,"coverArt":"c1"}]}}}""",
            "https://sub.local",
            "u=a&t=b&s=c",
        )
        assertEquals(1, sub.size)
        assertEquals("sub:s1", sub[0].id)
        assertTrue(sub[0].lossless)

        val plex = lib.parsePlexLibrary(
            """{"MediaContainer":{"Metadata":[{"ratingKey":"p1","title":"Aurora","grandparentTitle":"Nova","parentTitle":"Sky","duration":200000,"Media":[{"audioCodec":"flac","bitrate":950,"Part":[{"key":"/library/parts/1/file.flac"}]}]}]}}""",
            "https://plex.local:32400",
            "tok",
        )
        assertEquals(1, plex.size)
        assertEquals("plex:p1", plex[0].id)
        assertEquals("plex-part:/library/parts/1/file.flac", plex[0].sourceUri)

        val dz = lib.parseDeezerLibrary(
            """{"data":[{"id":123,"title":"Aurora","duration":200,"isrc":"US123","artist":{"name":"Nova"},"album":{"title":"Sky","cover_medium":"https://dz/img.jpg"}}]}""",
        )
        assertEquals("dz:123", dz.single().id)

        val tidal = lib.parseTidalLibrary(
            """{"items":[{"item":{"id":456,"title":"Aurora","duration":200,"artist":{"name":"Nova"},"album":{"title":"Sky","cover":"aa-bb-cc"}}}]}""",
        )
        assertEquals("tidal:456", tidal.single().id)
        assertEquals("https://resources.tidal.com/images/aa/bb/cc/320x320.jpg", tidal.single().artworkUrl)

        val am = lib.parseAppleMusicLibrary(
            """{"data":[{"id":"i.789","attributes":{"name":"Aurora","artistName":"Nova","albumName":"Sky","durationInMillis":200000,"artwork":{"url":"https://am/{w}x{h}.jpg"}}}]}""",
        )
        assertEquals("am:i.789", am.single().id)
        assertEquals("https://am/300x300.jpg", am.single().artworkUrl)
    }

    @Test
    fun `racePreferringLossless waits briefly for lossless winner and falls back to lossy`() = runTest {
        val orchestrator = MultiSourceStreamResolver(
            personalServerResolver = PersonalServerStreamResolver(),
            youtubeResolver = YouTubeStreamResolver(),
            soundCloudResolver = SoundCloudStreamResolver(),
            audiusResolver = AudiusStreamResolver(),
            internetArchiveResolver = InternetArchiveStreamResolver(),
            ytDlpResolver = YtDlpFallbackResolver(),
        )
        val losslessWin = orchestrator.racePreferringLossless(
            tasks = listOf(
                {
                    delay(10L)
                    ResolvedStream("https://lossy", emptyMap(), "yt", "YT", lossless = false)
                },
                {
                    delay(80L)
                    ResolvedStream("https://flac", emptyMap(), "archive", "Archive FLAC", lossless = true)
                },
            ),
            timeoutMs = 2_000L,
            losslessGraceMs = 400L,
        )
        assertNotNull(losslessWin)
        assertTrue(losslessWin!!.lossless)
        assertEquals("archive", losslessWin.providerId)

        val lossyFallback = orchestrator.racePreferringLossless(
            tasks = listOf(
                {
                    delay(10L)
                    ResolvedStream("https://lossy", emptyMap(), "yt", "YT", lossless = false)
                },
                {
                    delay(40L)
                    null
                },
            ),
            timeoutMs = 2_000L,
            losslessGraceMs = 300L,
        )
        assertNotNull(lossyFallback)
        assertEquals("yt", lossyFallback!!.providerId)
    }
}
