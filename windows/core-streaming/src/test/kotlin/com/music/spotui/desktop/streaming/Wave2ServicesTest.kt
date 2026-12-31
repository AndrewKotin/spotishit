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
import com.metrolist.innertube.models.response.PlayerResponse
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2ServicesTest {

    @Test
    fun `SponsorSkipService hashes episode id and parses matching sponsor segments`() {
        val prefix = SponsorSkipService.hashPrefix("ep123")
        assertEquals(4, prefix.length)
        assertTrue(prefix.all { it in "0123456789abcdef" })

        val sample = """
            [
              {"videoID":"other","segments":[{"segment":[1.0,20.0],"category":"sponsor"}]},
              {"videoID":"ep123","segments":[
                {"segment":[45.5,92.0],"category":"sponsor"},
                {"segment":[0.0,12.0],"category":"intro"},
                {"segment":[50.0,30.0],"category":"sponsor"}
              ]}
            ]
        """.trimIndent()
        val parsed = SponsorSkipService.parseSegments(sample, "ep123")
        assertEquals(2, parsed.size)
        assertEquals(0L, parsed[0].startMs)
        assertEquals("intro", parsed[0].category)
        assertEquals(45_500L, parsed[1].startMs)
        assertEquals(92_000L, parsed[1].endMs)
    }

    @Test
    fun `LibriVoxService parses books chapters and archive cover url`() {
        assertEquals("dracula_0806_librivox", LibriVoxService.archiveItem("https://archive.org/details/dracula_0806_librivox"))
        val raw = """
            {"books":[{
              "id":"101",
              "title":"Dracula",
              "description":"<p>Classic <b>gothic</b> novel.</p>",
              "language":"English",
              "totaltimesecs":55000,
              "url_iarchive":"https://archive.org/details/dracula_0806_librivox",
              "url_librivox":"https://librivox.org/dracula/",
              "authors":[{"first_name":"Bram","last_name":"Stoker"}],
              "sections":[
                {"section_number":"1","title":"Chapter 1","listen_url":"http://archive.org/download/dracula_0806_librivox/ch1.mp3","playtime":"1800","readers":[{"display_name":"John"}]}
              ]
            }]}
        """.trimIndent()
        val books = LibriVoxService.parseBooks(raw)
        assertEquals(1, books.size)
        val b = books[0]
        assertEquals("Dracula", b.title)
        assertEquals("Bram Stoker", b.authorLine)
        assertEquals("https://archive.org/services/img/dracula_0806_librivox", b.coverUrl)
        assertEquals("https://archive.org/download/dracula_0806_librivox/ch1.mp3", b.chapters[0].url)
        assertEquals(1_800_000L, b.chapters[0].durationMs)
    }

    @Test
    fun `YouTubeStreamResolver pickVideoFormat prefers 480p-720p H264 over audio or 4K`() {
        fun fmt(itag: Int, mime: String, width: Int?, height: Int?, url: String?) =
            PlayerResponse.StreamingData.Format(
                itag = itag,
                url = url,
                mimeType = mime,
                bitrate = 500_000,
                width = width,
                height = height,
                contentLength = null,
                quality = "",
                fps = 24,
                qualityLabel = null,
                averageBitrate = null,
                audioQuality = null,
                approxDurationMs = null,
                audioSampleRate = null,
                audioChannels = null,
                loudnessDb = null,
                lastModified = null,
                signatureCipher = null,
                cipher = null,
                audioTrack = null,
            )

        val picked = YouTubeStreamResolver.pickVideoFormat(
            listOf(
                fmt(251, "audio/webm; codecs=\"opus\"", null, null, "https://a.example/audio"),
                fmt(313, "video/webm; codecs=\"vp9\"", 3840, 2160, "https://v.example/4k"),
                fmt(247, "video/webm; codecs=\"vp9\"", 1280, 720, "https://v.example/720vp9"),
                fmt(136, "video/mp4; codecs=\"avc1\"", 1280, 720, "https://v.example/720mp4"),
                fmt(134, "video/mp4; codecs=\"avc1\"", 640, 360, "https://v.example/360mp4"),
            ),
        )
        assertEquals(136, picked?.itag)
    }

    @Test
    fun `YouTubeStreamResolver pickVideoFormat prefers 480p avc1 24fps over 720p av01 60fps`() {
        fun fmt(itag: Int, mime: String, width: Int, height: Int, fps: Int) =
            PlayerResponse.StreamingData.Format(
                itag = itag,
                url = "https://v.example/$itag",
                mimeType = mime,
                bitrate = 500_000,
                width = width,
                height = height,
                contentLength = null,
                quality = "",
                fps = fps,
                qualityLabel = null,
                averageBitrate = null,
                audioQuality = null,
                approxDurationMs = null,
                audioSampleRate = null,
                audioChannels = null,
                loudnessDb = null,
                lastModified = null,
                signatureCipher = null,
                cipher = null,
                audioTrack = null,
            )

        val picked = YouTubeStreamResolver.pickVideoFormat(
            listOf(
                fmt(398, "video/mp4; codecs=\"av01.0.05M.08\"", 1280, 720, 60),
                fmt(244, "video/webm; codecs=\"vp9\"", 854, 480, 30),
                fmt(135, "video/mp4; codecs=\"avc1.4d401e\"", 854, 480, 24),
            ),
        )
        assertEquals(135, picked?.itag)
    }

    @Test
    fun `YouTubeStreamResolver matches artist-dash-title uploads cleanly`() {
        val track = Track(
            id = "spotify:kalypso",
            title = "KALYPSO",
            artist = "NXSTY",
            durationMs = 152_000L,
            sourceUri = "spotify:track:kalypso",
            sourceType = TrackSourceType.STREAM,
        )
        val cand = SongItem(
            id = "vid-kalypso",
            title = "NXSTY - KALYPSO (Official Audio)",
            artists = listOf(Artist("PhonkVault", null)),
            duration = 153,
            thumbnail = "",
        )
        val score = YouTubeStreamResolver.scoreCandidate(track, cand)
        assertNotNull(score)
        assertTrue("Expected strong score >= 0.7, got $score", score!! >= 0.7)
    }

    @Test
    fun `YouTubeStreamResolver pickAudioFormat falls back to non-original and muxed formats`() {
        fun fmt(itag: Int, mime: String, bitrate: Int, audioTrack: PlayerResponse.StreamingData.Format.AudioTrack?) =
            PlayerResponse.StreamingData.Format(
                itag = itag,
                url = "https://a.example/$itag",
                mimeType = mime,
                bitrate = bitrate,
                width = null,
                height = null,
                contentLength = null,
                quality = "",
                fps = null,
                qualityLabel = null,
                averageBitrate = bitrate,
                audioQuality = null,
                approxDurationMs = null,
                audioSampleRate = null,
                audioChannels = null,
                loudnessDb = null,
                lastModified = null,
                signatureCipher = null,
                cipher = null,
                audioTrack = audioTrack,
            )

        val nonOriginal = fmt(
            140,
            "audio/mp4; codecs=\"mp4a.40.2\"",
            128_000,
            PlayerResponse.StreamingData.Format.AudioTrack(displayName = "Other", id = "es", isAutoDubbed = true),
        )
        val muxed = fmt(18, "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"", 500_000, null)

        assertEquals(140, YouTubeStreamResolver.pickAudioFormat(listOf(nonOriginal), lowData = false)?.itag)
        assertEquals(18, YouTubeStreamResolver.pickAudioFormat(emptyList(), lowData = false, muxedFormats = listOf(muxed))?.itag)
    }
}
