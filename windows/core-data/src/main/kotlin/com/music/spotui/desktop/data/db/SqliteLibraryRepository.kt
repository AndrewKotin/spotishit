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

package com.music.spotui.desktop.data.db

import com.music.spotui.desktop.domain.model.ListeningHistoryEntry
import com.music.spotui.desktop.domain.model.ListeningStatsSummary
import com.music.spotui.desktop.domain.model.Playlist
import com.music.spotui.desktop.domain.model.RecentPlayStat
import com.music.spotui.desktop.domain.model.TopArtistStat
import com.music.spotui.desktop.domain.model.TopTrackStat
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import com.music.spotui.desktop.domain.ports.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.util.UUID

/**
 * Offline-first SQLite repository for library tracks, playlists, likes, listening history,
 * and per-track ITU-R BS.1770 measured loudness values.
 */
class SqliteLibraryRepository(dbFile: File) : LibraryRepository, Closeable {

    private val lock = Any()
    private val connection: Connection

    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    override val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    override val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    init {
        dbFile.parentFile?.mkdirs()
        connection = DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}")
        synchronized(lock) {
            createSchema()
            reloadAllLocked()
        }
    }

    private fun createSchema() {
        connection.createStatement().use { st ->
            st.execute("PRAGMA journal_mode=WAL;")
            st.execute("PRAGMA foreign_keys=ON;")
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS tracks (
                    id TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    album TEXT NOT NULL DEFAULT '',
                    album_artist TEXT NOT NULL DEFAULT '',
                    duration_ms INTEGER NOT NULL DEFAULT 0,
                    source_uri TEXT NOT NULL,
                    source_type TEXT NOT NULL DEFAULT 'LOCAL',
                    artwork_path TEXT,
                    artwork_url TEXT,
                    spotify_track_id TEXT,
                    isrc TEXT,
                    track_number INTEGER NOT NULL DEFAULT 0,
                    disc_number INTEGER NOT NULL DEFAULT 1,
                    year INTEGER NOT NULL DEFAULT 0,
                    codec TEXT NOT NULL DEFAULT '',
                    bitrate_kbps INTEGER NOT NULL DEFAULT 0,
                    sample_rate_hz INTEGER NOT NULL DEFAULT 0,
                    bit_depth INTEGER NOT NULL DEFAULT 0,
                    lossless INTEGER NOT NULL DEFAULT 0,
                    liked INTEGER NOT NULL DEFAULT 0,
                    play_count INTEGER NOT NULL DEFAULT 0,
                    added_at_ms INTEGER NOT NULL,
                    provider_id TEXT,
                    provider_label TEXT
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS playlists (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    description TEXT NOT NULL DEFAULT '',
                    cover_path TEXT,
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS playlist_tracks (
                    playlist_id TEXT NOT NULL,
                    track_id TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    PRIMARY KEY (playlist_id, track_id, position),
                    FOREIGN KEY (playlist_id) REFERENCES playlists(id) ON DELETE CASCADE
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    track_id TEXT NOT NULL,
                    played_at_ms INTEGER NOT NULL,
                    played_duration_ms INTEGER NOT NULL
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS measured_loudness (
                    track_id TEXT PRIMARY KEY,
                    album TEXT NOT NULL DEFAULT '',
                    lufs REAL NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS play_events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    track_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    album TEXT NOT NULL DEFAULT '',
                    artwork_path TEXT,
                    artwork_url TEXT,
                    spotify_track_id TEXT,
                    spotify_artist_id TEXT,
                    played_at_ms INTEGER NOT NULL,
                    played_duration_ms INTEGER NOT NULL
                );
                """.trimIndent()
            )
            st.execute("CREATE INDEX IF NOT EXISTS idx_play_events_played_at ON play_events(played_at_ms DESC);")
        }
    }

    override suspend fun upsertTracks(tracks: List<Track>) = withContext(Dispatchers.IO) {
        if (tracks.isEmpty()) return@withContext
        synchronized(lock) {
            val prevAuto = connection.autoCommit
            connection.autoCommit = false
            try {
                connection.prepareStatement(
                    """
                    INSERT INTO tracks (
                        id, title, artist, album, album_artist, duration_ms, source_uri, source_type,
                        artwork_path, artwork_url, spotify_track_id, isrc, track_number, disc_number,
                        year, codec, bitrate_kbps, sample_rate_hz, bit_depth, lossless, liked,
                        play_count, added_at_ms, provider_id, provider_label
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(id) DO UPDATE SET
                        title = excluded.title,
                        artist = excluded.artist,
                        album = excluded.album,
                        album_artist = excluded.album_artist,
                        duration_ms = excluded.duration_ms,
                        source_uri = excluded.source_uri,
                        source_type = excluded.source_type,
                        artwork_path = COALESCE(excluded.artwork_path, tracks.artwork_path),
                        artwork_url = COALESCE(excluded.artwork_url, tracks.artwork_url),
                        codec = excluded.codec,
                        bitrate_kbps = excluded.bitrate_kbps,
                        sample_rate_hz = excluded.sample_rate_hz,
                        bit_depth = excluded.bit_depth,
                        lossless = excluded.lossless,
                        provider_id = COALESCE(excluded.provider_id, tracks.provider_id),
                        provider_label = COALESCE(excluded.provider_label, tracks.provider_label)
                    """.trimIndent()
                ).use { ps ->
                    for (t in tracks) {
                        ps.setString(1, t.id)
                        ps.setString(2, t.title)
                        ps.setString(3, t.artist)
                        ps.setString(4, t.album)
                        ps.setString(5, t.albumArtist)
                        ps.setLong(6, t.durationMs)
                        ps.setString(7, t.sourceUri)
                        ps.setString(8, t.sourceType.name)
                        ps.setString(9, t.artworkPath)
                        ps.setString(10, t.artworkUrl)
                        ps.setString(11, t.spotifyTrackId)
                        ps.setString(12, t.isrc)
                        ps.setInt(13, t.trackNumber)
                        ps.setInt(14, t.discNumber)
                        ps.setInt(15, t.year)
                        ps.setString(16, t.codec)
                        ps.setInt(17, t.bitrateKbps)
                        ps.setInt(18, t.sampleRateHz)
                        ps.setInt(19, t.bitDepth)
                        ps.setInt(20, if (t.lossless) 1 else 0)
                        ps.setInt(21, if (t.liked) 1 else 0)
                        ps.setInt(22, t.playCount)
                        ps.setLong(23, t.addedAtMs)
                        ps.setString(24, t.providerId)
                        ps.setString(25, t.providerLabel)
                        ps.addBatch()
                    }
                    ps.executeBatch()
                }
                connection.commit()
            } catch (t: Throwable) {
                connection.rollback()
                throw t
            } finally {
                connection.autoCommit = prevAuto
            }
            reloadTracksLocked()
        }
    }

    override suspend fun getTrack(id: String): Track? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement("SELECT * FROM tracks WHERE id = ?").use { ps ->
                ps.setString(1, id)
                ps.executeQuery().use { rs -> if (rs.next()) rs.toTrack() else null }
            }
        }
    }

    override suspend fun searchTracks(query: String): List<Track> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext _tracks.value
        val pattern = "%${q.lowercase()}%"
        synchronized(lock) {
            connection.prepareStatement(
                """
                SELECT * FROM tracks
                WHERE lower(title) LIKE ? OR lower(artist) LIKE ? OR lower(album) LIKE ?
                ORDER BY play_count DESC, title ASC
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, pattern)
                ps.setString(2, pattern)
                ps.setString(3, pattern)
                ps.executeQuery().use { rs ->
                    buildList { while (rs.next()) add(rs.toTrack()) }
                }
            }
        }
    }

    override suspend fun setLiked(trackId: String, liked: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement("UPDATE tracks SET liked = ? WHERE id = ?").use { ps ->
                ps.setInt(1, if (liked) 1 else 0)
                ps.setString(2, trackId)
                ps.executeUpdate()
            }
            reloadTracksLocked()
        }
    }

    override suspend fun incrementPlayCount(trackId: String, playedDurationMs: Long) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement("UPDATE tracks SET play_count = play_count + 1 WHERE id = ?").use { ps ->
                ps.setString(1, trackId)
                ps.executeUpdate()
            }
            connection.prepareStatement("INSERT INTO history(track_id, played_at_ms, played_duration_ms) VALUES (?, ?, ?)").use { ps ->
                ps.setString(1, trackId)
                ps.setLong(2, System.currentTimeMillis())
                ps.setLong(3, playedDurationMs)
                ps.executeUpdate()
            }
            reloadTracksLocked()
        }
    }

    override suspend fun recordPlayEvent(track: Track, playedDurationMs: Long, playedAtMs: Long) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement(
                """
                INSERT INTO play_events(
                    track_id, title, artist, album, artwork_path, artwork_url,
                    spotify_track_id, spotify_artist_id, played_at_ms, played_duration_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, track.id)
                ps.setString(2, track.title)
                ps.setString(3, track.displayArtist)
                ps.setString(4, track.album)
                ps.setString(5, track.artworkPath)
                ps.setString(6, track.artworkUrl)
                ps.setString(7, track.spotifyTrackId)
                ps.setString(8, track.spotifyArtistId)
                ps.setLong(9, playedAtMs)
                ps.setLong(10, playedDurationMs.coerceAtLeast(0L))
                ps.executeUpdate()
            }
            connection.prepareStatement("UPDATE tracks SET play_count = play_count + 1 WHERE id = ?").use { ps ->
                ps.setString(1, track.id)
                ps.executeUpdate()
            }
            reloadTracksLocked()
        }
    }

    override suspend fun getListeningStats(sinceMs: Long, limit: Int): ListeningStatsSummary = withContext(Dispatchers.IO) {
        val capped = limit.coerceIn(1, 100)
        synchronized(lock) {
            var totalPlays = 0
            var totalMs = 0L
            var uniqueTracks = 0
            var uniqueArtists = 0
            connection.prepareStatement(
                """
                SELECT COUNT(*), COALESCE(SUM(played_duration_ms), 0), COUNT(DISTINCT track_id), COUNT(DISTINCT lower(artist))
                FROM play_events
                WHERE played_at_ms >= ?
                """.trimIndent()
            ).use { ps ->
                ps.setLong(1, sinceMs)
                ps.executeQuery().use { rs ->
                    if (rs.next()) {
                        totalPlays = rs.getInt(1)
                        totalMs = rs.getLong(2)
                        uniqueTracks = rs.getInt(3)
                        uniqueArtists = rs.getInt(4)
                    }
                }
            }

            val topTracks = connection.prepareStatement(
                """
                SELECT track_id, MAX(title), MAX(artist), MAX(album), MAX(artwork_path), MAX(artwork_url),
                       MAX(spotify_track_id), MAX(spotify_artist_id), COUNT(*) AS plays, SUM(played_duration_ms) AS total_ms
                FROM play_events
                WHERE played_at_ms >= ?
                GROUP BY track_id
                ORDER BY plays DESC, total_ms DESC
                LIMIT ?
                """.trimIndent()
            ).use { ps ->
                ps.setLong(1, sinceMs)
                ps.setInt(2, capped)
                ps.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(
                                TopTrackStat(
                                    trackId = rs.getString(1),
                                    title = rs.getString(2),
                                    artist = rs.getString(3),
                                    album = rs.getString(4),
                                    artworkPath = rs.getString(5),
                                    artworkUrl = rs.getString(6),
                                    spotifyTrackId = rs.getString(7),
                                    spotifyArtistId = rs.getString(8),
                                    playCount = rs.getInt(9),
                                    totalPlayedMs = rs.getLong(10),
                                )
                            )
                        }
                    }
                }
            }

            val topArtists = connection.prepareStatement(
                """
                SELECT MAX(artist), MAX(spotify_artist_id), MAX(artwork_url),
                       COUNT(*) AS plays, SUM(played_duration_ms) AS total_ms, COUNT(DISTINCT track_id) AS tracks_cnt
                FROM play_events
                WHERE played_at_ms >= ?
                GROUP BY lower(artist)
                ORDER BY plays DESC, total_ms DESC
                LIMIT ?
                """.trimIndent()
            ).use { ps ->
                ps.setLong(1, sinceMs)
                ps.setInt(2, capped)
                ps.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(
                                TopArtistStat(
                                    artist = rs.getString(1),
                                    spotifyArtistId = rs.getString(2),
                                    artworkUrl = rs.getString(3),
                                    playCount = rs.getInt(4),
                                    totalPlayedMs = rs.getLong(5),
                                    uniqueTracks = rs.getInt(6),
                                )
                            )
                        }
                    }
                }
            }

            val recentPlays = connection.prepareStatement(
                """
                SELECT id, track_id, title, artist, album, artwork_path, artwork_url,
                       spotify_track_id, spotify_artist_id, played_at_ms, played_duration_ms
                FROM play_events
                WHERE played_at_ms >= ?
                ORDER BY played_at_ms DESC
                LIMIT ?
                """.trimIndent()
            ).use { ps ->
                ps.setLong(1, sinceMs)
                ps.setInt(2, capped)
                ps.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(
                                RecentPlayStat(
                                    id = rs.getLong(1),
                                    trackId = rs.getString(2),
                                    title = rs.getString(3),
                                    artist = rs.getString(4),
                                    album = rs.getString(5),
                                    artworkPath = rs.getString(6),
                                    artworkUrl = rs.getString(7),
                                    spotifyTrackId = rs.getString(8),
                                    spotifyArtistId = rs.getString(9),
                                    playedAtMs = rs.getLong(10),
                                    playedDurationMs = rs.getLong(11),
                                )
                            )
                        }
                    }
                }
            }

            ListeningStatsSummary(
                totalPlays = totalPlays,
                totalListeningMs = totalMs,
                uniqueTracks = uniqueTracks,
                uniqueArtists = uniqueArtists,
                topTracks = topTracks,
                topArtists = topArtists,
                recentPlays = recentPlays,
            )
        }
    }

    override suspend fun getRecentHistory(limit: Int): List<ListeningHistoryEntry> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement("SELECT id, track_id, played_at_ms, played_duration_ms FROM history ORDER BY played_at_ms DESC LIMIT ?").use { ps ->
                ps.setInt(1, limit.coerceIn(1, 500))
                ps.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(
                                ListeningHistoryEntry(
                                    id = rs.getLong("id"),
                                    trackId = rs.getString("track_id"),
                                    playedAtMs = rs.getLong("played_at_ms"),
                                    playedDurationMs = rs.getLong("played_duration_ms"),
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    override suspend fun createPlaylist(name: String, description: String): Playlist = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val pl = Playlist(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "Untitled Playlist" },
            description = description.trim(),
            createdAtMs = now,
            updatedAtMs = now,
        )
        synchronized(lock) {
            connection.prepareStatement(
                "INSERT INTO playlists(id, name, description, cover_path, created_at_ms, updated_at_ms) VALUES (?, ?, ?, ?, ?, ?)"
            ).use { ps ->
                ps.setString(1, pl.id)
                ps.setString(2, pl.name)
                ps.setString(3, pl.description)
                ps.setString(4, pl.coverPath)
                ps.setLong(5, pl.createdAtMs)
                ps.setLong(6, pl.updatedAtMs)
                ps.executeUpdate()
            }
            reloadPlaylistsLocked()
        }
        pl
    }

    override suspend fun renamePlaylist(id: String, name: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement("UPDATE playlists SET name = ?, updated_at_ms = ? WHERE id = ?").use { ps ->
                ps.setString(1, name.trim())
                ps.setLong(2, System.currentTimeMillis())
                ps.setString(3, id)
                ps.executeUpdate()
            }
            reloadPlaylistsLocked()
        }
    }

    override suspend fun deletePlaylist(id: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement("DELETE FROM playlists WHERE id = ?").use { ps ->
                ps.setString(1, id)
                ps.executeUpdate()
            }
            reloadPlaylistsLocked()
        }
    }

    override suspend fun addTrackToPlaylist(playlistId: String, trackId: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val nextPos = connection.prepareStatement("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_tracks WHERE playlist_id = ?").use { ps ->
                ps.setString(1, playlistId)
                ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
            }
            connection.prepareStatement("INSERT INTO playlist_tracks(playlist_id, track_id, position) VALUES (?, ?, ?)").use { ps ->
                ps.setString(1, playlistId)
                ps.setString(2, trackId)
                ps.setInt(3, nextPos)
                ps.executeUpdate()
            }
            connection.prepareStatement("UPDATE playlists SET updated_at_ms = ? WHERE id = ?").use { ps ->
                ps.setLong(1, System.currentTimeMillis())
                ps.setString(2, playlistId)
                ps.executeUpdate()
            }
            reloadPlaylistsLocked()
        }
    }

    override suspend fun removeTrackFromPlaylist(playlistId: String, trackId: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement("DELETE FROM playlist_tracks WHERE playlist_id = ? AND track_id = ?").use { ps ->
                ps.setString(1, playlistId)
                ps.setString(2, trackId)
                ps.executeUpdate()
            }
            reloadPlaylistsLocked()
        }
    }

    override suspend fun getMeasuredLoudness(trackId: String): Float? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement("SELECT lufs FROM measured_loudness WHERE track_id = ?").use { ps ->
                ps.setString(1, trackId)
                ps.executeQuery().use { rs -> if (rs.next()) rs.getFloat("lufs") else null }
            }
        }
    }

    override suspend fun getAlbumLoudness(album: String): Float? = withContext(Dispatchers.IO) {
        if (album.isBlank()) return@withContext null
        synchronized(lock) {
            connection.prepareStatement("SELECT AVG(lufs) FROM measured_loudness WHERE album = ?").use { ps ->
                ps.setString(1, album)
                ps.executeQuery().use { rs ->
                    if (rs.next()) {
                        val v = rs.getFloat(1)
                        if (rs.wasNull()) null else v
                    } else null
                }
            }
        }
    }

    override suspend fun saveMeasuredLoudness(trackId: String, album: String, lufs: Float) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            connection.prepareStatement(
                """
                INSERT INTO measured_loudness(track_id, album, lufs, updated_at_ms)
                VALUES (?, ?, ?, ?)
                ON CONFLICT(track_id) DO UPDATE SET lufs = excluded.lufs, album = excluded.album, updated_at_ms = excluded.updated_at_ms
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, trackId)
                ps.setString(2, album)
                ps.setFloat(3, lufs)
                ps.setLong(4, System.currentTimeMillis())
                ps.executeUpdate()
            }
        }
        Unit
    }

    private fun reloadAllLocked() {
        reloadTracksLocked()
        reloadPlaylistsLocked()
    }

    private fun reloadTracksLocked() {
        connection.createStatement().use { st ->
            st.executeQuery("SELECT * FROM tracks ORDER BY added_at_ms DESC, artist ASC, album ASC, track_number ASC").use { rs ->
                _tracks.value = buildList { while (rs.next()) add(rs.toTrack()) }
            }
        }
    }

    private fun reloadPlaylistsLocked() {
        val playlists = mutableListOf<Playlist>()
        connection.createStatement().use { st ->
            st.executeQuery("SELECT * FROM playlists ORDER BY updated_at_ms DESC").use { rs ->
                while (rs.next()) {
                    val id = rs.getString("id")
                    val trackIds = connection.prepareStatement(
                        "SELECT track_id FROM playlist_tracks WHERE playlist_id = ? ORDER BY position ASC"
                    ).use { ps ->
                        ps.setString(1, id)
                        ps.executeQuery().use { trs ->
                            buildList { while (trs.next()) add(trs.getString(1)) }
                        }
                    }
                    playlists += Playlist(
                        id = id,
                        name = rs.getString("name"),
                        description = rs.getString("description"),
                        coverPath = rs.getString("cover_path"),
                        trackIds = trackIds,
                        createdAtMs = rs.getLong("created_at_ms"),
                        updatedAtMs = rs.getLong("updated_at_ms"),
                    )
                }
            }
        }
        _playlists.value = playlists
    }

    private fun ResultSet.toTrack(): Track = Track(
        id = getString("id"),
        title = getString("title"),
        artist = getString("artist"),
        album = getString("album"),
        albumArtist = getString("album_artist"),
        durationMs = getLong("duration_ms"),
        sourceUri = getString("source_uri"),
        sourceType = runCatching { TrackSourceType.valueOf(getString("source_type")) }.getOrDefault(TrackSourceType.LOCAL),
        artworkPath = getString("artwork_path"),
        artworkUrl = getString("artwork_url"),
        spotifyTrackId = getString("spotify_track_id"),
        isrc = getString("isrc"),
        trackNumber = getInt("track_number"),
        discNumber = getInt("disc_number"),
        year = getInt("year"),
        codec = getString("codec"),
        bitrateKbps = getInt("bitrate_kbps"),
        sampleRateHz = getInt("sample_rate_hz"),
        bitDepth = getInt("bit_depth"),
        lossless = getInt("lossless") != 0,
        liked = getInt("liked") != 0,
        playCount = getInt("play_count"),
        addedAtMs = getLong("added_at_ms"),
        providerId = getString("provider_id"),
        providerLabel = getString("provider_label"),
    )

    override fun close() {
        synchronized(lock) { runCatching { connection.close() } }
    }
}
