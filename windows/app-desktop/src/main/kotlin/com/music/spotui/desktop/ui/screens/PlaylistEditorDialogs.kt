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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.state.SleepTimerMode
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.toDesktopTrack
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.components.trackTextInputFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Dialog for editing Spotify playlist name, description, and custom JPEG/PNG cover artwork. */
@Composable
fun EditSpotifyPlaylistDialog(
    playlistId: String,
    initialName: String,
    initialDescription: String,
    currentCoverUrl: String?,
    container: AppContainer,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    var name by remember(playlistId) { mutableStateOf(initialName) }
    var description by remember(playlistId) { mutableStateOf(initialDescription) }
    var pickedCover by remember(playlistId) { mutableStateOf<File?>(null) }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceRaised,
        shape = RoundedCornerShape(14.dp),
        title = { Text("Редактировать плейлист", color = palette.textPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ArtworkThumbnail(
                        artworkPath = pickedCover?.absolutePath,
                        artworkUrl = if (pickedCover == null) currentCoverUrl else null,
                        size = 76.dp,
                        shape = RoundedCornerShape(8.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Обложка плейлиста", fontSize = 12.sp, color = palette.textSecondary)
                        SpotifyOutlinedPillButton(
                            text = "Выбрать фото",
                            icon = Icons.Default.Image,
                            onClick = {
                                container.scope.launch(Dispatchers.IO) {
                                    container.platform.pickFile(
                                        title = "Выберите обложку плейлиста",
                                        filterDescription = "Изображения (*.jpg, *.jpeg, *.png)",
                                        extensions = listOf("jpg", "jpeg", "png"),
                                    )?.let { pickedCover = it }
                                }
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Описание") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                )
            }
        },
        confirmButton = {
            SpotifyPrimaryPillButton(
                text = if (saving) "Сохранение…" else "Сохранить",
                enabled = name.isNotBlank() && !saving,
                onClick = {
                    saving = true
                    container.scope.launch {
                        try {
                            container.editSpotifyPlaylist(playlistId, name, description)
                            pickedCover?.let { file ->
                                container.updateSpotifyPlaylistCover(playlistId, file)
                            }
                            onSaved()
                            onDismiss()
                        } finally {
                            saving = false
                        }
                    }
                },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена", color = palette.textSecondary) }
        },
    )
}

/** Batch-add tracks dialog with live Spotify search. */
@Composable
fun AddTracksToPlaylistDialog(
    playlistId: String,
    playlistName: String,
    container: AppContainer,
    onDismiss: () -> Unit,
    onTracksAdded: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var addedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            results = emptyList()
            return@LaunchedEffect
        }
        delay(300L)
        searching = true
        container.spotifyCatalog.search(q, limit = 20)
            .onSuccess { res ->
                results = res.tracks?.items.orEmpty()
                    .filter { it.id.isNotBlank() }
                    .map { it.toDesktopTrack() }
            }
        searching = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceRaised,
        shape = RoundedCornerShape(14.dp),
        title = { Text("Добавить треки в «$playlistName»", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Найдите трек или исполнителя…") },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = palette.textSecondary) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                )
                Box(modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 340.dp)) {
                    when {
                        searching -> Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = palette.accent, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                        results.isEmpty() -> Text(
                            if (query.trim().length < 2) "Введите минимум 2 символа для поиска." else "Ничего не найдено.",
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(16.dp),
                        )
                        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(results, key = { it.id }) { t ->
                                val sid = t.spotifyTrackId ?: return@items
                                val added = sid in addedIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(palette.surface)
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    ArtworkThumbnail(artworkUrl = t.artworkUrl, size = 38.dp, shape = RoundedCornerShape(4.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(t.title, color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(t.displayArtist, color = palette.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(
                                        enabled = !added,
                                        onClick = {
                                            addedIds = addedIds + sid
                                            container.scope.launch {
                                                container.addTracksToSpotifyPlaylist(playlistId, listOf(sid))
                                                onTracksAdded()
                                            }
                                        },
                                        modifier = Modifier.size(30.dp),
                                    ) {
                                        Icon(
                                            if (added) Icons.Default.Check else Icons.Default.Add,
                                            contentDescription = if (added) "Добавлено" else "Добавить",
                                            tint = if (added) palette.accent else palette.textPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            SpotifyPrimaryPillButton(text = "Готово", onClick = onDismiss)
        },
    )
}

/** Sleep timer picker dialog (5–90 min + end of current track + cancel). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SleepTimerDialog(
    container: AppContainer,
    onDismiss: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val st by container.sleepTimer.state.collectAsState()
    val presets = listOf(5, 10, 15, 30, 45, 60, 90)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceRaised,
        shape = RoundedCornerShape(14.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Bedtime, null, tint = palette.accent, modifier = Modifier.size(22.dp))
                Text("Таймер сна", color = palette.textPrimary, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (st.isActive) {
                    val label = when (st.mode) {
                        SleepTimerMode.END_OF_TRACK -> "Остановка после окончания текущего трека"
                        SleepTimerMode.COUNTDOWN -> "Осталось: ${st.formatBadge()}" + if (st.fadingOut) " (затухание…)" else ""
                        SleepTimerMode.OFF -> ""
                    }
                    Text(label, color = palette.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    Text("Плавное затухание звука за 8 секунд до остановки.", color = palette.textSecondary, fontSize = 12.sp)
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { min ->
                        SpotifyPillChip(
                            label = "$min мин",
                            selected = false,
                            onClick = {
                                container.sleepTimer.startMinutes(min)
                                onDismiss()
                            },
                        )
                    }
                }
                SpotifyOutlinedPillButton(
                    text = "В конце текущего трека",
                    onClick = {
                        container.sleepTimer.startEndOfTrack()
                        onDismiss()
                    },
                )
            }
        },
        confirmButton = {
            if (st.isActive) {
                SpotifyOutlinedPillButton(
                    text = "Отменить таймер",
                    textColor = palette.highlight,
                    onClick = {
                        container.sleepTimer.cancel()
                        onDismiss()
                    },
                )
            } else {
                SpotifyPrimaryPillButton(text = "Закрыть", onClick = onDismiss)
            }
        },
        dismissButton = {
            if (st.isActive) {
                TextButton(onClick = onDismiss) { Text("Закрыть", color = palette.textSecondary) }
            }
        },
    )
}
