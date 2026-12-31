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

package com.music.spotui.desktop.domain.queue

import com.music.spotui.desktop.domain.model.PersistedPlaybackSession
import com.music.spotui.desktop.domain.model.QueueEntry
import com.music.spotui.desktop.domain.model.QueueState
import com.music.spotui.desktop.domain.model.RepeatMode
import com.music.spotui.desktop.domain.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.random.Random

/**
 * Pure domain queue controller supporting:
 * - Manual "Play Next" & "Add to Queue" lanes prioritized ahead of the context queue
 * - Smart Shuffle with artist spacing (mirrors Spotishit's anti-clustering shuffle)
 * - Repeat OFF / CONTEXT / TRACK
 * - Deterministic peekNext() for gapless/crossfade standby preloading
 */
class QueueController(
    private val random: Random = Random.Default,
) {
    private val lock = Any()
    private var unshuffledItems: List<QueueEntry> = emptyList()
    private val _state = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = _state.asStateFlow()

    fun setQueue(tracks: List<Track>, startIndex: Int = 0): Track? = synchronized(lock) {
        if (tracks.isEmpty()) {
            unshuffledItems = emptyList()
            _state.value = _state.value.copy(items = emptyList(), currentIndex = -1, manualUpNext = emptyList())
            return null
        }
        val entries = tracks.map { QueueEntry(uid = newUid(), track = it) }
        val safeIndex = startIndex.coerceIn(0, entries.lastIndex)
        unshuffledItems = entries

        val current = _state.value
        val activeItems = if (current.shuffleEnabled) {
            smartShuffle(entries, pinnedFirst = entries[safeIndex])
        } else {
            entries
        }
        val activeIndex = if (current.shuffleEnabled) 0 else safeIndex

        _state.value = current.copy(
            items = activeItems,
            currentIndex = activeIndex,
            manualUpNext = emptyList(),
        )
        activeItems[activeIndex].track
    }

    fun playNext(track: Track) = synchronized(lock) {
        val entry = QueueEntry(uid = newUid(), track = track, isManual = true)
        val cur = _state.value
        if (cur.items.isEmpty()) {
            unshuffledItems = listOf(entry.copy(isManual = false))
            _state.value = cur.copy(items = unshuffledItems, currentIndex = 0)
        } else {
            _state.value = cur.copy(manualUpNext = listOf(entry) + cur.manualUpNext)
        }
    }

    fun addToQueue(track: Track) = synchronized(lock) {
        val entry = QueueEntry(uid = newUid(), track = track, isManual = true)
        val cur = _state.value
        if (cur.items.isEmpty()) {
            unshuffledItems = listOf(entry.copy(isManual = false))
            _state.value = cur.copy(items = unshuffledItems, currentIndex = 0)
        } else {
            _state.value = cur.copy(manualUpNext = cur.manualUpNext + entry)
        }
    }

    /**
     * Appends non-duplicate tracks to the tail of the active context queue without
     * disturbing [currentIndex] or [manualUpNext]. Used for infinite «Моя волна» replenishment.
     */
    fun appendToContextQueue(tracks: List<Track>): Int = synchronized(lock) {
        if (tracks.isEmpty()) return 0
        val cur = _state.value
        val existingIds = cur.items.mapTo(HashSet()) { it.track.id }
        val toAdd = tracks.filter { existingIds.add(it.id) }.map { QueueEntry(uid = newUid(), track = it) }
        if (toAdd.isEmpty()) return 0
        unshuffledItems = unshuffledItems + toAdd
        _state.value = cur.copy(items = cur.items + toAdd)
        toAdd.size
    }

    fun jumpTo(index: Int): Track? = synchronized(lock) {
        val cur = _state.value
        if (index !in cur.items.indices) return null
        _state.value = cur.copy(currentIndex = index)
        cur.items[index].track
    }

    /**
     * Peeks at the next track without mutating state.
     * Used by the DualDeckAudioEngine to preload standby decoders for gapless/crossfade.
     */
    fun peekNext(manualSkip: Boolean = false): Track? = synchronized(lock) {
        val cur = _state.value
        if (cur.items.isEmpty()) return null
        if (!manualSkip && cur.repeatMode == RepeatMode.TRACK) {
            return cur.currentTrack
        }
        if (cur.manualUpNext.isNotEmpty()) {
            return cur.manualUpNext.first().track
        }
        val nextIndex = cur.currentIndex + 1
        return when {
            nextIndex in cur.items.indices -> cur.items[nextIndex].track
            cur.repeatMode == RepeatMode.CONTEXT && cur.items.isNotEmpty() -> cur.items.first().track
            else -> null
        }
    }

    /** Advances to the next track and returns it, or null if the queue ended. */
    fun advanceNext(manualSkip: Boolean = false): Track? = synchronized(lock) {
        val cur = _state.value
        if (cur.items.isEmpty()) return null

        if (!manualSkip && cur.repeatMode == RepeatMode.TRACK) {
            return cur.currentTrack
        }

        if (cur.manualUpNext.isNotEmpty()) {
            val promoted = cur.manualUpNext.first().copy(isManual = false)
            val remainingManual = cur.manualUpNext.drop(1)
            val insertAt = (cur.currentIndex + 1).coerceIn(0, cur.items.size)
            val updatedItems = cur.items.toMutableList().apply { add(insertAt, promoted) }
            _state.value = cur.copy(
                items = updatedItems,
                currentIndex = insertAt,
                manualUpNext = remainingManual,
            )
            return promoted.track
        }

        val nextIndex = cur.currentIndex + 1
        return when {
            nextIndex in cur.items.indices -> {
                _state.value = cur.copy(currentIndex = nextIndex)
                cur.items[nextIndex].track
            }
            cur.repeatMode == RepeatMode.CONTEXT -> {
                _state.value = cur.copy(currentIndex = 0)
                cur.items.first().track
            }
            else -> null
        }
    }

    /** Moves to the previous track (or wraps if RepeatMode.CONTEXT). */
    fun stepPrevious(): Track? = synchronized(lock) {
        val cur = _state.value
        if (cur.items.isEmpty()) return null
        val prevIndex = cur.currentIndex - 1
        return when {
            prevIndex in cur.items.indices -> {
                _state.value = cur.copy(currentIndex = prevIndex)
                cur.items[prevIndex].track
            }
            cur.repeatMode == RepeatMode.CONTEXT -> {
                val last = cur.items.lastIndex
                _state.value = cur.copy(currentIndex = last)
                cur.items[last].track
            }
            else -> cur.currentTrack
        }
    }

    fun toggleShuffle(): Boolean = synchronized(lock) {
        setShuffle(!_state.value.shuffleEnabled)
    }

    fun setShuffle(enabled: Boolean): Boolean = synchronized(lock) {
        val cur = _state.value
        if (cur.shuffleEnabled == enabled) return enabled
        val activeEntry = cur.currentEntry

        if (cur.items.isEmpty()) {
            _state.value = cur.copy(shuffleEnabled = enabled)
            return enabled
        }

        if (enabled) {
            val shuffled = smartShuffle(unshuffledItems.ifEmpty { cur.items }, pinnedFirst = activeEntry)
            _state.value = cur.copy(
                items = shuffled,
                currentIndex = if (activeEntry != null) 0 else cur.currentIndex,
                shuffleEnabled = true,
            )
        } else {
            val restored = unshuffledItems.ifEmpty { cur.items }
            val restoredIndex = activeEntry?.let { e -> restored.indexOfFirst { it.uid == e.uid } }
                ?.takeIf { it >= 0 } ?: 0
            _state.value = cur.copy(
                items = restored,
                currentIndex = restoredIndex,
                shuffleEnabled = false,
            )
        }
        enabled
    }

    fun cycleRepeatMode(): RepeatMode = synchronized(lock) {
        val next = _state.value.repeatMode.next()
        _state.value = _state.value.copy(repeatMode = next)
        next
    }

    fun setRepeatMode(mode: RepeatMode) = synchronized(lock) {
        _state.value = _state.value.copy(repeatMode = mode)
    }

    fun moveItem(fromIndex: Int, toIndex: Int) = synchronized(lock) {
        val cur = _state.value
        if (fromIndex !in cur.items.indices || toIndex !in cur.items.indices || fromIndex == toIndex) return
        val mutable = cur.items.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        val newCurrent = when (cur.currentIndex) {
            fromIndex -> toIndex
            in (fromIndex + 1)..toIndex -> cur.currentIndex - 1
            in toIndex until fromIndex -> cur.currentIndex + 1
            else -> cur.currentIndex
        }
        _state.value = cur.copy(items = mutable, currentIndex = newCurrent)
    }

    fun removeManualAt(index: Int) = synchronized(lock) {
        val cur = _state.value
        if (index !in cur.manualUpNext.indices) return
        _state.value = cur.copy(manualUpNext = cur.manualUpNext.filterIndexed { i, _ -> i != index })
    }

    fun removeItemAt(index: Int) = synchronized(lock) {
        val cur = _state.value
        if (index !in cur.items.indices) return
        val mutable = cur.items.toMutableList().apply { removeAt(index) }
        val newCurrent = when {
            mutable.isEmpty() -> -1
            index < cur.currentIndex -> cur.currentIndex - 1
            index == cur.currentIndex -> cur.currentIndex.coerceAtMost(mutable.lastIndex)
            else -> cur.currentIndex
        }
        _state.value = cur.copy(items = mutable, currentIndex = newCurrent)
    }

    fun clearManualQueue() = synchronized(lock) {
        _state.value = _state.value.copy(manualUpNext = emptyList())
    }

    /**
     * Exports up to 300 queue items centered around [currentIndex] together with [positionMs]
     * for lightweight persistence across restarts.
     */
    fun exportSession(positionMs: Long): PersistedPlaybackSession = synchronized(lock) {
        val cur = _state.value
        val maxItems = 300
        val (sliced, adjustedIndex) = if (cur.items.size <= maxItems) {
            cur.items to cur.currentIndex
        } else {
            val anchor = cur.currentIndex.coerceIn(0, cur.items.lastIndex)
            val start = (anchor - maxItems / 2).coerceIn(0, cur.items.size - maxItems)
            cur.items.subList(start, start + maxItems) to (anchor - start)
        }
        PersistedPlaybackSession(
            items = sliced.map { it.track },
            manualUpNext = cur.manualUpNext.map { it.track },
            currentIndex = adjustedIndex,
            positionMs = positionMs.coerceAtLeast(0L),
            shuffleEnabled = cur.shuffleEnabled,
            repeatMode = cur.repeatMode,
        )
    }

    /** Restores a previously exported session and returns its active track (if any). */
    fun restoreSession(session: PersistedPlaybackSession): Track? = synchronized(lock) {
        val entries = session.items.map { QueueEntry(uid = newUid(), track = it) }
        val manual = session.manualUpNext.map { QueueEntry(uid = newUid(), track = it, isManual = true) }
        val idx = if (entries.isEmpty()) -1 else session.currentIndex.coerceIn(0, entries.lastIndex)
        unshuffledItems = entries
        _state.value = QueueState(
            items = entries,
            currentIndex = idx,
            manualUpNext = manual,
            shuffleEnabled = session.shuffleEnabled,
            repeatMode = session.repeatMode,
        )
        entries.getOrNull(idx)?.track
    }

    /**
     * Artist-spaced smart shuffle: groups remaining tracks by artist and always prefers an
     * artist (different from the previous track's artist) with the highest remaining count,
     * breaking ties randomly. This guarantees maximum spacing without clustering at the tail.
     */
    private fun smartShuffle(entries: List<QueueEntry>, pinnedFirst: QueueEntry?): List<QueueEntry> {
        val buckets = entries
            .filter { it.uid != pinnedFirst?.uid }
            .shuffled(random)
            .groupBy { it.track.artist.lowercase().trim() }
            .mapValues { (_, list) -> ArrayDeque(list) }
            .toMutableMap()

        val result = ArrayList<QueueEntry>(entries.size)
        if (pinnedFirst != null) result.add(pinnedFirst)

        while (buckets.isNotEmpty()) {
            val lastArtist = result.lastOrNull()?.track?.artist?.lowercase()?.trim()
            val candidates = buckets.entries.filter { it.key != lastArtist }.ifEmpty { buckets.entries.toList() }
            val maxSize = candidates.maxOf { it.value.size }
            val topBuckets = candidates.filter { it.value.size == maxSize }
            val chosen = topBuckets[random.nextInt(topBuckets.size)]
            result.add(chosen.value.removeFirst())
            if (chosen.value.isEmpty()) buckets.remove(chosen.key)
        }
        return result
    }

    private fun newUid(): String = UUID.randomUUID().toString()
}
