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

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Pure shared track-matching scorer used across all streaming and self-hosted audio resolvers.
 *
 * Properly preserves `"Artist - Title"` uploads while stripping trailing release/audio tags,
 * penalizes covers/karaoke/nightcore/slowed/remix unless requested, and checks duration proximity.
 */
object TrackMatchScorer {

    private val BRACKETS = Regex("\\([^)]*\\)|\\[[^]]*]")
    private val FEATURE_TAG = Regex("[(\\[]\\s*(feat|ft|featuring|with)\\.?\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val TRAILING_EDITION = Regex(
        "\\s+[-–—]\\s*(?:remaster(?:ed)?|official\\s*audio|official\\s*video|lyric\\s*video|radio\\s*edit|audio|lyrics|visualizer|hd|hq).*$",
        RegexOption.IGNORE_CASE,
    )
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val ACCENTS = Regex("\\p{M}+")
    private val WHITESPACE = Regex("\\s+")
    private val PENALTY_WORDS = setOf(
        "cover", "karaoke", "tribute", "reaction", "tutorial", "nightcore", "slowed", "8d", "remix",
    )

    fun withoutFeatures(title: String): String =
        title.replace(FEATURE_TAG, " ").replace(WHITESPACE, " ").trim()

    fun cleanTitle(title: String): String =
        withoutFeatures(title)
            .replace(BRACKETS, " ")
            .replace(TRAILING_EDITION, "")
            .replace(WHITESPACE, " ")
            .trim()

    fun words(text: String): Set<String> {
        val plain = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(ACCENTS, "")
        return plain.split(NON_WORD).filter { it.isNotBlank() }.toSet()
    }

    /**
     * Returns a similarity score in `[0.35..1.12]`, or `null` when the candidate does not
     * sufficiently match the target track.
     */
    fun score(
        targetTitle: String,
        targetArtist: String,
        targetDurationMs: Long,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationMs: Long,
        isOfficialAudio: Boolean = false,
    ): Double? {
        val targetTitleWords = words(cleanTitle(targetTitle))
        val candTitleWords = words(cleanTitle(candidateTitle))
        if (targetTitleWords.isEmpty() || candTitleWords.isEmpty()) return null

        val sharedTitle = targetTitleWords.intersect(candTitleWords).size.toDouble()
        val titleRatio = (sharedTitle / targetTitleWords.size) * 0.7 + (sharedTitle / candTitleWords.size) * 0.3
        if (titleRatio < 0.35) return null

        val targetArtistWords = words(targetArtist)
        val candArtistWords = words("$candidateArtist $candidateTitle")
        val artistMatch = if (targetArtistWords.isEmpty()) {
            0.5
        } else {
            targetArtistWords.intersect(candArtistWords).size.toDouble() / targetArtistWords.size
        }

        val durationScore = if (targetDurationMs > 0L && candidateDurationMs > 0L) {
            val diffSec = abs(candidateDurationMs - targetDurationMs) / 1000.0
            when {
                diffSec <= 3.0 -> 1.0
                diffSec <= 8.0 -> 0.85
                diffSec <= 20.0 -> 0.55
                diffSec <= 45.0 -> 0.2
                else -> -0.35
            }
        } else {
            0.5
        }

        val targetAllWords = words(targetTitle)
        val candAllWords = words("$candidateTitle $candidateArtist")
        val badWordPenalty = PENALTY_WORDS.count { it in candAllWords && it !in targetAllWords } * 0.35
        val audioBonus = if (isOfficialAudio) 0.12 else 0.0

        val total = titleRatio * 0.45 + artistMatch * 0.30 + durationScore * 0.25 + audioBonus - badWordPenalty
        return total.takeIf { it >= 0.35 }
    }
}
