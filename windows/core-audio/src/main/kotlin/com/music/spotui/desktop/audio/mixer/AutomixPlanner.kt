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

import kotlin.math.abs
import kotlin.math.roundToInt

data class AutomixTransitionPlan(
    val crossfadeMs: Int,
    val djFilter: Boolean,
    val tempoBpm: Float? = null,
    val reason: String = "",
)

/**
 * Pure tempo/outro-aware Automix planner that chooses bar-aligned crossfade durations
 * and DJ sweep filters between consecutive tracks.
 */
object AutomixPlanner {
    private const val DEFAULT_FADE_MS = 5_500
    private const val MIN_FADE_MS = 3_000
    private const val MAX_FADE_MS = 10_000

    fun planTransition(
        outgoingDurationMs: Long,
        outgoingBpm: Float?,
        incomingBpm: Float?,
        outgoingFadeOutSec: Float? = null,
        incomingFadeInSec: Float? = null,
    ): AutomixTransitionPlan {
        val outDurSec = (outgoingDurationMs / 1000f).coerceAtLeast(0f)
        val outTailSec = if (outgoingFadeOutSec != null && outDurSec > 0f) {
            (outDurSec - outgoingFadeOutSec).takeIf { it in 1.5f..25f }
        } else null
        val inHeadSec = incomingFadeInSec?.takeIf { it in 1.0f..20f }

        val validOutBpm = outgoingBpm?.takeIf { it in 50f..220f }
        val validInBpm = incomingBpm?.takeIf { it in 50f..220f }

        if (validOutBpm != null && validInBpm != null) {
            val avgBpm = (validOutBpm + validInBpm) * 0.5f
            val deltaRatio = abs(validOutBpm - validInBpm) / maxOf(validOutBpm, validInBpm)
            if (deltaRatio <= 0.15f) {
                // Bar-aligned: 8 or 16 beats depending on tempo
                val beatMs = 60_000f / avgBpm
                val barsMs = (beatMs * (if (avgBpm >= 112f) 16f else 8f)).roundToInt()
                    .coerceIn(MIN_FADE_MS, MAX_FADE_MS)
                return AutomixTransitionPlan(
                    crossfadeMs = barsMs,
                    djFilter = true,
                    tempoBpm = avgBpm,
                    reason = "Сведение по темпу (~${avgBpm.roundToInt()} BPM)",
                )
            }
            // Larger tempo jump: shorter smooth overlap without harsh beat clash
            val shortMs = (outTailSec?.times(1000f)?.roundToInt() ?: 4_200)
                .coerceIn(MIN_FADE_MS, 5_500)
            return AutomixTransitionPlan(
                crossfadeMs = shortMs,
                djFilter = true,
                tempoBpm = validOutBpm,
                reason = "Плавный переход (разный темп)",
            )
        }

        if (outTailSec != null || inHeadSec != null) {
            val combinedSec = maxOf(outTailSec ?: 0f, inHeadSec ?: 0f)
            val ms = (combinedSec * 1000f).roundToInt().coerceIn(MIN_FADE_MS, MAX_FADE_MS)
            return AutomixTransitionPlan(
                crossfadeMs = ms,
                djFilter = true,
                tempoBpm = validOutBpm ?: validInBpm,
                reason = "Естественное наложение аутро/интро",
            )
        }

        return AutomixTransitionPlan(
            crossfadeMs = DEFAULT_FADE_MS,
            djFilter = true,
            tempoBpm = validOutBpm ?: validInBpm,
            reason = "Авто-кроссфейд по умолчанию",
        )
    }
}
