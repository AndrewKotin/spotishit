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

package com.music.spotui.desktop.domain.recommendation

import com.music.spotui.desktop.domain.model.Track
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationEngineTest {

    private fun track(
        id: String,
        title: String = "Track $id",
        artist: String = "Artist $id",
        album: String = "Album $id",
        year: Int = 2022,
        liked: Boolean = false,
        spotifyTrackId: String? = "sp-$id",
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = 200_000L,
        sourceUri = "stream:$id",
        year = year,
        liked = liked,
        spotifyTrackId = spotifyTrackId,
    )

    @Test
    fun canonicalRecordingKeyCollapsesEditionsAndFeatures() {
        val k1 = RecommendationEngine.canonicalRecordingKey("Blinding Lights", "The Weeknd")
        val k2 = RecommendationEngine.canonicalRecordingKey("Blinding Lights (Remastered 2024)", "The Weeknd feat. Someone")
        val k3 = RecommendationEngine.canonicalRecordingKey("Blinding Lights - Radio Edit", "The Weeknd")
        val k4 = RecommendationEngine.canonicalRecordingKey("Blinding Lights [VIP]", "The Weeknd")

        assertEquals(k1, k2)
        assertEquals(k1, k3)
        assertEquals(k1, k4)
    }

    @Test
    fun eventWeightMatchesMadokCurve() {
        // Completed or >= 90% => +3.0
        assertEquals(3.0, RecommendationEngine.eventWeight(WaveFeedbackEvent("1", "t", "a", playedMs = 100, durationMs = 200, completed = true)), 1e-6)
        assertEquals(3.0, RecommendationEngine.eventWeight(WaveFeedbackEvent("1", "t", "a", playedMs = 180, durationMs = 200, sourceContext = "wave")), 1e-6)

        // Wave skip < 30% => -1.5; outside wave => 0.0
        assertEquals(-1.5, RecommendationEngine.eventWeight(WaveFeedbackEvent("1", "t", "a", playedMs = 20, durationMs = 200, sourceContext = "wave")), 1e-6)
        assertEquals(0.0, RecommendationEngine.eventWeight(WaveFeedbackEvent("1", "t", "a", playedMs = 20, durationMs = 200, sourceContext = "other")), 1e-6)

        // Partial listen: +1.0 (wave >= 50%, outside >= 30%)
        assertEquals(1.0, RecommendationEngine.eventWeight(WaveFeedbackEvent("1", "t", "a", playedMs = 110, durationMs = 200, sourceContext = "wave")), 1e-6)
        assertEquals(0.0, RecommendationEngine.eventWeight(WaveFeedbackEvent("1", "t", "a", playedMs = 80, durationMs = 200, sourceContext = "wave")), 1e-6)
        assertEquals(1.0, RecommendationEngine.eventWeight(WaveFeedbackEvent("1", "t", "a", playedMs = 70, durationMs = 200, sourceContext = "other")), 1e-6)
    }

    @Test
    fun playlistTrackWeightDecaysForLargePlaylists() {
        assertEquals(2.0, RecommendationEngine.playlistTrackWeight(5), 1e-6)
        assertEquals(2.0, RecommendationEngine.playlistTrackWeight(10), 1e-6)
        val w100 = RecommendationEngine.playlistTrackWeight(100)
        assertTrue("Expected ~0.632, got $w100", w100 < 1.0 && w100 > 0.5)
        assertTrue(RecommendationEngine.playlistTrackWeight(5000) >= 0.2)
    }

    @Test
    fun buildTasteProfileHandlesDecayNegativeArtistSkipsAndDislikes() {
        val now = 200L * 86_400_000L
        val events = listOf(
            // Recent completed listen: +3.0
            WaveFeedbackEvent("t1", "Song 1", "FavArtist", year = 2021, sourceContext = "wave", playedMs = 200_000, durationMs = 200_000, completed = true, createdAtMs = now - 5L * 86_400_000L),
            // Old (>90d) completed listen: +3.0 * 0.5 = +1.5
            WaveFeedbackEvent("t2", "Song 2", "OldArtist", year = 1995, sourceContext = "other", playedMs = 200_000, durationMs = 200_000, completed = true, createdAtMs = now - 120L * 86_400_000L),
            // Outside 180d window: ignored
            WaveFeedbackEvent("t3", "Song 3", "AncientArtist", year = 1985, sourceContext = "other", playedMs = 200_000, durationMs = 200_000, completed = true, createdAtMs = now - 190L * 86_400_000L),
            // Negative wave skip inside 21 days: -1.5 + skip memory
            WaveFeedbackEvent("t4", "Bad Song", "SkipArtist", year = 2023, sourceContext = "wave", playedMs = 10_000, durationMs = 200_000, completed = false, createdAtMs = now - 3L * 86_400_000L),
        )
        val dislikes = listOf(
            DislikedTrackRecord("t5", RecommendationEngine.canonicalRecordingKey("Hate Song", "DislikedArtist"), "DislikedArtist", now),
        )
        val profile = RecommendationEngine.buildTasteProfile(
            feedbackEvents = events,
            likedTracks = emptyList(),
            playlistTracks = emptyList(),
            dislikedTracks = dislikes,
            nowMs = now,
        )

        val favAff = profile.artistAffinity["favartist"] ?: 0.0
        val oldAff = profile.artistAffinity["oldartist"] ?: 0.0
        assertEquals(1.0, favAff, 1e-6)
        assertTrue(oldAff > 0.0 && oldAff < favAff)
        assertFalse("ancientartist" in profile.knownArtists)
        assertFalse("skipartist" in profile.knownArtists)
        assertTrue("t4" in profile.skippedTrackIds)
        assertTrue(RecommendationEngine.canonicalRecordingKey("Bad Song (Live)", "SkipArtist") in profile.skippedCanonicalKeys)
        assertTrue((profile.dislikePressure["dislikedartist"] ?: 0.0) > 0.9)
        assertEquals(1.0, profile.decadeAffinity[2020] ?: 0.0, 1e-6)
        assertTrue((profile.decadeAffinity[1990] ?: 0.0) > 0.0)
    }

    @Test
    fun exploreShareAdaptsToLastCompletion() {
        assertEquals(0.35, RecommendationEngine.exploreShare(false, null), 1e-6)
        assertEquals(0.50, RecommendationEngine.exploreShare(true, 0.20), 1e-6)
        assertEquals(0.30, RecommendationEngine.exploreShare(true, 0.95), 1e-6)
        assertEquals(0.35, RecommendationEngine.exploreShare(true, 0.60), 1e-6)
    }

    @Test
    fun pickWaveBatchExcludesDislikesSkipsAndCanonicalDuplicates() {
        val disliked = track("bad", title = "Nope", artist = "Hated")
        val skipped = track("skp", title = "Meh", artist = "Boring")
        val remaster = track("rem", title = "Track A (Remastered 2025)", artist = "Artist A")
        val profile = TasteProfile(
            artistAffinity = mapOf("artist a" to 0.9),
            knownArtists = setOf("artist a"),
            dislikedTrackIds = setOf(disliked.id),
            dislikedCanonicalKeys = setOf(RecommendationEngine.canonicalRecordingKey(disliked.title, disliked.artist)),
            skippedTrackIds = setOf(skipped.id),
            skippedCanonicalKeys = setOf(RecommendationEngine.canonicalRecordingKey(skipped.title, skipped.artist)),
        )
        val candidates = listOf(
            WaveCandidate(disliked, WaveCandidateSource.MOOD),
            WaveCandidate(skipped, WaveCandidateSource.MOOD),
            WaveCandidate(track("a1", title = "Track A", artist = "Artist A"), WaveCandidateSource.MOOD),
            WaveCandidate(remaster, WaveCandidateSource.MOOD),
            WaveCandidate(track("b1", title = "Track B", artist = "Artist B"), WaveCandidateSource.EXPLORE),
            WaveCandidate(track("c1", title = "Track C", artist = "Artist C"), WaveCandidateSource.EXPLORE),
            WaveCandidate(track("d1", title = "Track D", artist = "Artist D"), WaveCandidateSource.EXPLORE),
            WaveCandidate(track("e1", title = "Track E", artist = "Artist E"), WaveCandidateSource.EXPLORE),
        )
        val (batch, session) = RecommendationEngine.pickWaveBatch(
            candidates = candidates,
            profile = profile,
            limit = 6,
            random = Random(42),
        )
        val ids = batch.map { it.id }.toSet()
        assertFalse("bad" in ids)
        assertFalse("skp" in ids)
        // Only one canonical copy of Track A allowed
        assertEquals(1, batch.count { it.artist == "Artist A" })
        assertEquals(5, batch.size)
        assertEquals(5, session.seenTrackIds.size)
    }

    @Test
    fun buildPlaylistOfTheDayIsDeterministicAndCapsAlbumsAndArtists() {
        val pool = listOf(
            track("1", artist = "Same", album = "Alb1"),
            track("2", artist = "Same", album = "Alb1"),
            track("3", artist = "Same", album = "Alb2"),
            track("4", artist = "Same", album = "Alb3"),
            track("5", artist = "Other1", album = "OA1"),
            track("6", artist = "Other2", album = "OA2"),
            track("7", artist = "Disliked", album = "DA1"),
        )
        val profile = TasteProfile(
            dislikedTrackIds = setOf("7"),
            dislikedCanonicalKeys = setOf(RecommendationEngine.canonicalRecordingKey("Track 7", "Disliked")),
        )
        val day1a = RecommendationEngine.buildPlaylistOfTheDay(pool, profile, epochDay = 20000L, limit = 4)
        val day1b = RecommendationEngine.buildPlaylistOfTheDay(pool, profile, epochDay = 20000L, limit = 4)
        assertEquals(day1a.map { it.id }, day1b.map { it.id })
        assertTrue(day1a.none { it.id == "7" })
        assertTrue(day1a.count { it.artist == "Same" } <= 2)
    }

    @Test
    fun recommendForPlaylistExcludesExistingAndRemastersAndCapsArtists() {
        val existing = listOf(
            track("p1", title = "Classic Song", artist = "Hero", year = 2015),
        )
        val candidates = listOf(
            track("p1-rem", title = "Classic Song (Remastered)", artist = "Hero", year = 2015),
            track("h1", title = "Another Hit", artist = "Hero", year = 2016),
            track("h2", title = "Second Hit", artist = "Hero", year = 2017),
            track("h3", title = "Third Hit", artist = "Hero", year = 2018),
            track("o1", title = "Fresh Track", artist = "Newcomer", year = 2016),
        )
        val recs = RecommendationEngine.recommendForPlaylist(
            playlistTracks = existing,
            candidates = candidates,
            profile = TasteProfile(),
            limit = 10,
            random = Random(7),
        )
        assertTrue(recs.none { it.id == "p1-rem" })
        assertTrue(recs.count { it.artist == "Hero" } <= 2)
        assertTrue(recs.any { it.id == "o1" })
        assertTrue(abs(recs.size - 3) == 0)
    }
}
