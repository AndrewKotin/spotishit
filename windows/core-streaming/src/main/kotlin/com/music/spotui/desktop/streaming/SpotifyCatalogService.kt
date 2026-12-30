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

package com.music.spotui.desktop.streaming

import com.metrolist.spotify.Spotify
import com.metrolist.spotify.SpotifyArtistOverview
import com.metrolist.spotify.models.SpotifyAlbum
import com.metrolist.spotify.models.SpotifyArtist
import com.metrolist.spotify.models.SpotifyHomeFeed
import com.metrolist.spotify.models.SpotifyImage
import com.metrolist.spotify.models.SpotifyPlaylist
import com.metrolist.spotify.models.SpotifySearchResult
import com.metrolist.spotify.models.SpotifyTrack
import com.music.spotui.desktop.domain.model.LyricLine
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.LyricsSyncType
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Desktop facade over Spotishit's pure-JVM [Spotify] catalog client.
 * Handles automatic token refresh and retries once on HTTP 401.
 */
class SpotifyCatalogService(
    private val session: SpotifySessionManager,
) {
    private suspend fun <T> withCatalogToken(block: suspend () -> Result<T>): Result<T> {
        session.ensureCatalogToken(forceRefresh = false)
        val first = block()
        val err = first.exceptionOrNull()
        if (err is Spotify.SpotifyException && err.statusCode == 401) {
            if (session.ensureCatalogToken(forceRefresh = true)) {
                return block()
            }
        }
        return first
    }

    private suspend fun <T> withAccountToken(block: suspend () -> Result<T>): Result<T> {
        if (!session.ensureAccountToken(forceRefresh = false)) {
            return Result.failure(Spotify.SpotifyException(401, "Sign in to Spotify to access your library."))
        }
        val first = block()
        val err = first.exceptionOrNull()
        if (err is Spotify.SpotifyException && err.statusCode == 401) {
            if (session.ensureAccountToken(forceRefresh = true)) {
                return block()
            }
        }
        return first
    }

    suspend fun getHomeFeed(facet: String = ""): Result<SpotifyHomeFeed> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.home(sectionItemsLimit = 14, facet = facet) }
    }

    suspend fun search(query: String, limit: Int = 25): Result<SpotifySearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(SpotifySearchResult())
        withCatalogToken { Spotify.search(query = trimmed, limit = limit) }
    }

    suspend fun getMyPlaylists(): Result<List<SpotifyPlaylist>> = withContext(Dispatchers.IO) {
        withAccountToken {
            val all = mutableListOf<SpotifyPlaylist>()
            var offset = 0
            while (offset < 200) {
                val page = Spotify.myPlaylists(limit = 50, offset = offset).getOrElse { return@withAccountToken Result.failure(it) }
                all += page.items
                val consumed = page.consumedCount.takeIf { it > 0 } ?: page.items.size
                if (consumed == 0 || offset + consumed >= page.total) break
                offset += consumed
            }
            Result.success(all)
        }
    }

    data class PagedTracks(
        val tracks: List<Track>,
        val total: Int,
        val nextOffset: Int,
        val hasMore: Boolean,
    )

    data class SpotifyPlaylistDetails(
        val playlist: SpotifyPlaylist,
        val tracks: List<Track>,
        /** Maps desktop Track.id ("spotify:<id>") -> playlist-scoped item UID for removals. */
        val itemUids: Map<String, String>,
    )

    suspend fun getLikedSongs(limit: Int = 50, offset: Int = 0): Result<List<Track>> =
        getLikedSongsPage(limit, offset).map { it.tracks }

    suspend fun getLikedSongsPage(limit: Int = 50, offset: Int = 0): Result<PagedTracks> = withContext(Dispatchers.IO) {
        withAccountToken {
            Spotify.likedSongs(limit = limit, offset = offset).map { page ->
                val tracks = page.items.mapNotNull { saved ->
                    val t = saved.track
                    if (t.id.isBlank()) null else t.toDesktopTrack(liked = true)
                }
                val consumed = page.consumedCount.takeIf { it > 0 } ?: page.items.size
                val nextOff = offset + consumed
                PagedTracks(
                    tracks = tracks,
                    total = page.total,
                    nextOffset = nextOff,
                    hasMore = consumed > 0 && nextOff < page.total,
                )
            }
        }
    }

    suspend fun getMyAlbums(): Result<List<SpotifyAlbum>> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.myAlbums(limit = 50, offset = 0).map { it.items } }
    }

    suspend fun getMyArtists(): Result<List<SpotifyArtist>> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.myArtists(limit = 50, offset = 0).map { it.items } }
    }

    suspend fun getPlaylistDetails(playlistId: String, maxTracks: Int = 1000): Result<SpotifyPlaylistDetails> =
        withContext(Dispatchers.IO) {
            withCatalogToken {
                val pl = Spotify.playlist(playlistId).getOrElse { return@withCatalogToken Result.failure(it) }
                val tracks = mutableListOf<Track>()
                val uids = LinkedHashMap<String, String>()
                val firstRows = pl.firstRows
                for (row in firstRows) {
                    val t = row.track?.takeIf { it.id.isNotBlank() && it.episodeId == null } ?: continue
                    val dt = t.toDesktopTrack()
                    tracks += dt
                    row.uid?.takeIf { it.isNotBlank() }?.let { uids[dt.id] = it }
                }
                val totalExpected = pl.tracks?.total ?: 0
                var offset = firstRows.size
                val cap = maxTracks.coerceAtLeast(100)
                if (firstRows.isEmpty() || offset < minOf(totalExpected, cap)) {
                    while (offset < cap) {
                        val pageResult = Spotify.playlistTracks(playlistId, limit = 100, offset = offset)
                        val page = pageResult.getOrNull() ?: break
                        for (row in page.items) {
                            val t = row.track?.takeIf { it.id.isNotBlank() && it.episodeId == null } ?: continue
                            val dt = t.toDesktopTrack()
                            tracks += dt
                            row.uid?.takeIf { it.isNotBlank() }?.let { uids[dt.id] = it }
                        }
                        val consumed = page.consumedCount.takeIf { it > 0 } ?: page.items.size
                        if (consumed == 0 || offset + consumed >= page.total) break
                        offset += consumed
                    }
                }
                Result.success(SpotifyPlaylistDetails(pl, tracks.distinctBy { it.id }, uids))
            }
        }

    suspend fun createSpotifyPlaylist(name: String): Result<SpotifyPlaylist> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.createPlaylist(name.trim().ifBlank { "New Playlist" }) }
    }

    suspend fun renameSpotifyPlaylist(playlistId: String, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.editPlaylistAttributes(playlistId, newName = newName.trim()) }
    }

    suspend fun deleteOrUnfollowSpotifyPlaylist(playlistId: String): Result<Unit> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.removePlaylist(playlistId) }
    }

    suspend fun addTrackToSpotifyPlaylist(playlistId: String, spotifyTrackId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            withAccountToken {
                Spotify.addTracksToPlaylist(playlistId, listOf("spotify:track:$spotifyTrackId"))
            }
        }

    suspend fun removeTrackFromSpotifyPlaylist(
        playlistId: String,
        spotifyTrackId: String,
        itemUid: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        withAccountToken {
            Spotify.removeTracksFromPlaylist(
                playlistId,
                listOf(Spotify.PlaylistItemRef(uri = "spotify:track:$spotifyTrackId", uid = itemUid)),
            )
        }
    }

    suspend fun getAlbumDetails(albumId: String): Result<Pair<SpotifyAlbum, List<Track>>> =
        withContext(Dispatchers.IO) {
            withCatalogToken {
                Spotify.album(albumId).map { album ->
                    val cover = album.images.bestUrl()
                    val tracks = album.tracks?.items.orEmpty()
                        .filter { it.id.isNotBlank() }
                        .map { t -> t.toDesktopTrack(albumFallback = album.name, coverFallback = cover) }
                    album to tracks
                }
            }
        }

    suspend fun getArtistOverview(artistId: String): Result<SpotifyArtistOverview> = withContext(Dispatchers.IO) {
        withCatalogToken { Spotify.artistOverview(artistId) }
    }

    suspend fun getTrackRadio(spotifyTrackId: String, limit: Int = 40): Result<List<Track>> =
        withContext(Dispatchers.IO) {
            withCatalogToken {
                Spotify.trackRadio(spotifyTrackId, limit = limit).map { list ->
                    list.filter { it.id.isNotBlank() }.map { it.toDesktopTrack() }
                }
            }
        }

    suspend fun setTrackLiked(spotifyTrackId: String, liked: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        val uri = "spotify:track:$spotifyTrackId"
        withAccountToken {
            if (liked) Spotify.addToLibrary(listOf(uri)) else Spotify.removeFromLibrary(listOf(uri))
        }
    }

    suspend fun fetchSpotifyLyrics(spotifyTrackId: String): LyricsDocument? = withContext(Dispatchers.IO) {
        if (!session.isSignedIn || spotifyTrackId.isBlank()) return@withContext null
        val lyrics = withAccountToken { Spotify.lyrics(spotifyTrackId) }.getOrNull() ?: return@withContext null
        if (lyrics.lines.isEmpty()) return@withContext null
        val mapped = lyrics.lines.mapIndexed { idx, line ->
            val nextStart = lyrics.lines.getOrNull(idx + 1)?.startMs
            val sungUntil = if (lyrics.synced && nextStart != null && nextStart > line.startMs) nextStart else null
            LyricLine(
                timeMs = if (lyrics.synced) line.startMs else 0L,
                text = line.words.trim(),
                sungUntilMs = sungUntil,
            )
        }
        LyricsDocument(
            trackId = "spotify:$spotifyTrackId",
            sourceLabel = "Spotify",
            syncType = if (lyrics.synced) LyricsSyncType.LINE else LyricsSyncType.PLAIN,
            lines = mapped,
        )
    }

    companion object {
        fun List<SpotifyImage>.bestUrl(): String? =
            maxByOrNull { (it.width ?: 0) * (it.height ?: 0) }?.url?.takeIf { it.isNotBlank() }

        fun SpotifyTrack.toDesktopTrack(
            albumFallback: String = "",
            coverFallback: String? = null,
            liked: Boolean = false,
        ): Track {
            val cover = album?.images?.bestUrl() ?: coverFallback
            return Track(
                id = "spotify:$id",
                title = name.ifBlank { "Untitled Track" },
                artist = artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" },
                album = album?.name?.ifBlank { albumFallback } ?: albumFallback,
                durationMs = durationMs.toLong().coerceAtLeast(0L),
                sourceUri = uri ?: "spotify:track:$id",
                sourceType = TrackSourceType.STREAM,
                artworkUrl = cover,
                spotifyTrackId = id,
                spotifyArtistId = artists.firstOrNull()?.id?.takeIf { it.isNotBlank() },
                isrc = isrc,
                trackNumber = trackNumber ?: 0,
                discNumber = discNumber ?: 1,
                liked = liked,
                providerId = "spotify",
                providerLabel = "Spotify",
            )
        }
    }
}
