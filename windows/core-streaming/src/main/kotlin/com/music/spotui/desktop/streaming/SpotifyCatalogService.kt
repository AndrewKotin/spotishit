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
import com.metrolist.spotify.models.SpotifyAudioAnalysis
import com.metrolist.spotify.models.SpotifyEpisodeDetails
import com.metrolist.spotify.models.SpotifyHomeFeed
import com.metrolist.spotify.models.SpotifyHomeFeedItem
import com.metrolist.spotify.models.SpotifyImage
import com.metrolist.spotify.models.SpotifyPlaylist
import com.metrolist.spotify.models.SpotifySearchResult
import com.metrolist.spotify.models.SpotifyShowDetails
import com.metrolist.spotify.models.SpotifyTrack
import com.music.spotui.desktop.domain.model.LyricLine
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.LyricsSyncType
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe bounded LRU cache with per-entry TTL expiration.
 */
internal class TtlLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMs: Long,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class Entry<V>(val value: V, val expiresAtMs: Long)

    private val map = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(key: K): V? {
        val entry = map[key] ?: return null
        if (clockMs() >= entry.expiresAtMs) {
            map.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V) {
        map[key] = Entry(value, clockMs() + ttlMs)
    }

    @Synchronized
    fun remove(key: K) {
        map.remove(key)
    }

    @Synchronized
    fun clear() {
        map.clear()
    }
}

/**
 * Desktop facade over Spotishit's pure-JVM [Spotify] catalog client.
 * Adds automatic token refresh with HTTP 401 retry, TTL LRU caching, in-flight request
 * coalescing, instant frame-0 cache peeking, and mutation invalidation.
 */
