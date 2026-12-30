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
data class TopTrackStat(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkPath: String? = null,
    val artworkUrl: String? = null,
    val spotifyTrackId: String? = null,
    val spotifyArtistId: String? = null,
    val playCount: Int,
    val totalPlayedMs: Long,
)

@Serializable
data class TopArtistStat(
    val artist: String,
    val spotifyArtistId: String? = null,
    val artworkUrl: String? = null,
    val playCount: Int,
    val totalPlayedMs: Long,
    val uniqueTracks: Int,
)

@Serializable
data class RecentPlayStat(
    val id: Long,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkPath: String? = null,
    val artworkUrl: String? = null,
    val spotifyTrackId: String? = null,
    val spotifyArtistId: String? = null,
    val playedAtMs: Long,
    val playedDurationMs: Long,
)

@Serializable
data class ListeningStatsSummary(
    val totalPlays: Int = 0,
    val totalListeningMs: Long = 0L,
    val uniqueTracks: Int = 0,
    val uniqueArtists: Int = 0,
    val topTracks: List<TopTrackStat> = emptyList(),
    val topArtists: List<TopArtistStat> = emptyList(),
    val recentPlays: List<RecentPlayStat> = emptyList(),
)
