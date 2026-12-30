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

package com.music.spotui.desktop.domain.ports

import com.music.spotui.desktop.domain.model.AppSettings
import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.ListeningHistoryEntry
import com.music.spotui.desktop.domain.model.ListeningStatsSummary
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.Playlist
import com.music.spotui.desktop.domain.model.Track
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

interface LibraryRepository {
    val tracks: StateFlow<List<Track>>
    val playlists: StateFlow<List<Playlist>>

    suspend fun upsertTracks(tracks: List<Track>)
    suspend fun getTrack(id: String): Track?
    suspend fun searchTracks(query: String): List<Track>
    suspend fun setLiked(trackId: String, liked: Boolean)
    suspend fun incrementPlayCount(trackId: String, playedDurationMs: Long)
    suspend fun recordPlayEvent(track: Track, playedDurationMs: Long, playedAtMs: Long = System.currentTimeMillis())
    suspend fun getRecentHistory(limit: Int = 50): List<ListeningHistoryEntry>
    suspend fun getListeningStats(sinceMs: Long = 0L, limit: Int = 20): ListeningStatsSummary

    suspend fun createPlaylist(name: String, description: String = ""): Playlist
    suspend fun renamePlaylist(id: String, name: String)
    suspend fun deletePlaylist(id: String)
    suspend fun addTrackToPlaylist(playlistId: String, trackId: String)
    suspend fun removeTrackFromPlaylist(playlistId: String, trackId: String)

    suspend fun getMeasuredLoudness(trackId: String): Float?
    suspend fun getAlbumLoudness(album: String): Float?
    suspend fun saveMeasuredLoudness(trackId: String, album: String, lufs: Float)
}

interface SettingsRepository {
    val settings: StateFlow<AppSettings>
    suspend fun update(transform: (AppSettings) -> AppSettings)
    suspend fun exportBackup(targetFile: File)
    suspend fun importBackup(sourceFile: File)
}

interface LyricsResolver {
    suspend fun resolveLyrics(track: Track, forceRefresh: Boolean = false): LyricsDocument?
}

data class ResolvedStream(
    val uri: String,
    val headers: Map<String, String> = emptyMap(),
    val providerId: String,
    val providerLabel: String,
    val mimeType: String? = null,
    val bitrateKbps: Int = 0,
    val lossless: Boolean = false,
)

interface StreamResolver {
    suspend fun resolveStream(track: Track, quality: AudioQualityTier): ResolvedStream?
}

data class CacheStats(
    val entryCount: Int,
    val usedBytes: Long,
    val limitBytes: Long,
)

interface SmartCachePort {
    fun getCachedFile(key: String): File?
    suspend fun putFromStream(key: String, url: String, headers: Map<String, String> = emptyMap()): File?
    suspend fun prefetch(track: Track, url: String, headers: Map<String, String> = emptyMap())
    fun stats(): CacheStats
    fun clear()
    fun updateLimitMb(limitMb: Int)
}

interface ExtensionLyricsProvider {
    suspend fun fetchLyrics(track: Track): Pair<String, String>? // (rawContent, providerName)
}
