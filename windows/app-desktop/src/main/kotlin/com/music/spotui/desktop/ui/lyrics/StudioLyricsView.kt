/*
 * Spotishit - an open music player framework.
 * Copyright (C) 2026 Spotishit contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spotishit and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spotishit is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 *
 * Word-synced highlight, word lift, instrumental pause dots, and duet alignment
 * follow Spotishit Android's StudioLyricsPanel.kt (adapted from BitChord, GPL-3.0).
 */

package com.music.spotui.desktop.ui.lyrics

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.domain.model.LyricLine
import com.music.spotui.desktop.domain.model.LyricWord
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.LyricsSyncType
import com.music.spotui.desktop.theme.LocalSpotishitPalette

/**
 * Word-synced Studio Lyrics panel for Spotishit Desktop:
 * - Smoothly auto-scrolls to the currently sung line
 * - Renders syllable/word-level left-to-right sweep with vertical word lift
 * - Animates three pulsing pause dots during instrumental breaks
 * - Supports duet right-alignment and backing vocals
 * - Click any line to seek playback directly to its timestamp
 */
@Composable
fun StudioLyricsView(
    lyrics: LyricsDocument?,
    loading: Boolean,
    positionMs: Long,
    fontScale: Float = 1.0f,
    fullscreen: Boolean = false,
    backdropColor: Color? = null,
    transparentBackground: Boolean = false,
    accentOverride: Color? = null,
    offsetNudgeMs: Long = 0L,
    onNudgeOffsetMs: ((Long) -> Unit)? = null,
    onReloadLyrics: (() -> Unit)? = null,
    onSeekMs: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val listState = rememberLazyListState()
    val useLightTheme = backdropColor != null || transparentBackground
    val highlightAccent = accentOverride ?: palette.accent
    val effectivePosForIndex = positionMs + offsetNudgeMs
    val activeIdx = lyrics?.activeLineIndexAt(effectivePosForIndex) ?: -1

    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) {
            listState.animateScrollToItem(
                index = activeIdx,
                scrollOffset = if (fullscreen) -180 else -110,
            )
        }
    }

    val backdropBrush = when {
        transparentBackground -> Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
        backdropColor != null -> Brush.verticalGradient(
            colors = listOf(
                backdropColor,
                backdropColor.copy(alpha = 0.65f),
                Color(0xFF121212),
            ),
        )
        else -> Brush.radialGradient(
            colors = listOf(
                palette.accent.copy(alpha = if (fullscreen) 0.16f else 0.08f),
                palette.highlight.copy(alpha = if (fullscreen) 0.08f else 0.03f),
                palette.background.copy(alpha = 0f),
            ),
            center = Offset(300f, 180f),
            radius = if (fullscreen) 950f else 550f,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backdropBrush),
    ) {
        when {
            loading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(
                        color = if (useLightTheme) Color.White else highlightAccent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Поиск пословного текста…",
                        color = if (useLightTheme) Color.White.copy(alpha = 0.85f) else palette.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            lyrics == null || lyrics.isEmpty -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Текст песни не найден",
                        color = if (useLightTheme) Color.White else palette.textPrimary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Положите файл .ttml или .lrc рядом с треком, вшейте теги USLT/LYRICS или установите расширение Orpheon для текстов.",
                        color = if (useLightTheme) Color.White.copy(alpha = 0.72f) else palette.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                    if (onReloadLyrics != null) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable(onClick = onReloadLyrics)
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Text("Повторить поиск", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            else -> {
                val effectivePos = positionMs + lyrics.offsetMs + offsetNudgeMs
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        horizontal = if (fullscreen) 56.dp else 18.dp,
                        vertical = if (fullscreen) 56.dp else 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (fullscreen) 22.dp else 14.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "lyrics-source-header") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        ) {
                            val syncTag = when (lyrics.syncType) {
                                LyricsSyncType.SYLLABLE -> "ПОСЛОВНАЯ СИНХРОНИЗАЦИЯ"
                                LyricsSyncType.LINE -> "ПОСТРОЧНАЯ СИНХРОНИЗАЦИЯ"
                                LyricsSyncType.PLAIN -> "ОБЫЧНЫЙ ТЕКСТ"
                                LyricsSyncType.NONE -> ""
                            }
                            if (syncTag.isNotEmpty()) {
                                Text(
                                    text = syncTag,
                                    color = if (useLightTheme) Color.White else highlightAccent,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (useLightTheme) Color.Black.copy(alpha = 0.28f) else highlightAccent.copy(alpha = 0.14f))
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                            Text(
                                text = "Источник: ${lyrics.sourceLabel}",
                                color = if (useLightTheme) Color.White.copy(alpha = 0.78f) else palette.textSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f),
                            )
                            if (onNudgeOffsetMs != null && lyrics.syncType != LyricsSyncType.PLAIN) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (useLightTheme) Color.Black.copy(alpha = 0.26f) else palette.surfaceSoft)
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                ) {
                                    IconButton(onClick = { onNudgeOffsetMs(-250L) }, modifier = Modifier.size(24.dp)) {
                                        Icon(Icons.Default.Remove, contentDescription = "Раньше -250мс", tint = if (useLightTheme) Color.White else palette.textPrimary, modifier = Modifier.size(14.dp))
                                    }
                                    Text(
                                        text = if (offsetNudgeMs == 0L) "0 мс" else "%+d мс".format(offsetNudgeMs),
                                        fontSize = 11.sp,
                                        color = if (useLightTheme) Color.White else palette.textPrimary,
                                        modifier = Modifier.padding(horizontal = 4.dp),
                                    )
                                    IconButton(onClick = { onNudgeOffsetMs(250L) }, modifier = Modifier.size(24.dp)) {
                                        Icon(Icons.Default.Add, contentDescription = "Позже +250мс", tint = if (useLightTheme) Color.White else palette.textPrimary, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                            if (onReloadLyrics != null) {
                                IconButton(
                                    onClick = onReloadLyrics,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(if (useLightTheme) Color.Black.copy(alpha = 0.26f) else palette.surfaceSoft),
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Обновить текст", tint = if (useLightTheme) Color.White else palette.textPrimary, modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                    }

                    itemsIndexed(
                        items = lyrics.lines,
                        key = { idx, line -> "${line.timeMs}-$idx" },
                    ) { idx, line ->
                        val isActive = idx == activeIdx
                        val isPast = activeIdx >= 0 && idx < activeIdx
                        if (line.isGap) {
                            if (isActive) {
                                InstrumentalPauseDots(
                                    accentColor = if (useLightTheme) Color.White else highlightAccent,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        } else {
                            LyricLineRow(
                                line = line,
                                positionMs = effectivePos,
                                isActive = isActive,
                                isPast = isPast,
                                isSynced = lyrics.syncType != LyricsSyncType.PLAIN,
                                fontScale = fontScale * (if (fullscreen) 1.32f else 1.0f),
                                useWhiteTheme = useLightTheme,
                                accentColor = highlightAccent,
                                onClick = {
                                    if (lyrics.syncType != LyricsSyncType.PLAIN) {
                                        onSeekMs((line.timeMs - lyrics.offsetMs - offsetNudgeMs).coerceAtLeast(0L))
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricLineRow(
    line: LyricLine,
    positionMs: Long,
    isActive: Boolean,
    isPast: Boolean,
    isSynced: Boolean,
    fontScale: Float,
    useWhiteTheme: Boolean = false,
    accentColor: Color = Color(0xFF1ED760),
    onClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val alpha by animateFloatAsState(
        targetValue = when {
            !isSynced -> 0.88f
            isActive -> 1.0f
            isPast -> 0.35f
            else -> 0.55f
        },
        animationSpec = tween(260, easing = FastOutSlowInEasing),
    )
    val scale by animateFloatAsState(
        targetValue = if (isActive) 1.03f else 0.97f,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
    )
    val alignment = if (line.alignEnd) Alignment.End else Alignment.Start
    val fontSize = (20f * fontScale).sp
    val lineHeight = (29f * fontScale).sp

    Column(
        horizontalAlignment = alignment,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = isSynced, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .graphicsLayer {
                this.alpha = alpha
                this.scaleX = scale
                this.scaleY = scale
            },
    ) {
        if (line.isWordSynced && isActive) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, if (line.alignEnd) Alignment.End else Alignment.Start),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                line.words.forEach { word ->
                    SweptLyricWord(
                        word = word,
                        positionMs = positionMs,
                        fontSize = fontSize,
                        activeColor = Color.White,
                        glowColor = if (useWhiteTheme) accentColor else palette.accent,
                        unsungColor = if (useWhiteTheme) Color.White.copy(alpha = 0.45f) else palette.textSecondary.copy(alpha = 0.55f),
                    )
                }
            }
        } else {
            Text(
                text = line.text,
                color = when {
                    useWhiteTheme -> Color.White
                    isActive -> palette.textPrimary
                    else -> palette.textSecondary
                },
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                textAlign = if (line.alignEnd) TextAlign.End else TextAlign.Start,
            )
        }

        // Optional translation line (e.g., from NetEase ytlrc / tlyric)
        line.translation?.takeIf { it.isNotBlank() }?.let { trans ->
            Spacer(Modifier.height(3.dp))
            Text(
                text = trans,
                color = (if (useWhiteTheme) Color.White else palette.textSecondary).copy(alpha = if (isActive) 0.78f else 0.42f),
                fontSize = (13.5f * fontScale).sp,
                fontWeight = FontWeight.Medium,
                textAlign = if (line.alignEnd) TextAlign.End else TextAlign.Start,
            )
        }

        // Backing vocal line (e.g. TTML ttm:role="x-bg")
        line.background?.let { bg ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = "(${bg.text})",
                color = (if (useWhiteTheme) Color.White else palette.accent).copy(alpha = if (isActive) 0.85f else 0.45f),
                fontSize = (14f * fontScale).sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * Draws a single word with a clipped left-to-right sweep overlay and a gentle vertical lift
 * while the word is actively being sung.
 */
@Composable
private fun SweptLyricWord(
    word: LyricWord,
    positionMs: Long,
    fontSize: androidx.compose.ui.unit.TextUnit,
    activeColor: Color,
    glowColor: Color,
    unsungColor: Color,
) {
    val progress = word.progressAt(positionMs)
    val isSingingNow = progress in 0.01f..0.99f
    val liftPx = if (isSingingNow) -2.5f * kotlin.math.sin(progress * Math.PI).toFloat() else 0f

    Box(
        modifier = Modifier.graphicsLayer {
            translationY = liftPx
        },
    ) {
        // Base unsung layer
        Text(
            text = word.text,
            color = unsungColor,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
        )
        // Left-to-right swept lit layer
        if (progress > 0f) {
            Text(
                text = word.text,
                color = if (isSingingNow) glowColor else activeColor,
                fontSize = fontSize,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.drawWithContent {
                    clipRect(right = size.width * progress) {
                        this@drawWithContent.drawContent()
                    }
                },
            )
        }
    }
}

@Composable
private fun InstrumentalPauseDots(accentColor: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition()
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.padding(horizontal = 10.dp),
    ) {
        repeat(3) { idx ->
            val pulse by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 700, delayMillis = idx * 180),
                    repeatMode = RepeatMode.Reverse,
                ),
            )
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = pulse)),
            )
        }
    }
}
