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

package com.music.spotui.desktop.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class PlaybackStatus {
    IDLE,
    BUFFERING,
    PLAYING,
    PAUSED,
    ENDED,
    ERROR,
}

@Serializable
enum class RepeatMode {
    OFF,
    CONTEXT,
    TRACK;

    fun next(): RepeatMode = when (this) {
        OFF -> CONTEXT
        CONTEXT -> TRACK
        TRACK -> OFF
    }
}

data class QueueEntry(
    val uid: String,
    val track: Track,
    val isManual: Boolean = false,
)

data class QueueState(
    val items: List<QueueEntry> = emptyList(),
    val currentIndex: Int = -1,
    val manualUpNext: List<QueueEntry> = emptyList(),
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
) {
    val currentEntry: QueueEntry?
        get() = items.getOrNull(currentIndex)

    val currentTrack: Track?
        get() = currentEntry?.track

    val upNext: List<QueueEntry>
        get() = buildList {
            addAll(manualUpNext)
            if (currentIndex in items.indices && currentIndex + 1 < items.size) {
                addAll(items.subList(currentIndex + 1, items.size))
            }
        }
}

data class PlaybackSnapshot(
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val currentTrack: Track? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1.0f,
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val isCrossfading: Boolean = false,
    val crossfadeProgress: Float = 0f,
    val standbyReadyTrackId: String? = null,
    val measuredLufs: Float = Float.NaN,
    val activeSourceLabel: String = "",
    val errorMessage: String? = null,
) {
    val isPlaying: Boolean get() = status == PlaybackStatus.PLAYING
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Snapshot of the playback queue and position persisted across desktop restarts.
 */
@Serializable
data class PersistedPlaybackSession(
    val items: List<Track> = emptyList(),
    val manualUpNext: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val positionMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
)
