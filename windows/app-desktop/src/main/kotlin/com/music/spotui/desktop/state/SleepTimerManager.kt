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

package com.music.spotui.desktop.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class SleepTimerMode {
    OFF,
    COUNTDOWN,
    END_OF_TRACK,
}

data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.OFF,
    val remainingSec: Int = 0,
    val totalSec: Int = 0,
    val fadingOut: Boolean = false,
) {
    val isActive: Boolean get() = mode != SleepTimerMode.OFF

    fun formatBadge(): String = when (mode) {
        SleepTimerMode.OFF -> ""
        SleepTimerMode.END_OF_TRACK -> "Конец"
        SleepTimerMode.COUNTDOWN -> {
            val m = remainingSec / 60
            val s = remainingSec % 60
            if (m >= 60) "%d:%02d".format(m / 60, m % 60) else "%d:%02d".format(m, s)
        }
    }
}

/**
 * Desktop sleep timer with smooth 8-second fade-out ramp before pausing playback,
 * plus an "End of current track" mode.
 */
class SleepTimerManager(
    private val scope: CoroutineScope,
    private val onFadeMultiplier: (Float) -> Unit,
    private val onTriggerPause: () -> Unit,
    private val onToast: (String) -> Unit = {},
) {
    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var timerJob: Job? = null

    fun startMinutes(minutes: Int) {
        val safeSec = (minutes * 60).coerceAtLeast(10)
        timerJob?.cancel()
        onFadeMultiplier(1.0f)
        _state.value = SleepTimerState(
            mode = SleepTimerMode.COUNTDOWN,
            remainingSec = safeSec,
            totalSec = safeSec,
            fadingOut = false,
        )
        onToast("Таймер сна установлен на $minutes мин")
        timerJob = scope.launch {
            var remaining = safeSec
            while (isActive && remaining > 0) {
                delay(1_000L)
                remaining--
                val fading = remaining in 1..FADE_WINDOW_SEC
                if (fading) {
                    val frac = (remaining.toFloat() / FADE_WINDOW_SEC.toFloat()).coerceIn(0f, 1f)
                    onFadeMultiplier(frac * frac)
                }
                _state.value = SleepTimerState(
                    mode = SleepTimerMode.COUNTDOWN,
                    remainingSec = remaining,
                    totalSec = safeSec,
                    fadingOut = fading,
                )
            }
            if (isActive && remaining <= 0) {
                onTriggerPause()
                delay(150L)
                onFadeMultiplier(1.0f)
                _state.value = SleepTimerState()
                onToast("Таймер сна: воспроизведение остановлено")
            }
        }
    }

    fun startEndOfTrack() {
        timerJob?.cancel()
        onFadeMultiplier(1.0f)
        _state.value = SleepTimerState(mode = SleepTimerMode.END_OF_TRACK)
        onToast("Таймер сна: пауза в конце текущего трека")
    }

    fun consumeEndOfTrackIfArmed(): Boolean {
        val cur = _state.value
        if (cur.mode != SleepTimerMode.END_OF_TRACK) return false
        timerJob?.cancel()
        onFadeMultiplier(1.0f)
        _state.value = SleepTimerState()
        return true
    }

    fun cancel(silent: Boolean = false) {
        val wasActive = _state.value.isActive
        timerJob?.cancel()
        timerJob = null
        onFadeMultiplier(1.0f)
        _state.value = SleepTimerState()
        if (wasActive && !silent) {
            onToast("Таймер сна отменён")
        }
    }

    companion object {
        private const val FADE_WINDOW_SEC = 8
    }
}
