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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.spotify.models.SpotifyEpisodeDetails
import com.metrolist.spotify.models.SpotifyHomeFeedItem
import com.metrolist.spotify.models.SpotifyShowDetails
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.streaming.LibriVoxBook
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyCard
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.components.trackTextInputFocus
import com.music.spotui.desktop.ui.shell.formatReleaseDateRu
import kotlinx.coroutines.launch

private enum class PodcastTab(val label: String) {
    NEW("Новые эпизоды"),
    FOLLOWED("Подписки"),
    SEARCH("Поиск"),
}

@Composable
fun PodcastsScreen(
    container: AppContainer,
    onOpenSpotifyAuth: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val authState by container.spotifyAuthState.collectAsState()
    var tab by remember { mutableStateOf(PodcastTab.NEW) }
    var newEpisodes by remember { mutableStateOf<List<SpotifyEpisodeDetails>>(emptyList()) }
    var followedShows by remember { mutableStateOf<List<SpotifyShowDetails>>(emptyList()) }
    var searchResults by remember { mutableStateOf<List<SpotifyHomeFeedItem.Show>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    var selectedShowId by remember { mutableStateOf<String?>(null) }
    var selectedShow by remember { mutableStateOf<Pair<SpotifyShowDetails, List<SpotifyEpisodeDetails>>?>(null) }

    LaunchedEffect(authState.isSignedIn, tab) {
        if (selectedShowId != null) return@LaunchedEffect
        if (!authState.isSignedIn && tab != PodcastTab.SEARCH) return@LaunchedEffect
        loading = true
        when (tab) {
            PodcastTab.NEW -> container.spotifyCatalog.getNewEpisodes().onSuccess { newEpisodes = it }
            PodcastTab.FOLLOWED -> container.spotifyCatalog.getFollowedShows().onSuccess { followedShows = it }
            PodcastTab.SEARCH -> Unit
        }
        loading = false
    }

    LaunchedEffect(selectedShowId) {
        val sid = selectedShowId ?: return@LaunchedEffect
        loading = true
        selectedShow = null
        container.spotifyCatalog.getShowDetails(sid).onSuccess { selectedShow = it }
        loading = false
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (selectedShowId != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = { selectedShowId = null; selectedShow = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = palette.textPrimary)
                }
                Text(selectedShow?.first?.name ?: "Подкаст", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
            }
            val pair = selectedShow
            if (loading || pair == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = palette.accent)
                }
            } else {
                val (show, episodes) = pair
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ArtworkThumbnail(artworkUrl = show.images.bestUrl(), size = 112.dp, shape = RoundedCornerShape(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                        Text(show.publisher, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
                        Text(show.description.replace(Regex("<[^>]+>"), ""), fontSize = 12.sp, color = palette.textSecondary, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    items(episodes, key = { it.id }) { ep ->
                        EpisodeRow(ep, container)
                    }
                }
            }
            return@Column
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Подкасты", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary)
            Text("Новые выпуски, подписки и автопропуск рекламы (SponsorBlock)", fontSize = 13.sp, color = palette.textSecondary)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PodcastTab.entries.forEach { t ->
                SpotifyPillChip(label = t.label, selected = tab == t, onClick = { tab = t })
            }
        }

        if (tab == PodcastTab.SEARCH) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Поиск подкастов…") },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = palette.textSecondary) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).trackTextInputFocus(),
                )
                SpotifyPrimaryPillButton(
                    text = "Найти",
                    onClick = {
                        val q = searchQuery.trim()
                        if (q.isNotEmpty()) {
                            container.scope.launch {
                                loading = true
                                container.spotifyCatalog.searchPodcasts(q).onSuccess { searchResults = it }
                                loading = false
                            }
                        }
                    },
                )
            }
        }

        if (!authState.isSignedIn && tab != PodcastTab.SEARCH) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Войдите в Spotify для доступа к подпискам и свежим выпускам", color = palette.textSecondary)
                    SpotifyPrimaryPillButton(text = "Войти в Spotify", onClick = onOpenSpotifyAuth)
                }
            }
            return@Column
        }

        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = palette.accent)
            }
        } else when (tab) {
            PodcastTab.NEW -> {
                if (newEpisodes.isEmpty()) {
                    Text("Новых выпусков пока нет.", color = palette.textSecondary, fontSize = 13.sp)
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                        items(newEpisodes, key = { it.id }) { ep -> EpisodeRow(ep, container) }
                    }
                }
            }
            PodcastTab.FOLLOWED -> {
                if (followedShows.isEmpty()) {
                    Text("Подписок на подкасты пока нет.", color = palette.textSecondary, fontSize = 13.sp)
                } else {
                    LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 172.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(followedShows, key = { it.id }) { show ->
                            SpotifyCard(
                                title = show.name,
                                subtitle = show.publisher,
                                imageUrl = show.images.bestUrl(),
                                onClick = { selectedShowId = show.id },
                            )
                        }
                    }
                }
            }
            PodcastTab.SEARCH -> {
                LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 172.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(searchResults, key = { it.id }) { show ->
                        SpotifyCard(
                            title = show.name,
                            subtitle = show.publisher,
                            imageUrl = show.imageUrl,
                            onClick = { selectedShowId = show.id },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    ep: SpotifyEpisodeDetails,
    container: AppContainer,
) {
    val palette = LocalSpotishitPalette.current
    val savedMs = maxOf(container.getSavedEpisodeProgressMs(ep.id), ep.playedPositionMs)
    val dateStr = formatReleaseDateRu(ep.releaseDate)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.surfaceRaised)
            .clickable { container.playPodcastEpisode(ep) }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ArtworkThumbnail(
            artworkUrl = ep.images.bestUrl() ?: ep.showImages.bestUrl(),
            size = 56.dp,
            shape = RoundedCornerShape(8.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(ep.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(
                ep.showName.takeIf { it.isNotBlank() },
                dateStr,
                formatDuration(ep.durationMs),
                if (savedMs > 5_000L) "продолжить с ${formatDuration(savedMs)}" else null,
            ).joinToString(" · ")
            Text(meta, fontSize = 11.sp, color = palette.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ep.description.isNotBlank()) {
                Text(ep.description.replace(Regex("<[^>]+>"), ""), fontSize = 12.sp, color = palette.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(50))
                .background(palette.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = "Слушать", tint = Color.Black, modifier = Modifier.size(22.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudiobooksScreen(container: AppContainer) {
    val palette = LocalSpotishitPalette.current
    var query by remember { mutableStateOf("") }
    var books by remember { mutableStateOf<List<LibriVoxBook>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var selectedBook by remember { mutableStateOf<LibriVoxBook?>(null) }
    val presets = listOf("Sherlock Holmes", "Frankenstein", "Dracula", "Pride and Prejudice", "Dostoevsky", "Tolstoy", "Jules Verne")

    LaunchedEffect(Unit) {
        loading = true
        container.libriVox.getFeaturedBooks().onSuccess { books = it }
        loading = false
    }

    fun runSearch(q: String) {
        val clean = q.trim()
        if (clean.isEmpty()) return
        query = clean
        container.scope.launch {
            loading = true
            val res = container.libriVox.searchTitle(clean)
            val found = res.getOrDefault(emptyList())
            books = if (found.isNotEmpty()) found else container.libriVox.searchAuthor(clean).getOrDefault(emptyList())
            loading = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val activeBook = selectedBook
        if (activeBook != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = { selectedBook = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = palette.textPrimary)
                }
                Text(activeBook.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                ArtworkThumbnail(artworkUrl = activeBook.coverUrl, size = 112.dp, shape = RoundedCornerShape(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    Text(activeBook.authorLine, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
                    val hrs = activeBook.totalSeconds / 3600
                    val mins = (activeBook.totalSeconds % 3600) / 60
                    Text("${activeBook.language} · ${hrs}ч ${mins}м · ${activeBook.chapters.size} глав", fontSize = 12.sp, color = palette.textSecondary)
                    Text(activeBook.description, fontSize = 12.sp, color = palette.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (activeBook.chapters.isEmpty() && loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = palette.accent) }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    itemsIndexed(activeBook.chapters, key = { _, ch -> ch.number }) { idx, ch ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.surfaceRaised)
                                .clickable { container.playLibriVoxBook(activeBook, idx) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("${ch.number}", fontSize = 12.sp, color = palette.textSecondary)
                            Text(ch.title.ifBlank { "Глава ${ch.number}" }, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary, modifier = Modifier.weight(1f))
                            Text(formatDuration(ch.durationMs), fontSize = 12.sp, color = palette.textSecondary)
                        }
                    }
                }
            }
            return@Column
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Аудиокниги (LibriVox)", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary)
            Text("Бесплатные мировые классики в общественном достоянии — без подписки", fontSize = 13.sp, color = palette.textSecondary)
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Название книги или фамилия автора…") },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = palette.textSecondary) },
                singleLine = true,
                modifier = Modifier.weight(1f).trackTextInputFocus(),
            )
            SpotifyPrimaryPillButton(text = "Найти", onClick = { runSearch(query) })
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { p ->
                SpotifyPillChip(label = p, selected = query.equals(p, true), onClick = { runSearch(p) })
            }
        }

        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = palette.accent)
            }
        } else {
            LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 172.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(books, key = { it.id }) { book ->
                    SpotifyCard(
                        title = book.title,
                        subtitle = "${book.authorLine} · ${book.language}",
                        imageUrl = book.coverUrl,
                        onClick = {
                            selectedBook = book
                            container.scope.launch {
                                loading = true
                                container.libriVox.getBookDetails(book.id).onSuccess { detailed ->
                                    if (detailed != null) selectedBook = detailed
                                }
                                loading = false
                            }
                        },
                    )
                }
                item { Spacer(Modifier.height(10.dp)) }
            }
        }
    }
}