class SpotifyCatalogService(
    private val session: SpotifySessionManager,
) {
    private val homeFeedCache = TtlLruCache<String, SpotifyHomeFeed>(maxEntries = 12, ttlMs = 5L * 60_000L)
    private val playlistCache = TtlLruCache<String, SpotifyPlaylistDetails>(maxEntries = 48, ttlMs = 10L * 60_000L)
    private val albumCache = TtlLruCache<String, Pair<SpotifyAlbum, List<Track>>>(maxEntries = 64, ttlMs = 15L * 60_000L)
    private val artistCache = TtlLruCache<String, SpotifyArtistOverview>(maxEntries = 64, ttlMs = 15L * 60_000L)
    private val searchCache = TtlLruCache<String, SpotifySearchResult>(maxEntries = 48, ttlMs = 3L * 60_000L)
    private val radioCache = TtlLruCache<String, List<Track>>(maxEntries = 24, ttlMs = 10L * 60_000L)
    private val newReleasesCache = TtlLruCache<String, List<SpotifyAlbum>>(maxEntries = 4, ttlMs = 10L * 60_000L)
    private val audioAnalysisCache = TtlLruCache<String, SpotifyAudioAnalysis>(maxEntries = 64, ttlMs = 30L * 60_000L)
    private val inflight = ConcurrentHashMap<String, CompletableDeferred<Result<Any?>>>()

    fun peekPlaylistDetails(playlistId: String): SpotifyPlaylistDetails? = playlistCache.get(playlistId)
    fun peekAlbumDetails(albumId: String): Pair<SpotifyAlbum, List<Track>>? = albumCache.get(albumId)
    fun peekArtistOverview(artistId: String): SpotifyArtistOverview? = artistCache.get(artistId)

    fun clearCaches() {
        homeFeedCache.clear()
        playlistCache.clear()
        albumCache.clear()
        artistCache.clear()
        searchCache.clear()
        radioCache.clear()
        newReleasesCache.clear()
        audioAnalysisCache.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> coalesce(
        key: String,
        loader: suspend () -> Result<T>,
    ): Result<T> {
        inflight[key]?.let { return it.await() as Result<T> }
        val deferred = CompletableDeferred<Result<Any?>>()
        val existing = inflight.putIfAbsent(key, deferred)
        if (existing != null) return existing.await() as Result<T>
        return try {
            val res = loader()
            deferred.complete(res)
            res
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            inflight.remove(key, deferred)
        }
    }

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

    suspend fun getHomeFeed(facet: String = "", forceRefresh: Boolean = false): Result<SpotifyHomeFeed> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) homeFeedCache.get(facet)?.let { return@withContext Result.success(it) }
            coalesce("home:$facet") {
                withAccountToken { Spotify.home(sectionItemsLimit = 14, facet = facet) }
                    .onSuccess { homeFeedCache.put(facet, it) }
            }
        }

    suspend fun search(query: String, limit: Int = 25): Result<SpotifySearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(SpotifySearchResult())
        val key = "${trimmed.lowercase()}|$limit"
        searchCache.get(key)?.let { return@withContext Result.success(it) }
        coalesce("search:$key") {
            withCatalogToken { Spotify.search(query = trimmed, limit = limit) }
                .onSuccess { searchCache.put(key, it) }
        }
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

    suspend fun getPlaylistDetails(
        playlistId: String,
        maxTracks: Int = 1000,
        forceRefresh: Boolean = false,
    ): Result<SpotifyPlaylistDetails> = withContext(Dispatchers.IO) {
        if (!forceRefresh) playlistCache.get(playlistId)?.let { return@withContext Result.success(it) }
        coalesce("pl:$playlistId:$maxTracks") {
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
                val details = SpotifyPlaylistDetails(pl, tracks.distinctBy { it.id }, uids)
                playlistCache.put(playlistId, details)
                Result.success(details)
            }
        }
    }

    suspend fun createSpotifyPlaylist(name: String): Result<SpotifyPlaylist> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.createPlaylist(name.trim().ifBlank { "New Playlist" }) }
    }

    suspend fun renameSpotifyPlaylist(playlistId: String, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.editPlaylistAttributes(playlistId, newName = newName.trim()) }
            .onSuccess { playlistCache.remove(playlistId) }
    }

    suspend fun editPlaylistDetails(
        playlistId: String,
        name: String,
        description: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        withAccountToken {
            Spotify.editPlaylistAttributes(
                playlistId = playlistId,
                newName = name.trim().takeIf { it.isNotEmpty() },
                newDescription = description.trim(),
            )
        }.onSuccess { playlistCache.remove(playlistId) }
    }

    suspend fun setPlaylistCover(playlistId: String, jpegBytes: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.setPlaylistCover(playlistId, jpegBytes) }
            .onSuccess { playlistCache.remove(playlistId) }
    }

    suspend fun movePlaylistItem(
        playlistId: String,
        itemUid: String,
        beforeUid: String?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.moveItemsInPlaylist(playlistId, listOf(itemUid), beforeUid) }
            .onSuccess { playlistCache.remove(playlistId) }
    }

    suspend fun deleteOrUnfollowSpotifyPlaylist(playlistId: String): Result<Unit> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.removePlaylist(playlistId) }
            .onSuccess { playlistCache.remove(playlistId) }
    }

    suspend fun addTrackToSpotifyPlaylist(playlistId: String, spotifyTrackId: String): Result<Unit> =
        addTracksToSpotifyPlaylist(playlistId, listOf(spotifyTrackId))

    suspend fun addTracksToSpotifyPlaylist(playlistId: String, spotifyTrackIds: List<String>): Result<Unit> =
        withContext(Dispatchers.IO) {
            val uris = spotifyTrackIds.filter { it.isNotBlank() }.map { "spotify:track:$it" }
            if (uris.isEmpty()) return@withContext Result.success(Unit)
            withAccountToken {
                Spotify.addTracksToPlaylist(playlistId, uris)
            }.onSuccess { playlistCache.remove(playlistId) }
        }

    suspend fun getNewReleases(limit: Int = 50, forceRefresh: Boolean = false): Result<List<SpotifyAlbum>> =
        withContext(Dispatchers.IO) {
            val key = "nr:$limit"
            if (!forceRefresh) newReleasesCache.get(key)?.let { return@withContext Result.success(it) }
            coalesce(key) {
                withAccountToken {
                    Spotify.newReleases(limit = limit, offset = 0).map { resp ->
                        resp.albums?.items.orEmpty()
                    }
                }.onSuccess { newReleasesCache.put(key, it) }
            }
        }

    suspend fun getAudioAnalysis(spotifyTrackId: String): Result<SpotifyAudioAnalysis> =
        withContext(Dispatchers.IO) {
            audioAnalysisCache.get(spotifyTrackId)?.let { return@withContext Result.success(it) }
            coalesce("aa:$spotifyTrackId") {
                withAccountToken { Spotify.audioAnalysis(spotifyTrackId) }
                    .onSuccess { audioAnalysisCache.put(spotifyTrackId, it) }
            }
        }

    suspend fun getFollowedShows(): Result<List<SpotifyShowDetails>> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.followedShows() }
    }

    suspend fun getNewEpisodes(limit: Int = 40): Result<List<SpotifyEpisodeDetails>> = withContext(Dispatchers.IO) {
        withAccountToken { Spotify.newEpisodes(limit) }
    }

    suspend fun searchPodcasts(query: String, limit: Int = 18): Result<List<SpotifyHomeFeedItem.Show>> =
        withContext(Dispatchers.IO) {
            withCatalogToken { Spotify.searchShows(query.trim(), audiobooks = false, limit = limit) }
        }

    suspend fun getShowDetails(showId: String): Result<Pair<SpotifyShowDetails, List<SpotifyEpisodeDetails>>> =
        withContext(Dispatchers.IO) {
            withCatalogToken {
                val show = Spotify.showDetails(showId).getOrElse { return@withCatalogToken Result.failure(it) }
                val episodes = Spotify.showEpisodePage(showId, offset = 0, limit = 50).getOrNull()?.items.orEmpty()
                Result.success(show to episodes)
            }
        }

    suspend fun getEpisodeAudioUrl(episodeId: String): Result<String?> = withContext(Dispatchers.IO) {
        withAccountToken {
            Spotify.episodeAudio(episodeId).map { it.url?.takeIf { u -> u.isNotBlank() } }
        }
    }

    suspend fun getUserTopContent(timeRange: String): Result<Spotify.TopContent> = withContext(Dispatchers.IO) {
        withAccountToken {
            Spotify.userTopContent(timeRange = timeRange, artistLimit = 10, trackLimit = 15)
        }
    }

    suspend fun getRecommendedTracks(spotifyTrackId: String): Result<List<Track>> = withContext(Dispatchers.IO) {
        withCatalogToken {
            Spotify.recommendedTracks(spotifyTrackId).map { list ->
                list.filter { it.id.isNotBlank() }.map { it.toDesktopTrack() }
            }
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
        }.onSuccess { playlistCache.remove(playlistId) }
    }

    suspend fun getAlbumDetails(
        albumId: String,
        forceRefresh: Boolean = false,
    ): Result<Pair<SpotifyAlbum, List<Track>>> = withContext(Dispatchers.IO) {
        if (!forceRefresh) albumCache.get(albumId)?.let { return@withContext Result.success(it) }
        coalesce("alb:$albumId") {
            withCatalogToken {
                Spotify.album(albumId).map { album ->
                    val cover = album.images.bestUrl()
                    val tracks = album.tracks?.items.orEmpty()
                        .filter { it.id.isNotBlank() }
                        .map { t ->
                            t.toDesktopTrack(
                                albumFallback = album.name,
                                coverFallback = cover,
                                albumIdFallback = album.id,
                                releaseDateFallback = album.releaseDate,
                            )
                        }
                    (album to tracks).also { albumCache.put(albumId, it) }
                }
            }
        }
    }

    suspend fun getArtistOverview(
        artistId: String,
        forceRefresh: Boolean = false,
    ): Result<SpotifyArtistOverview> = withContext(Dispatchers.IO) {
        if (!forceRefresh) artistCache.get(artistId)?.let { return@withContext Result.success(it) }
        coalesce("art:$artistId") {
            withCatalogToken { Spotify.artistOverview(artistId) }
                .onSuccess { artistCache.put(artistId, it) }
        }
    }

    suspend fun getTrackRadio(spotifyTrackId: String, limit: Int = 40): Result<List<Track>> =
        withContext(Dispatchers.IO) {
            val key = "$spotifyTrackId|$limit"
            radioCache.get(key)?.let { return@withContext Result.success(it) }
            coalesce("radio:$key") {
                withCatalogToken {
                    Spotify.trackRadio(spotifyTrackId, limit = limit).map { list ->
                        list.filter { it.id.isNotBlank() }.map { it.toDesktopTrack() }
                    }
                }.onSuccess { radioCache.put(key, it) }
            }
        }

    suspend fun setTrackLiked(spotifyTrackId: String, liked: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        val uri = "spotify:track:$spotifyTrackId"
        withAccountToken {
            if (liked) Spotify.addToLibrary(listOf(uri)) else Spotify.removeFromLibrary(listOf(uri))
        }
    }

    suspend fun isTrackLiked(spotifyTrackId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val uri = "spotify:track:$spotifyTrackId"
        withAccountToken {
            Spotify.inLibrary(listOf(uri)).map { it.firstOrNull() == true }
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
            albumIdFallback: String? = null,
            releaseDateFallback: String? = null,
        ): Track {
            val cover = album?.images?.bestUrl() ?: coverFallback
            val resolvedAlbumId = album?.id?.takeIf { it.isNotBlank() } ?: albumIdFallback?.takeIf { it.isNotBlank() }
            val resolvedReleaseDate = album?.releaseDate?.takeIf { it.isNotBlank() } ?: releaseDateFallback?.takeIf { it.isNotBlank() }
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
                spotifyAlbumId = resolvedAlbumId,
                releaseDate = resolvedReleaseDate,
                year = resolvedReleaseDate?.take(4)?.toIntOrNull() ?: 0,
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
