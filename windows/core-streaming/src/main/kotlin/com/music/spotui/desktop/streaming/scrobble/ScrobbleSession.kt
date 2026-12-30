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

package com.music.spotui.desktop.streaming.scrobble

import kotlinx.serialization.Serializable
import kotlin.math.min

/** Track payload sent to Last.fm / ListenBrainz and recorded into listening stats. */
@Serializable
data class ScrobbleTrack(
    val artist: String,
    val title: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val spotifyId: String = "",
    val startedAt: Long = 0L,
) {
    val usable: Boolean
        get() = artist.isNotBlank() && title.isNotBlank() && !artist.equals(UNKNOWN_ARTIST, ignoreCase = true)

    companion object {
        const val UNKNOWN_ARTIST = "Unknown Artist"
    }
}

/**
 * Decides when a track begins playing and when it has played long enough to count as a listen.
 * Follows the canonical Last.fm & ListenBrainz rule: tracks > 30 s qualify once half their
 * duration or 4 minutes of real wall-clock playback has elapsed (pauses & forward seeks don't count).
 */
class ScrobbleSession {

    sealed class Event {
        abstract val track: ScrobbleTrack
        data class NowPlaying(override val track: ScrobbleTrack) : Event()
        data class Listen(override val track: ScrobbleTrack) : Event()
    }

    private var currentKey: String? = null
    private var currentTrack: ScrobbleTrack? = null
    private var lastSampleAtMs: Long = 0L
    private var lastPositionMs: Long = 0L
    private var playedMs: Long = 0L
    private var counted: Boolean = false
    private var paused: Boolean = false

    val accumulatedPlayedMs: Long get() = playedMs

    fun onSample(
        key: String,
        describe: () -> ScrobbleTrack?,
        positionMs: Long,
        durationMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): List<Event> {
        val replay = key == currentKey &&
            positionMs + REPLAY_JUMP_MS < lastPositionMs &&
            positionMs < REPLAY_START_MS &&
            (counted || playedMs >= MIN_TRACK_MS)

        if (key != currentKey || replay) {
            val described = describe() ?: return emptyList<Event>().also { reset(null) }
            val started = described.copy(
                durationMs = if (durationMs > 0L) durationMs else described.durationMs,
                startedAt = (nowMs - positionMs.coerceAtLeast(0L)) / 1000L,
            )
            reset(key)
            currentTrack = started
            lastSampleAtMs = nowMs
            lastPositionMs = positionMs
            return if (started.usable) listOf(Event.NowPlaying(started)) else emptyList()
        }

        val track = currentTrack ?: return emptyList()
        val events = ArrayList<Event>(1)
        if (paused) {
            paused = false
            if (track.usable && !counted) events += Event.NowPlaying(track)
        } else {
            playedMs += (nowMs - lastSampleAtMs).coerceIn(0L, MAX_STEP_MS)
        }

        lastSampleAtMs = nowMs
        lastPositionMs = positionMs
        if (durationMs > 0L && track.durationMs != durationMs) {
            currentTrack = track.copy(durationMs = durationMs)
        }

        val active = currentTrack ?: track
        if (!counted && active.usable && qualifies(active.durationMs, playedMs)) {
            counted = true
            events += Event.Listen(active)
        }
        return events
    }

    fun onStopped() {
        paused = true
    }

    private fun reset(newKey: String?) {
        currentKey = newKey
        currentTrack = null
        playedMs = 0L
        counted = false
        paused = false
        lastPositionMs = 0L
    }

    companion object {
        const val MIN_TRACK_MS = 30_000L
        const val MAX_THRESHOLD_MS = 4 * 60_000L
        const val MAX_STEP_MS = 8_000L
        private const val REPLAY_JUMP_MS = 10_000L
        private const val REPLAY_START_MS = 15_000L

        fun threshold(lengthMs: Long): Long? = when {
            lengthMs <= 0L -> MAX_THRESHOLD_MS
            lengthMs <= MIN_TRACK_MS -> null
            else -> min(lengthMs / 2L, MAX_THRESHOLD_MS)
        }

        fun qualifies(lengthMs: Long, playedMs: Long): Boolean {
            val needed = threshold(lengthMs) ?: return false
            return playedMs >= needed
        }
    }
}
