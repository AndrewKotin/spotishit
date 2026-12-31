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
import com.music.spotui.desktop.domain.recommendation.AUDIO_PROFILE_DIM
import com.music.spotui.desktop.domain.recommendation.AudioProfileEdge
import com.music.spotui.desktop.domain.recommendation.AudioProfileEdges
import com.music.spotui.desktop.domain.recommendation.AudioProfileFeatures
import com.music.spotui.desktop.domain.recommendation.AudioProfileMath
import com.music.spotui.desktop.domain.recommendation.JAMENDO_THEMES
import com.music.spotui.desktop.domain.recommendation.TrackAudioProfile
import com.music.spotui.desktop.domain.recommendation.WaveFeedbackEvent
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

    @Test
    fun `dislikes and wave feedback persist across reopen and filter by sinceMs`() = runTest {
        val dbFile = File(tempFolder.root, "wave.db")
        val now = System.currentTimeMillis()
        val track = Track(
            id = "t-dis",
            title = "Skip Me (Remastered)",
            artist = "Test Artist",
            album = "Album",
            sourceUri = "stream:t-dis",
            year = 2021,
        )

        val repo = SqliteLibraryRepository(dbFile)
        try {
            repo.setDisliked(track, true)
            assertTrue(track.id in repo.dislikedTrackIds.value)
            val dislikes = repo.getDislikedTracks()
            assertEquals(1, dislikes.size)
            assertEquals("Test Artist", dislikes.first().artist)

            repo.recordWaveFeedback(
                WaveFeedbackEvent(
                    trackId = "old",
                    title = "Old Song",
                    artist = "Old Artist",
                    sourceContext = "wave",
                    playedMs = 20_000L,
                    durationMs = 200_000L,
                    completed = false,
                    createdAtMs = now - 30L * 86_400_000L,
                )
            )
            repo.recordWaveFeedback(
                WaveFeedbackEvent(
                    trackId = "recent",
                    title = "Recent Song",
                    artist = "Recent Artist",
                    sourceContext = "wave",
                    playedMs = 190_000L,
                    durationMs = 200_000L,
                    completed = true,
                    createdAtMs = now - 2_000L,
                )
            )
        } finally {
            repo.close()
        }

        val reopened = SqliteLibraryRepository(dbFile)
        try {
            assertTrue(track.id in reopened.dislikedTrackIds.value)
            val recentEvents = reopened.getWaveFeedbackEvents(now - 7L * 86_400_000L)
            assertEquals(1, recentEvents.size)
            assertEquals("recent", recentEvents.first().trackId)
            assertTrue(recentEvents.first().completed)

            reopened.setDisliked(track, false)
            assertTrue(track.id !in reopened.dislikedTrackIds.value)
            assertEquals(0, reopened.getDislikedTracks().size)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun `audio profiles persist quantized vectors, themes and features across reopen`() = runTest {
        val dbFile = File(tempFolder.root, "profiles.db")
        val qVec = AudioProfileMath.quantizeVector(FloatArray(AUDIO_PROFILE_DIM) { i -> kotlin.math.sin(i * 0.03f) })!!
        val themes = FloatArray(JAMENDO_THEMES.size) { i -> if (i == 5) 0.72f else 0.01f }
        val profile = TrackAudioProfile(
            trackId = "p-1",
            features = AudioProfileFeatures(
                duration = 210.0,
                intro = 1.2,
                outro = 2.4,
                lufs = -10.5,
                spread = 4.2,
                bpm = 128.0,
                confidence = 2.1,
                onsets = 4.1,
                percival = 128.0,
                cycles = listOf(listOf(128.0, 0.62)),
                ml = mapOf("relaxed" to 0.1, "party" to 0.85, "danceable" to 0.9),
            ),
            themes = themes,
            edges = AudioProfileEdges(
                start = AudioProfileEdge(bpm = 126.0, key = "A", scale = "minor", keyStrength = 0.75, lu = -11.0, bands = listOf(0.4, 0.3, 0.2, 0.1)),
                end = AudioProfileEdge(bpm = 128.0, key = "C", scale = "major", keyStrength = 0.80, lu = -10.0, bands = listOf(0.35, 0.35, 0.2, 0.1)),
            ),
            meanVec = qVec,
            startVec = qVec,
            endVec = qVec,
        )

        val repo = SqliteLibraryRepository(dbFile)
        try {
            repo.saveAudioProfile(profile)
            assertEquals(1, repo.audioProfileCount.value)
            assertTrue(repo.hasAudioProfile("p-1"))
        } finally {
            repo.close()
        }

        val reopened = SqliteLibraryRepository(dbFile)
        try {
            assertEquals(1, reopened.audioProfileCount.value)
            val loaded = reopened.getAudioProfiles(listOf("p-1", "missing"))
            assertEquals(1, loaded.size)
            val p = loaded["p-1"]!!
            assertEquals(128.0, p.features.bpm, 1e-4)
            assertEquals(0.85, p.features.ml["party"] ?: 0.0, 1e-4)
            assertEquals(0.72, p.theme("calm"), 1e-4)
            assertEquals(1.0, AudioProfileMath.cosine(qVec, p.meanVec), 1e-6)
            assertEquals("C", p.edges.end.key)
        } finally {
            reopened.close()
        }
    }
}
