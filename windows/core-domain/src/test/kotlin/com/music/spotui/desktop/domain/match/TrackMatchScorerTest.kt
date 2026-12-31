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

package com.music.spotui.desktop.domain.match

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackMatchScorerTest {

    @Test
    fun matchesArtistDashTitleUploadsCleanly() {
        val score = TrackMatchScorer.score(
            targetTitle = "KALYPSO",
            targetArtist = "NXSTY",
            targetDurationMs = 152_000L,
            candidateTitle = "NXSTY - KALYPSO (Official Audio)",
            candidateArtist = "PhonkVault",
            candidateDurationMs = 153_000L,
            isOfficialAudio = true,
        )
        assertNotNull(score)
        assertTrue("Expected score >= 0.7, got $score", score!! >= 0.7)
    }

    @Test
    fun penalizesCoversNightcoreAndSlowedVersions() {
        val original = TrackMatchScorer.score(
            targetTitle = "Midnight City",
            targetArtist = "M83",
            targetDurationMs = 243_000L,
            candidateTitle = "Midnight City",
            candidateArtist = "M83",
            candidateDurationMs = 243_000L,
            isOfficialAudio = true,
        )!!
        val cover = TrackMatchScorer.score(
            targetTitle = "Midnight City",
            targetArtist = "M83",
            targetDurationMs = 243_000L,
            candidateTitle = "Midnight City (Acoustic Cover)",
            candidateArtist = "Random Guy",
            candidateDurationMs = 245_000L,
        ) ?: 0.0
        val nightcore = TrackMatchScorer.score(
            targetTitle = "Midnight City",
            targetArtist = "M83",
            targetDurationMs = 243_000L,
            candidateTitle = "Midnight City (Nightcore Slowed)",
            candidateArtist = "M83",
            candidateDurationMs = 243_000L,
        ) ?: 0.0

        assertTrue("Original ($original) must outscore cover ($cover)", original > cover + 0.4)
        assertTrue("Original ($original) must outscore nightcore ($nightcore)", original > nightcore + 0.4)
    }

    @Test
    fun stripsUnicodeAccentsAndRejectsUnrelatedTitles() {
        val accented = TrackMatchScorer.score(
            targetTitle = "Café del Mar",
            targetArtist = "Energy 52",
            targetDurationMs = 200_000L,
            candidateTitle = "Cafe del Mar",
            candidateArtist = "Energy 52",
            candidateDurationMs = 201_000L,
        )
        assertNotNull(accented)
        assertTrue(accented!! >= 0.75)

        val unrelated = TrackMatchScorer.score(
            targetTitle = "Midnight City",
            targetArtist = "M83",
            targetDurationMs = 240_000L,
            candidateTitle = "Totally Different Song",
            candidateArtist = "Other Band",
            candidateDurationMs = 240_000L,
        )
        assertNull(unrelated)
    }
}
