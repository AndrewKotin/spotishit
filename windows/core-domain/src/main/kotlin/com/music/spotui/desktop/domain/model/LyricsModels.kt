/*
 * Spotishit - an open music player framework.
 * Copyright (C) 2026 Spotishit contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spotishit and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spotishit is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 *
 * Word/syllable timing model adapted from Spotishit Android (StudioLyricLine.kt)
 * and BitChord (GNU GPL v3). See NOTICE.md.
 */

package com.music.spotui.desktop.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class LyricsSyncType {
    NONE,
    PLAIN,
    LINE,
    SYLLABLE,
}

@Serializable
data class LyricSyllable(
    val startMs: Long,
    val endMs: Long,
    val startChar: Int,
    val endChar: Int,
)

@Serializable
data class LyricWord(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val syllables: List<LyricSyllable> = emptyList(),
) {
    /** Fractional character count sung at [positionMs], for smooth left-to-right sweep drawing. */
    fun charsSungAt(positionMs: Long): Float {
        if (positionMs <= startMs) return 0f
        if (positionMs >= endMs) return text.length.toFloat()
        if (syllables.isEmpty()) {
            val span = (endMs - startMs).coerceAtLeast(1L)
            return (positionMs - startMs).toFloat() / span * text.length
        }
        for (s in syllables) {
            if (positionMs < s.startMs) return s.startChar.toFloat()
            if (positionMs < s.endMs) {
                val span = (s.endMs - s.startMs).coerceAtLeast(1L)
                val progress = (positionMs - s.startMs).toFloat() / span
                return s.startChar + progress * (s.endChar - s.startChar)
            }
        }
        return text.length.toFloat()
    }

    /** Normalized [0..1] progress through this word at [positionMs]. */
    fun progressAt(positionMs: Long): Float {
        if (text.isEmpty()) return if (positionMs >= endMs) 1f else 0f
        return (charsSungAt(positionMs) / text.length.toFloat()).coerceIn(0f, 1f)
    }
}

@Serializable
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val sungUntilMs: Long? = null,
    val background: LyricLine? = null,
    val alignEnd: Boolean = false,
    val translation: String? = null,
) {
    val isGap: Boolean get() = text.isBlank()
    val isWordSynced: Boolean get() = words.isNotEmpty()

    val endMs: Long
        get() {
            val lead = words.lastOrNull()?.endMs ?: sungUntilMs ?: (timeMs + 4_000L)
            val bg = background?.endMs ?: lead
            return maxOf(lead, bg)
        }
}

@Serializable
data class LyricsDocument(
    val trackId: String,
    val sourceLabel: String,
    val syncType: LyricsSyncType,
    val lines: List<LyricLine>,
    val offsetMs: Long = 0L,
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    /** Returns the active line index at [positionMs] (applying [offsetMs]), or -1 before the first line. */
    fun activeLineIndexAt(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        if (syncType == LyricsSyncType.PLAIN || syncType == LyricsSyncType.NONE) return -1
        val effectivePos = positionMs + offsetMs
        var low = 0
        var high = lines.lastIndex
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= effectivePos) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }
}
