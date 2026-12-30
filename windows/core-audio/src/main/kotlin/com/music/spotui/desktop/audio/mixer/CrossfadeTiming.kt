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

package com.music.spotui.desktop.audio.mixer

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Pure gapless and crossfade timing rules ported from Spotishit Android's CrossfadeTiming.java.
 */
object CrossfadeTiming {
    const val MIN_PREPARE_WINDOW_MS = 20_000L
    const val EAGER_STANDBY_AFTER_MS = 1_500L

    fun clockTime(songMs: Long, speed: Float): Long =
        if (speed > 0f) (songMs / speed.toDouble()).roundToLong() else songMs

    fun prepareWindowMs(fadeMs: Int): Long =
        max(MIN_PREPARE_WINDOW_MS, max(0, fadeMs) + 15_000L)

    fun shouldPrepareStandby(
        fadeMs: Int,
        positionMs: Long,
        remainingMs: Long,
        hasNext: Boolean,
        eagerStandby: Boolean = true,
    ): Boolean {
        if (!hasNext || remainingMs <= 0L) return false
        if (remainingMs <= prepareWindowMs(fadeMs)) return true
        return eagerStandby && positionMs >= EAGER_STANDBY_AFTER_MS
    }

    /** Caps the fade length to at most half the incoming track's duration. */
    fun effectiveFadeMs(fadeMs: Int, incomingDurationMs: Long): Int =
        if (incomingDurationMs > 0L) min(fadeMs, (incomingDurationMs / 2L).toInt()).coerceAtLeast(0)
        else fadeMs.coerceAtLeast(0)

    fun shouldStartCrossfade(fadeMs: Int, remainingMs: Long, standbyReady: Boolean): Boolean =
        fadeMs > 0 && standbyReady && remainingMs in 1L..fadeMs.toLong()
}
