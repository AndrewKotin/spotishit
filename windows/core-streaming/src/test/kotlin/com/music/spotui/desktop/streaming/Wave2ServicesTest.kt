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

import org.junit.Assert.assertEquals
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
}
