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

package com.music.spotui.desktop.data

import com.music.spotui.desktop.data.cache.DiskSmartCache
import com.music.spotui.desktop.data.db.SqliteLibraryRepository
import com.music.spotui.desktop.data.settings.JsonSettingsRepository
import com.music.spotui.desktop.domain.model.ThemePreset
import com.music.spotui.desktop.domain.model.Track
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataLayerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `sqlite library persists tracks, playlists, likes, history and loudness`() = runTest {
        val dbFile = File(tempFolder.root, "library.db")
        val repo = SqliteLibraryRepository(dbFile)
        try {
            val t1 = Track(id = "t1", title = "Midnight City", artist = "M83", album = "Hurry Up", sourceUri = "file:///a.flac", lossless = true)
            val t2 = Track(id = "t2", title = "Wait", artist = "M83", album = "Hurry Up", sourceUri = "file:///b.flac", lossless = true)
            repo.upsertTracks(listOf(t1, t2))

            assertEquals(2, repo.tracks.value.size)
            repo.setLiked("t1", true)
            assertTrue(repo.getTrack("t1")!!.liked)

            val pl = repo.createPlaylist("Synthwave")
            repo.addTrackToPlaylist(pl.id, "t1")
            repo.addTrackToPlaylist(pl.id, "t2")
            assertEquals(listOf("t1", "t2"), repo.playlists.value.first().trackIds)

            repo.incrementPlayCount("t1", 120_000L)
            assertEquals(1, repo.getTrack("t1")!!.playCount)
            assertEquals(1, repo.getRecentHistory().size)

            repo.saveMeasuredLoudness("t1", "Hurry Up", -11.5f)
            repo.saveMeasuredLoudness("t2", "Hurry Up", -13.5f)
            assertEquals(-11.5f, repo.getMeasuredLoudness("t1")!!, 0.01f)
            assertEquals(-12.5f, repo.getAlbumLoudness("Hurry Up")!!, 0.01f)

            val found = repo.searchTracks("midnight")
            assertEquals(1, found.size)
            assertEquals("t1", found.first().id)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `json settings repository persists updates and restores backups`() = runTest {
        val file = File(tempFolder.root, "settings.json")
        val backup = File(tempFolder.root, "backup.json")
        val repo = JsonSettingsRepository(file)

        repo.update { it.copy(themePreset = ThemePreset.AMOLED_BLACK, cacheLimitMb = 2048) }
        repo.exportBackup(backup)

        repo.update { it.copy(themePreset = ThemePreset.DAYLIGHT, cacheLimitMb = 256) }
        assertEquals(ThemePreset.DAYLIGHT, repo.settings.value.themePreset)

        repo.importBackup(backup)
        assertEquals(ThemePreset.AMOLED_BLACK, repo.settings.value.themePreset)
        assertEquals(2048, repo.settings.value.cacheLimitMb)
    }

    @Test
    fun `smart cache cleans stale tmp, reports index stats and evicts LRU entries`() {
        val dir = tempFolder.newFolder("cache")
        val staleTmp = File(dir, "interrupted.cache.tmp").apply { writeBytes(ByteArray(1024)) }
        val oldFile = File(dir, "old.cache").apply { writeBytes(ByteArray(600_000)) }
        val newFile = File(dir, "new.cache").apply { writeBytes(ByteArray(600_000)) }

        val cache = DiskSmartCache(dir, limitMb = 1)
        assertTrue("Stale .tmp files must be removed on init", !staleTmp.exists())

        cache.registerFileForTest(oldFile, lastAccessMs = 1_000L)
        cache.registerFileForTest(newFile, lastAccessMs = 5_000L)
        assertEquals(2, cache.stats().entryCount)
        assertEquals(1_200_000L, cache.stats().usedBytes)

        cache.evictIfNeeded()
        assertEquals(1, cache.stats().entryCount)
        assertTrue("Oldest entry must be evicted first", !oldFile.exists())
        assertTrue("Newer entry must remain", newFile.exists())

        cache.clear()
        assertEquals(0, cache.stats().entryCount)
        assertNotNull(cache)
    }

    @Test
    fun `play events aggregate top tracks, top artists and respect time filters`() = runTest {
        val dbFile = File(tempFolder.root, "stats.db")
        val repo = SqliteLibraryRepository(dbFile)
        try {
            val spTrack = Track(
                id = "spotify:starlight",
                title = "Starlight",
                artist = "Muse",
                album = "Black Holes",
                sourceUri = "spotify:track:starlight",
                spotifyTrackId = "starlight",
            )
            val localTrack = Track(
                id = "local:wait",
                title = "Wait",
                artist = "M83",
                album = "Hurry Up",
                sourceUri = "file:///wait.flac",
            )
            val now = System.currentTimeMillis()
            repo.recordPlayEvent(spTrack, playedDurationMs = 120_000L, playedAtMs = now - 10_000L)
            repo.recordPlayEvent(spTrack, playedDurationMs = 130_000L, playedAtMs = now - 5_000L)
            repo.recordPlayEvent(localTrack, playedDurationMs = 90_000L, playedAtMs = now - 40L * 86_400_000L)

            val allTime = repo.getListeningStats(sinceMs = 0L)
            assertEquals(3, allTime.totalPlays)
            assertEquals(340_000L, allTime.totalListeningMs)
            assertEquals(2, allTime.uniqueTracks)
            assertEquals(2, allTime.uniqueArtists)
            assertEquals("spotify:starlight", allTime.topTracks.first().trackId)
            assertEquals(2, allTime.topTracks.first().playCount)

            val lastWeek = repo.getListeningStats(sinceMs = now - 7L * 86_400_000L)
            assertEquals(2, lastWeek.totalPlays)
            assertEquals("Muse", lastWeek.topArtists.first().artist)
        } finally {
            repo.close()
        }
    }
}
