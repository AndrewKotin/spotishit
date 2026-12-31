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
enum class TrackSourceType {
    LOCAL,
    STREAM,
    CACHED,
}

@Serializable
enum class AudioQualityTier(val wireValue: String, val label: String) {
    LOW_128("128", "Normal (128 kbps)"),
    HIGH_320("320", "High (320 kbps)"),
    LOSSLESS("lossless", "Lossless (16-bit FLAC)"),
    HIRES("hires", "Hi-Res Lossless (24-bit)"),
}

/**
 * Canonical desktop track entity, mirroring the metadata richness of Spotishit Android's
 * SongsModel and TrackDescriptor while supporting local files and extension streams.
 */
@Serializable
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val albumArtist: String = "",
    val durationMs: Long = 0L,
    val sourceUri: String,
    val sourceType: TrackSourceType = TrackSourceType.LOCAL,
    val artworkPath: String? = null,
    val artworkUrl: String? = null,
    val spotifyTrackId: String? = null,
    val spotifyArtistId: String? = null,
    val spotifyAlbumId: String? = null,
    val releaseDate: String? = null,
    val isrc: String? = null,
    val trackNumber: Int = 0,
    val discNumber: Int = 1,
    val year: Int = 0,
    val codec: String = "",
    val bitrateKbps: Int = 0,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val lossless: Boolean = false,
    val liked: Boolean = false,
    val playCount: Int = 0,
    val addedAtMs: Long = System.currentTimeMillis(),
    val providerId: String? = null,
    val providerLabel: String? = null,
) {
    val displayArtist: String get() = artist.ifBlank { "Unknown Artist" }
    val displayAlbum: String get() = album.ifBlank { "Unknown Album" }

    val qualityBadge: String
        get() = buildString {
            if (lossless && bitDepth >= 24 && sampleRateHz > 48_000) {
                append("Hi-Res ${bitDepth}-bit/${sampleRateHz / 1000.0} kHz")
            } else if (lossless) {
                append("Lossless")
                if (codec.isNotBlank()) append(" · ${codec.uppercase()}")
            } else if (bitrateKbps > 0) {
                if (codec.isNotBlank()) append("${codec.uppercase()} · ")
                append("$bitrateKbps kbps")
            } else if (codec.isNotBlank()) {
                append(codec.uppercase())
            }
        }
}

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val description: String = "",
    val coverPath: String? = null,
    val trackIds: List<String> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class ListeningHistoryEntry(
    val id: Long = 0L,
    val trackId: String,
    val playedAtMs: Long = System.currentTimeMillis(),
    val playedDurationMs: Long = 0L,
)
