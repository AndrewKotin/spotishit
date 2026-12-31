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

package com.music.spotui.desktop.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.SpotifyCard
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.shell.formatReleaseDateRu

private enum class ReleaseFilter(val label: String) {
    ALL("Все"),
    ALBUMS("Альбомы"),
    SINGLES("Синглы"),
}

/**
 * «Новые релизы» (Spotify What's New feed) showing fresh albums and singles
 * from artists the signed-in user follows.
 */
@Composable
fun NewReleasesScreen(
    container: AppContainer,
    onOpenAlbum: (String) -> Unit,
    onOpenSpotifyAuth: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val authState by container.spotifyAuthState.collectAsState()
    val releases by container.spotifyNewReleases.collectAsState()
    val loading by container.newReleasesLoading.collectAsState()
    var filter by remember { mutableStateOf(ReleaseFilter.ALL) }

    LaunchedEffect(authState.isSignedIn) {
        if (authState.isSignedIn && releases.isEmpty()) {
            container.refreshNewReleases()
        }
    }

    val filtered = remember(releases, filter) {
        when (filter) {
            ReleaseFilter.ALL -> releases
            ReleaseFilter.ALBUMS -> releases.filter { it.albumType.equals("album", true) || it.albumType.equals("compilation", true) }
            ReleaseFilter.SINGLES -> releases.filter { it.albumType.equals("single", true) || it.albumType.equals("ep", true) }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Новые релизы", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary)
                Text("Свежие альбомы и синглы от исполнителей из ваших подписок", fontSize = 13.sp, color = palette.textSecondary)
            }
            if (authState.isSignedIn) {
                SpotifyOutlinedPillButton(
                    text = if (loading) "Обновление…" else "Обновить",
                    icon = Icons.Default.Refresh,
                    onClick = { container.refreshNewReleases(force = true) },
                )
            }
        }

        if (!authState.isSignedIn) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Войдите в Spotify, чтобы видеть новинки ваших исполнителей", color = palette.textSecondary, fontSize = 14.sp)
                    SpotifyPrimaryPillButton(text = "Войти в Spotify", onClick = onOpenSpotifyAuth)
                }
            }
            return@Column
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReleaseFilter.entries.forEach { f ->
                SpotifyPillChip(
                    label = f.label,
                    selected = filter == f,
                    onClick = { filter = f },
                )
            }
        }

        when {
            loading && releases.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = palette.accent)
                }
            }
            filtered.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Пока нет новых релизов в выбранной категории.", color = palette.textSecondary, fontSize = 14.sp)
                }
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 176.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { it.id }) { album ->
                        val dateStr = formatReleaseDateRu(album.releaseDate)
                        val artistStr = album.artists.joinToString(", ") { it.name }
                        val kind = when (album.albumType?.lowercase()) {
                            "single" -> "Сингл"
                            "compilation" -> "Сборник"
                            "ep" -> "EP"
                            else -> "Альбом"
                        }
                        val sub = listOfNotNull(
                            artistStr.takeIf { it.isNotBlank() },
                            dateStr ?: kind,
                        ).joinToString(" · ")

                        SpotifyCard(
                            title = album.name,
                            subtitle = sub,
                            imageUrl = album.images.bestUrl(),
                            onClick = { onOpenAlbum(album.id) },
                            onPlayClick = { container.playSpotifyAlbum(album.id, album.name) },
                        )
                    }
                    item { Spacer(Modifier.height(12.dp)) }
                }
            }
        }
    }
}
