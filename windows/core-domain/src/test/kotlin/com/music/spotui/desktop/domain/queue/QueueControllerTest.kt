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

package com.music.spotui.desktop.domain.queue

import com.music.spotui.desktop.domain.model.LyricLine
import com.music.spotui.desktop.domain.model.LyricWord
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.LyricsSyncType
import com.music.spotui.desktop.domain.model.RepeatMode
import com.music.spotui.desktop.domain.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class QueueControllerTest {

    private fun track(id: String, artist: String = "Artist $id") = Track(
        id = id,
        title = "Song $id",
        artist = artist,
        sourceUri = "file:///music/$id.flac",
        durationMs = 180_000L,
    )

    @Test
    fun `manual playNext and addToQueue take precedence over context queue`() {
        val controller = QueueController(Random(42))
        controller.setQueue(listOf(track("1"), track("2"), track("3")), startIndex = 0)

        controller.addToQueue(track("manual-2"))
        controller.playNext(track("manual-1"))

        assertEquals("manual-1", controller.peekNext()?.id)
        assertEquals("manual-1", controller.advanceNext()?.id)
        assertEquals("manual-2", controller.advanceNext()?.id)
        assertEquals("2", controller.advanceNext()?.id)
        assertEquals("3", controller.advanceNext()?.id)
        assertNull(controller.advanceNext())
    }

    @Test
    fun `repeat modes behave properly on advance and peek`() {
        val controller = QueueController(Random(42))
        controller.setQueue(listOf(track("1"), track("2")), startIndex = 1)

        controller.setRepeatMode(RepeatMode.TRACK)
        assertEquals("2", controller.peekNext(manualSkip = false)?.id)
        assertEquals("2", controller.advanceNext(manualSkip = false)?.id)
        // Manual skip overrides repeat-track
        assertNull(controller.advanceNext(manualSkip = true))

        controller.setRepeatMode(RepeatMode.CONTEXT)
        assertEquals("1", controller.peekNext()?.id)
        assertEquals("1", controller.advanceNext()?.id)
    }

    @Test
    fun `smart shuffle avoids clustering same artist when alternatives exist`() {
        val controller = QueueController(Random(7))
        val tracks = listOf(
            track("1", "Alpha"),
            track("2", "Alpha"),
            track("3", "Alpha"),
            track("4", "Beta"),
            track("5", "Gamma"),
            track("6", "Delta"),
        )
        controller.setQueue(tracks, startIndex = 0)
        controller.toggleShuffle()

        val items = controller.state.value.items
        assertEquals("1", items.first().track.id)
        for (i in 0 until items.lastIndex) {
            assertNotEquals(
                "Back-to-back same artist at index $i",
                items[i].track.artist,
                items[i + 1].track.artist,
            )
        }
    }

    @Test
    fun `word-synced lyrics timing calculates fractional progress accurately`() {
        val word = LyricWord(startMs = 1000, endMs = 2000, text = "Hello")
        assertEquals(0f, word.charsSungAt(500), 0.001f)
        assertEquals(2.5f, word.charsSungAt(1500), 0.001f)
        assertEquals(5f, word.charsSungAt(2500), 0.001f)

        val doc = LyricsDocument(
            trackId = "1",
            sourceLabel = "Test",
            syncType = LyricsSyncType.SYLLABLE,
            lines = listOf(
                LyricLine(timeMs = 1000, text = "Hello world", words = listOf(word)),
                LyricLine(timeMs = 5000, text = "Second line"),
            ),
        )
        assertEquals(-1, doc.activeLineIndexAt(500))
        assertEquals(0, doc.activeLineIndexAt(1200))
        assertEquals(1, doc.activeLineIndexAt(5500))
    }

    @Test
    fun `exportSession and restoreSession preserve queue, manual lane, flags and position`() {
        val original = QueueController(Random(9))
        original.setQueue(listOf(track("1"), track("2"), track("3")), startIndex = 1)
        original.playNext(track("manual-a"))
        original.setRepeatMode(RepeatMode.CONTEXT)
        val snapshot = original.exportSession(positionMs = 42_500L)

        val restored = QueueController(Random(9))
        val active = restored.restoreSession(snapshot)
        assertEquals("2", active?.id)
        assertEquals(1, restored.state.value.currentIndex)
        assertEquals(RepeatMode.CONTEXT, restored.state.value.repeatMode)
        assertEquals(listOf("manual-a"), restored.state.value.manualUpNext.map { it.track.id })
        assertEquals(42_500L, snapshot.positionMs)
    }

    @Test
    fun `appendToContextQueue appends non-duplicates without shifting current index or manual lane`() {
        val controller = QueueController(Random(11))
        controller.setQueue(listOf(track("1"), track("2")), startIndex = 1)
        controller.playNext(track("manual-1"))

        val added = controller.appendToContextQueue(listOf(track("2"), track("3"), track("4"), track("3")))
        assertEquals(2, added)
        assertEquals(1, controller.state.value.currentIndex)
        assertEquals(listOf("1", "2", "3", "4"), controller.state.value.items.map { it.track.id })
        assertEquals(listOf("manual-1"), controller.state.value.manualUpNext.map { it.track.id })
    }
}
