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

import com.music.spotui.desktop.domain.model.Track
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URLEncoder

data class ShareLink(
    val url: String,
    val isDirect: Boolean,
)

/**
 * Builds canonical shareable `open.spotify.com` links for tracks, albums, artists, and playlists
 * and copies them to the system clipboard.
 */
object ShareLinkBuilder {

    fun forTrack(track: Track): ShareLink {
        val spotifyId = track.spotifyTrackId?.takeIf { it.isNotBlank() }
            ?: track.sourceUri
                .takeIf { it.startsWith("spotify:track:", ignoreCase = true) }
                ?.substringAfterLast(':')
                ?.takeIf { it.isNotBlank() }

        if (spotifyId != null) {
            return ShareLink("https://open.spotify.com/track/$spotifyId", isDirect = true)
        }
        if (track.sourceUri.startsWith("https://", ignoreCase = true) ||
            track.sourceUri.startsWith("http://", ignoreCase = true)
        ) {
            return ShareLink(track.sourceUri, isDirect = true)
        }
        val query = "${track.displayArtist} ${track.title}".trim()
        val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        return ShareLink("https://open.spotify.com/search/$encoded", isDirect = false)
    }

    fun forAlbum(albumId: String): String = "https://open.spotify.com/album/$albumId"

    fun forArtist(artistId: String): String = "https://open.spotify.com/artist/$artistId"

    fun forPlaylist(playlistId: String): String = "https://open.spotify.com/playlist/$playlistId"

    fun copyToClipboard(text: String): Boolean = runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        true
    }.getOrDefault(false)
}
