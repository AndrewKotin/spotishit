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
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.metrolist.spotify.Spotify
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.toDesktopTrack
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.AdaptiveMeshBackdrop
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyAddCircleButton
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.components.rememberArtworkPalette
import com.music.spotui.desktop.ui.components.trackTextInputFocus
import kotlinx.coroutines.launch

private enum class WrappedRange(val wireValue: String, val label: String) {
    SHORT("SHORT_TERM", "4 недели"),
    MID("MID_TERM", "6 месяцев"),
    LONG("LONG_TERM", "Год"),
}

@Composable
fun WrappedScreen(
    container: AppContainer,
    onOpenArtist: (String) -> Unit,
    onOpenSpotifyAuth: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val authState by container.spotifyAuthState.collectAsState()
    val settings by container.settingsRepository.settings.collectAsState()
    var range by remember { mutableStateOf(WrappedRange.MID) }
    var topContent by remember { mutableStateOf<Spotify.TopContent?>(null) }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(authState.isSignedIn, range) {
        if (!authState.isSignedIn) return@LaunchedEffect
        loading = true
        container.spotifyCatalog.getUserTopContent(range.wireValue).onSuccess { topContent = it }
        loading = false
    }

    val topTrack = topContent?.tracks?.firstOrNull()?.toDesktopTrack()
    val artPalette = rememberArtworkPalette(artworkUrl = topTrack?.artworkUrl)

    AdaptiveMeshBackdrop(
        artworkPalette = artPalette,
        beatEnergy = 0.25f,
        style = settings.playerBackdropStyle,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Replay / Итоги прослушиваний", fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    Text("Ваши главные исполнители и треки по данным Spotify", fontSize = 13.sp, color = Color.White.copy(alpha = 0.78f))
                }
                if (topContent?.tracks.orEmpty().isNotEmpty()) {
                    SpotifyPrimaryPillButton(
                        text = "Включить микс Replay",
                        icon = Icons.Default.PlayArrow,
                        onClick = {
                            val list = topContent!!.tracks.map { it.toDesktopTrack() }
                            container.playFromList(list, 0, contextTitle = "Replay · ${range.label}")
                        },
                    )
                }
            }

            if (!authState.isSignedIn) {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 80.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Войдите в Spotify, чтобы открыть ваш Replay", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        SpotifyPrimaryPillButton(text = "Войти в Spotify", onClick = onOpenSpotifyAuth)
                    }
                }
                return@Column
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WrappedRange.entries.forEach { r ->
                    SpotifyPillChip(label = r.label, selected = range == r, onClick = { range = r })
                }
            }

            if (loading) {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            } else {
                val tc = topContent
                if (tc != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        val topArtist = tc.artists.firstOrNull()
                        if (topArtist != null) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.Black.copy(alpha = 0.36f))
                                    .clickable { onOpenArtist(topArtist.id) }
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("ТОП ИСПОЛНИТЕЛЬ", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    ArtworkThumbnail(artworkUrl = topArtist.images.bestUrl(), size = 84.dp, shape = CircleShape)
                                    Text(topArtist.name, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 2)
                                }
                            }
                        }
                        if (topTrack != null) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.Black.copy(alpha = 0.36f))
                                    .clickable { container.playFromList(tc.tracks.map { it.toDesktopTrack() }, 0, contextTitle = "Replay") }
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("ТОП ТРЕК", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    ArtworkThumbnail(artworkUrl = topTrack.artworkUrl, size = 84.dp, shape = RoundedCornerShape(10.dp))
                                    Column {
                                        Text(topTrack.title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(topTrack.displayArtist, fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f))
                                    }
                                }
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.30f)).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Топ-5 исполнителей", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            tc.artists.take(5).forEachIndexed { idx, a ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onOpenArtist(a.id) }.padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("${idx + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.accent, modifier = Modifier.width(20.dp))
                                    ArtworkThumbnail(artworkUrl = a.images.bestUrl(), size = 38.dp, shape = CircleShape)
                                    Text(a.name, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.30f)).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Топ-5 треков", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            val mapped = tc.tracks.map { it.toDesktopTrack() }
                            mapped.take(5).forEachIndexed { idx, t ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { container.playFromList(mapped, idx, contextTitle = "Replay") }.padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("${idx + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.accent, modifier = Modifier.width(20.dp))
                                    ArtworkThumbnail(artworkUrl = t.artworkUrl, size = 38.dp, shape = RoundedCornerShape(6.dp))
                                    Column {
                                        Text(t.title, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(t.displayArtist, fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f), maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DiscoverReelsScreen(
    container: AppContainer,
    onOpenArtist: (String) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val settings by container.settingsRepository.settings.collectAsState()
    val likedIds by container.likedTrackIds.collectAsState()
    val currentTrack by container.currentTrack.collectAsState()
    val likedList by container.spotifyLikedTracks.collectAsState()
    var feed by remember { mutableStateOf<List<Track>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        loading = true
        val seedId = currentTrack?.spotifyTrackId ?: likedList.firstOrNull()?.spotifyTrackId ?: "4cOdK2wGLETKBW3PvgPWqT"
        val collected = LinkedHashMap<String, Track>()
        container.spotifyCatalog.getRecommendedTracks(seedId).getOrNull()?.forEach { collected[it.id] = it }
        container.spotifyCatalog.getTrackRadio(seedId, limit = 25).getOrNull()?.forEach { collected.putIfAbsent(it.id, it) }
        feed = collected.values.toList()
        loading = false
    }

    val active = feed.getOrNull(index)
    val artPalette = rememberArtworkPalette(artworkUrl = active?.artworkUrl)

    AdaptiveMeshBackdrop(
        artworkPalette = artPalette,
        beatEnergy = 0.3f,
        style = settings.playerBackdropStyle,
        modifier = Modifier.fillMaxSize(),
    ) {
        when {
            loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White) }
            active == null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Нет рекомендаций для ленты превью.", color = Color.White, fontSize = 15.sp)
            }
            else -> {
                Row(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
                ) {
                    Column(
                        modifier = Modifier
                            .width(420.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color.Black.copy(alpha = 0.42f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp))
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text("ЛЕНТА ПРЕВЬЮ · ${index + 1} / ${feed.size}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                        ArtworkThumbnail(artworkUrl = active.artworkUrl, size = 280.dp, shape = RoundedCornerShape(16.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(active.title, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                active.displayArtist,
                                fontSize = 14.sp,
                                color = Color.White.copy(alpha = 0.8f),
                                modifier = Modifier.clickable { active.spotifyArtistId?.let(onOpenArtist) },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            SpotifyPrimaryPillButton(
                                text = "Слушать",
                                icon = Icons.Default.PlayArrow,
                                onClick = { container.playFromList(feed, index, contextTitle = "Лента превью") },
                            )
                            SpotifyAddCircleButton(
                                saved = active.id in likedIds || active.liked,
                                onClick = { container.toggleLike(active) },
                                size = 32.dp,
                            )
                            IconButton(onClick = {
                                container.queueController.addToQueue(active)
                                container.showToast("Добавлено в очередь")
                            }) {
                                Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "В очередь", tint = Color.White)
                            }
                            IconButton(onClick = { container.startSongRadio(active) }) {
                                Icon(Icons.Default.Radio, contentDescription = "Моя волна", tint = Color.White)
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconButton(
                            enabled = index > 0,
                            onClick = {
                                index = (index - 1).coerceAtLeast(0)
                                feed.getOrNull(index)?.let { container.playFromList(listOf(it), 0, contextTitle = "Лента превью") }
                            },
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)),
                        ) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Предыдущий", tint = Color.White)
                        }
                        IconButton(
                            enabled = index < feed.lastIndex,
                            onClick = {
                                index = (index + 1).coerceAtMost(feed.lastIndex)
                                feed.getOrNull(index)?.let { container.playFromList(listOf(it), 0, contextTitle = "Лента превью") }
                            },
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)),
                        ) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Следующий", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiPlaylistBuilderScreen(
    container: AppContainer,
    onPlaylistCreated: (String, Boolean) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val authState by container.spotifyAuthState.collectAsState()
    val vibes = listOf(
        "Фокус и кодинг" to "synthwave ambient focus",
        "Ночной драйв" to "night drive electronic",
        "Тренировка" to "workout phonk edm",
        "Спокойный вечер" to "lo-fi chill acoustic",
        "Вечеринка" to "dance pop hits",
        "Инди-находки" to "indie alternative rock",
    )
    var prompt by remember { mutableStateOf(vibes.first().second) }
    var mixName by remember { mutableStateOf("Моя волна: ${vibes.first().first}") }
    var count by remember { mutableIntStateOf(20) }
    var generated by remember { mutableStateOf<List<Track>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Default.AutoFixHigh, null, tint = palette.accent, modifier = Modifier.size(28.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Моя волна", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary)
                Text("Персональная подборка похожей музыки по настроению, треку, альбому или исполнителю", fontSize = 13.sp, color = palette.textSecondary)
            }
            SpotifyPrimaryPillButton(
                text = "Запустить мою волну",
                icon = Icons.Default.PlayArrow,
                onClick = container::startPersonalWave,
            )
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            vibes.forEach { (label, seed) ->
                SpotifyPillChip(
                    label = label,
                    selected = prompt == seed,
                    onClick = {
                        prompt = seed
                        mixName = "Моя волна: $label"
                    },
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("Настроение, жанр или артист") },
                singleLine = true,
                modifier = Modifier.weight(1f).trackTextInputFocus(),
            )
            listOf(15, 20, 30).forEach { n ->
                SpotifyPillChip(label = "$n трек.", selected = count == n, onClick = { count = n })
            }
            SpotifyPrimaryPillButton(
                text = if (busy) "Сборка…" else "Сгенерировать",
                enabled = prompt.isNotBlank() && !busy,
                onClick = {
                    busy = true
                    container.scope.launch {
                        container.generateVibePlaylist(prompt, count)
                            .onSuccess { generated = it }
                            .onFailure { container.showToast("Ошибка генерации: ${it.message}") }
                        busy = false
                    }
                },
            )
        }

        if (generated.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Готово: ${generated.size} трек.", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpotifyPrimaryPillButton(
                        text = "Запустить волну",
                        icon = Icons.Default.PlayArrow,
                        onClick = { container.playFromList(generated, 0, contextTitle = mixName) },
                    )
                    SpotifyOutlinedPillButton(
                        text = if (authState.isSignedIn) "Сохранить в Spotify" else "Сохранить локально",
                        onClick = {
                            container.scope.launch {
                                if (authState.isSignedIn) {
                                    container.createSpotifyPlaylist(mixName).onSuccess { created ->
                                        val sids = generated.mapNotNull { it.spotifyTrackId }
                                        container.addTracksToSpotifyPlaylist(created.id, sids)
                                        onPlaylistCreated(created.id, true)
                                    }
                                } else {
                                    val created = container.libraryRepository.createPlaylist(mixName)
                                    generated.forEach { container.libraryRepository.addTrackToPlaylist(created.id, it.id) }
                                    onPlaylistCreated(created.id, false)
                                }
                            }
                        },
                    )
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                itemsIndexed(generated, key = { _, t -> t.id }) { idx, t ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surfaceRaised)
                            .clickable { container.playFromList(generated, idx, contextTitle = mixName) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ArtworkThumbnail(artworkUrl = t.artworkUrl, size = 40.dp, shape = RoundedCornerShape(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(t.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(t.displayArtist, fontSize = 11.sp, color = palette.textSecondary, maxLines = 1)
                        }
                        IconButton(onClick = { generated = generated.filterNot { it.id == t.id } }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Убрать", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}
