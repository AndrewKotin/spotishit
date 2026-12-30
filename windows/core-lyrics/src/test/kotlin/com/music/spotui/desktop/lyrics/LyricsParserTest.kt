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

package com.music.spotui.desktop.lyrics

import com.music.spotui.desktop.domain.model.LyricsSyncType
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.lyrics.parser.LyricsParser
import com.music.spotui.desktop.lyrics.providers.WordSyncedLyricsProviders
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {

    @Test
    fun `parses enhanced word-synced LRC accurately`() {
        val raw = """
            [offset:100]
            [00:10.00] <00:10.00>Spotishit <00:10.60>plays <00:11.10>lossless
            [00:20.00] <00:20.00>Across <00:20.50>Windows
        """.trimIndent()

        val doc = LyricsParser.parse(raw, "t1", "Test")!!
        assertEquals(LyricsSyncType.SYLLABLE, doc.syncType)
        assertEquals(100L, doc.offsetMs)
        // Includes initial gap + line 1 + mid gap + line 2
        val sungLines = doc.lines.filter { !it.isGap }
        assertEquals(2, sungLines.size)
        assertEquals(3, sungLines[0].words.size)
        assertEquals("Spotishit", sungLines[0].words[0].text)
        assertEquals(10_000L, sungLines[0].words[0].startMs)
        assertEquals(10_600L, sungLines[0].words[0].endMs)
    }

    @Test
    fun `parses word-synced TTML with duet agent alignment`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="00:01.000" end="00:03.000" ttm:agent="v1">
                  <span begin="00:01.000" end="00:01.800">Hello</span>
                  <span begin="00:01.800" end="00:03.000">world</span>
                </p>
                <p begin="00:04.000" end="00:06.000" ttm:agent="v2">
                  <span begin="00:04.000" end="00:06.000">Reply</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()

        val doc = LyricsParser.parse(ttml, "t2", "TTML")
        assertNotNull(doc)
        assertEquals(LyricsSyncType.SYLLABLE, doc!!.syncType)
        val sung = doc.lines.filter { !it.isGap }
        assertEquals(2, sung.size)
        assertEquals(false, sung[0].alignEnd)
        assertEquals(true, sung[1].alignEnd)
        assertTrue(sung[0].isWordSynced)
        assertEquals("Hello world", sung[0].text)
    }

    @Test
    fun `parses LyricsPlus syllable timings and merges intra-word syllables with duet alignment`() {
        val providers = WordSyncedLyricsProviders(OkHttpClient())
        val track = Track(id = "sp1", title = "Starlight", artist = "Muse", durationMs = 240_000L, sourceUri = "")
        val payload = """
            {
              "metadata": {
                "title": "Starlight",
                "artist": "Muse",
                "source": "AppleMusic",
                "agents": {
                  "v1": { "type": "person" },
                  "v2": { "type": "person" }
                }
              },
              "lyrics": [
                {
                  "time": 1000,
                  "duration": 2000,
                  "element": { "singer": "v1" },
                  "syllabus": [
                    { "time": 1000, "duration": 300, "text": "Hel" },
                    { "time": 1300, "duration": 400, "text": "lo " },
                    { "time": 1700, "duration": 500, "text": "world" }
                  ]
                },
                {
                  "time": 3200,
                  "duration": 1000,
                  "element": { "singer": "v2" },
                  "syllabus": [
                    { "time": 3200, "duration": 800, "text": "Back" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val doc = providers.parseLyricsPlus(payload, track)
        assertNotNull(doc)
        assertEquals(LyricsSyncType.SYLLABLE, doc!!.syncType)
        assertEquals("LyricsPlus · AppleMusic", doc.sourceLabel)
        assertEquals(2, doc.lines.size)
        assertEquals(false, doc.lines[0].alignEnd)
        assertEquals(true, doc.lines[1].alignEnd)
        assertEquals("Hello world", doc.lines[0].text)
        assertEquals(2, doc.lines[0].words.size)
        assertEquals("Hello", doc.lines[0].words[0].text)
        assertEquals(2, doc.lines[0].words[0].syllables.size)
        assertEquals(0, doc.lines[0].words[0].syllables[0].startChar)
        assertEquals(3, doc.lines[0].words[0].syllables[0].endChar)
    }

    @Test
    fun `parses NetEase YRC strips credits and attaches translations`() {
        val providers = WordSyncedLyricsProviders(OkHttpClient())
        val track = Track(id = "ne1", title = "Nightcall", artist = "Kavinsky", durationMs = 258_000L, sourceUri = "")
        val yrc = """
            [0,500](0,500,0)作词：Kavinsky
            [1000,1500](1000,400,0)I'm (1400,300,0)giv(1700,300,0)ing (2000,500,0)you
        """.trimIndent()
        val tlyric = "[00:01.00]Я даю тебе"

        val doc = providers.parseNetEaseYrc(yrc, tlyric, track)
        assertNotNull(doc)
        assertEquals(LyricsSyncType.SYLLABLE, doc!!.syncType)
        assertEquals(1, doc.lines.size)
        assertEquals("I'm giving you", doc.lines[0].text)
        assertEquals("Я даю тебе", doc.lines[0].translation)
        assertEquals(3, doc.lines[0].words.size)
        assertEquals("giving", doc.lines[0].words[1].text)
        assertEquals(2, doc.lines[0].words[1].syllables.size)
    }

    @Test
    fun `parses BetterLyrics and PaxSenix TTML JSON payloads`() {
        val providers = WordSyncedLyricsProviders(OkHttpClient())
        val track = Track(id = "tt1", title = "Midnight", artist = "M83", durationMs = 240_000L, sourceUri = "")
        val ttml = """<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="00:02.000" end="00:04.000"><span begin="00:02.000" end="00:03.000">Wait</span><span begin="00:03.000" end="00:04.000">here</span></p></div></body></tt>"""
        val escaped = ttml.replace("\"", "\\\"")

        val better = providers.parseBetterLyrics("""{"ttml":"$escaped"}""", track)
        assertNotNull(better)
        assertEquals("BetterLyrics", better!!.sourceLabel)
        assertEquals(LyricsSyncType.SYLLABLE, better.syncType)

        val pax = providers.parsePaxSenix("""{"ttmlContent":"$escaped","metadata":{"duration":240000}}""", track)
        assertNotNull(pax)
        assertEquals("PaxSenix · Apple Music", pax!!.sourceLabel)
        assertEquals(LyricsSyncType.SYLLABLE, pax.syncType)
    }
}
