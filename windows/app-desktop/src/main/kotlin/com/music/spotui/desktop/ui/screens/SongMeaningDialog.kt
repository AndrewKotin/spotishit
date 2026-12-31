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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.lyrics.meaning.MeaningResult
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import java.awt.Desktop
import java.net.URI

/**
 * Displays song description («О песне») and line-by-line annotations fetched from Genius.
 */
@Composable
fun SongMeaningDialog(
    track: Track,
    container: AppContainer,
    onDismiss: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    var result by remember(track.id) { mutableStateOf<MeaningResult?>(null) }

    LaunchedEffect(track.id) {
        result = container.geniusMeaning.lookup(track.title, track.displayArtist)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceRaised,
        shape = RoundedCornerShape(14.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ArtworkThumbnail(
                    artworkPath = track.artworkPath,
                    artworkUrl = track.artworkUrl,
                    size = 44.dp,
                    shape = RoundedCornerShape(6.dp),
                )
                Column {
                    Text(track.title, color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("${track.displayArtist} · Смысл и аннотации Genius", color = palette.textSecondary, fontSize = 12.sp, maxLines = 1)
                }
            }
        },
        text = {
            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 440.dp)) {
                when (val r = result) {
                    null -> {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(color = palette.accent, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                                Text("Поиск разбора на Genius…", color = palette.textSecondary, fontSize = 12.sp)
                            }
                        }
                    }
                    MeaningResult.NotFound -> {
                        Text(
                            "На Genius не нашлось описания для «${track.title}».",
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                    is MeaningResult.Failed -> {
                        Text(
                            "Не удалось загрузить данные Genius: ${r.reason}",
                            color = palette.highlight,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                    is MeaningResult.Found -> {
                        val m = r.meaning
                        Column(
                            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (m.about.isNotBlank()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.surface)
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text("О песне", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                                    Text(m.about, fontSize = 13.sp, lineHeight = 19.sp, color = palette.textPrimary)
                                }
                            }
                            if (m.notes.isNotEmpty()) {
                                Text(
                                    "Аннотации строк (${m.notes.size})",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.textPrimary,
                                )
                                m.notes.take(15).forEach { note ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(palette.surface)
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                "«${note.fragment}»",
                                                fontSize = 12.sp,
                                                fontStyle = FontStyle.Italic,
                                                fontWeight = FontWeight.SemiBold,
                                                color = palette.accent,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (note.verified) {
                                                Icon(Icons.Default.Verified, contentDescription = "Подтверждено", tint = Color(0xFF3D91F4), modifier = Modifier.size(14.dp))
                                            }
                                        }
                                        HorizontalDivider(color = palette.outline.copy(alpha = 0.4f))
                                        Text(note.body, fontSize = 12.sp, lineHeight = 17.sp, color = palette.textPrimary)
                                        if (note.votes > 0) {
                                            Text("Оценка: +${note.votes}", fontSize = 10.sp, color = palette.textSecondary)
                                        }
                                    }
                                }
                            } else if (m.about.isBlank()) {
                                Text("Страница найдена, но текстового описания пока нет.", color = palette.textSecondary, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            SpotifyPrimaryPillButton(text = "Закрыть", onClick = onDismiss)
        },
        dismissButton = {
            val found = result as? MeaningResult.Found
            if (found != null && found.meaning.url.isNotBlank()) {
                TextButton(onClick = {
                    runCatching { Desktop.getDesktop().browse(URI(found.meaning.url)) }
                }) {
                    Icon(Icons.Default.OpenInBrowser, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                    Text("  Genius", color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        },
    )
}
