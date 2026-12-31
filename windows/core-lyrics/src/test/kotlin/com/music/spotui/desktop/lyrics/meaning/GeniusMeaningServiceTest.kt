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

package com.music.spotui.desktop.lyrics.meaning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeniusMeaningServiceTest {

    @Test
    fun `parses search hits, about text, and referents cleanly`() {
        val searchJson = """
            {"response":{"sections":[{"type":"song","hits":[{"result":{
              "id":42,"title":"Blinding Lights","artist_names":"The Weeknd",
              "url":"https://genius.com/blinding-lights","song_art_image_thumbnail_url":"https://img/a.jpg"
            }}]}]}}
        """.trimIndent()
        val hits = GeniusMeaningService.parseSearch(searchJson)
        assertEquals(1, hits.size)
        assertEquals(42L, hits[0].id)
        assertEquals("Blinding Lights", hits[0].title)

        val aboutJson = """{"response":{"song":{"description":{"plain":"Synth-pop anthem."}}}}"""
        assertEquals("Synth-pop anthem.", GeniusMeaningService.parseAbout(aboutJson))
        assertEquals("", GeniusMeaningService.parseAbout("""{"response":{"song":{"description":{"plain":"?"}}}}"""))

        val refJson = """
            {"response":{"next_page":null,"referents":[
              {"fragment":"I said, ooh, I'm blinded","classification":"verified","is_description":false,
               "annotations":[{"state":"accepted","verified":true,"votes_total":120,"body":{"plain":"About Las Vegas lights."}}]},
              {"fragment":"skip","is_description":true,"annotations":[{"body":{"plain":"ignored"}}]}
            ]}}
        """.trimIndent()
        val (notes, hasMore) = GeniusMeaningService.parseReferents(refJson)
        assertEquals(1, notes.size)
        assertTrue(notes[0].verified)
        assertEquals(120, notes[0].votes)
        assertFalse(hasMore)
    }
}
