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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.domain.model.LyricLine
import com.music.spotui.desktop.domain.model.LyricWord
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.LyricsSyncType
import com.music.spotui.desktop.domain.model.PlaybackSnapshot
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import kotlinx.coroutines.flow.StateFlow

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
    positionMs: Long = 0L,
    playbackSnapshotFlow: StateFlow<PlaybackSnapshot>? = null,
    fontScale: Float = 1.0f,
    fullscreen: Boolean = false,
    karaokeMode: Boolean = false,
    backdropColor: Color? = null,
    transparentBackground: Boolean = false,
    accentOverride: Color? = null,
    offsetNudgeMs: Long = 0L,
    onNudgeOffsetMs: ((Long) -> Unit)? = null,
    onReloadLyrics: (() -> Unit)? = null,
    onSeekMs: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val livePosMs = if (playbackSnapshotFlow != null) {
        val snap by playbackSnapshotFlow.collectAsState()
        snap.positionMs
    } else {
        positionMs
    }
    val palette = LocalSpotishitPalette.current
    val listState = rememberLazyListState()
    val useLightTheme = backdropColor != null || transparentBackground
    val highlightAccent = accentOverride ?: palette.accent
    val effectivePosForIndex = livePosMs + offsetNudgeMs
    val activeIdx = lyrics?.activeLineIndexAt(effectivePosForIndex) ?: -1

    LaunchedEffect(activeIdx, karaokeMode) {
        if (activeIdx >= 0) {
            listState.animateScrollToItem(
                index = activeIdx,
                scrollOffset = when {
                    karaokeMode && fullscreen -> -180
                    fullscreen -> -140
                    else -> -90
                },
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
                val effectivePos = livePosMs + lyrics.offsetMs + offsetNudgeMs
                val syncShort = when (lyrics.syncType) {
                    LyricsSyncType.SYLLABLE -> "Пословная"
                    LyricsSyncType.LINE -> "Построчная"
                    LyricsSyncType.PLAIN -> "Текст"
                    LyricsSyncType.NONE -> ""
                }
                val sourcePillText = if (syncShort.isNotEmpty()) "$syncShort · ${lyrics.sourceLabel}" else lyrics.sourceLabel
                var showInfoPanel by remember { mutableStateOf(false) }

                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(
                            horizontal = if (fullscreen) 24.dp else 18.dp,
                            vertical = if (fullscreen) 44.dp else 20.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(
                            when {
                                karaokeMode && fullscreen -> 28.dp
                                fullscreen -> 22.dp
                                else -> 14.dp
                            },
                        ),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxHeight()
                            .widthIn(
                                max = when {
                                    karaokeMode && fullscreen -> 880.dp
                                    fullscreen -> 780.dp
                                    else -> 920.dp
                                },
                            )
                            .fillMaxWidth()
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        0.08f to Color.Black,
                                        0.88f to Color.Black,
                                        1f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            },
                    ) {
                        itemsIndexed(
                            items = lyrics.lines,
                            key = { idx, line -> "${line.timeMs}-$idx" },
                        ) { idx, line ->
                            val isActive = idx == activeIdx
                            val isPast = activeIdx >= 0 && idx < activeIdx
                            val isNext = activeIdx >= 0 && idx == activeIdx + 1
                            if (line.isGap) {
                                if (isActive) {
                                    InstrumentalPauseDots(
                                        accentColor = if (useLightTheme) Color.White else highlightAccent,
                                        dotSize = if (karaokeMode) 12.dp else 9.dp,
                                        dotSpacing = if (karaokeMode) 10.dp else 8.dp,
                                        modifier = Modifier.padding(vertical = 8.dp),
                                    )
                                }
                            } else {
                                LyricLineRow(
                                    line = line,
                                    positionMs = if (isActive && line.isWordSynced) effectivePos else 0L,
                                    isActive = isActive,
                                    isPast = isPast,
                                    isNext = isNext,
                                    isSynced = lyrics.syncType != LyricsSyncType.PLAIN,
                                    fontScale = fontScale,
                                    fullscreen = fullscreen,
                                    karaokeMode = karaokeMode,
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

                    // Floating bottom-right (i) button expanding metadata & sync controls on demand
                    val infoInteraction = remember { MutableInteractionSource() }
                    val infoHovered by infoInteraction.collectIsHoveredAsState()
                    val dividerColor = if (useLightTheme) Color.White.copy(alpha = 0.16f) else palette.outline.copy(alpha = 0.45f)
                    val iconTint = if (useLightTheme) Color.White else palette.textPrimary

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                    ) {
                        AnimatedVisibility(
                            visible = showInfoPanel,
                            enter = fadeIn(tween(160)) + expandHorizontally(
                                expandFrom = Alignment.End,
                                animationSpec = tween(180),
                            ),
                            exit = fadeOut(tween(120)) + shrinkHorizontally(
                                shrinkTowards = Alignment.End,
                                animationSpec = tween(150),
                            ),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (useLightTheme) Color.Black.copy(alpha = 0.46f) else palette.surfaceRaised)
                                    .border(
                                        width = 1.dp,
                                        color = if (useLightTheme) Color.White.copy(alpha = 0.14f) else palette.outline.copy(alpha = 0.4f),
                                        shape = RoundedCornerShape(50),
                                    )
                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = sourcePillText,
                                    color = if (useLightTheme) Color.White.copy(alpha = 0.78f) else palette.textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                                if (onNudgeOffsetMs != null && lyrics.syncType != LyricsSyncType.PLAIN) {
                                    Box(modifier = Modifier.width(1.dp).height(14.dp).background(dividerColor))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(onClick = { onNudgeOffsetMs(-250L) }, modifier = Modifier.size(22.dp)) {
                                            Icon(Icons.Default.Remove, contentDescription = "Раньше -250мс", tint = iconTint, modifier = Modifier.size(14.dp))
                                        }
                                        Text(
                                            text = if (offsetNudgeMs == 0L) "0 мс" else "%+d мс".format(offsetNudgeMs),
                                            fontSize = 11.sp,
                                            color = iconTint,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 4.dp),
                                        )
                                        IconButton(onClick = { onNudgeOffsetMs(250L) }, modifier = Modifier.size(22.dp)) {
                                            Icon(Icons.Default.Add, contentDescription = "Позже +250мс", tint = iconTint, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                                if (onReloadLyrics != null) {
                                    Box(modifier = Modifier.width(1.dp).height(14.dp).background(dividerColor))
                                    IconButton(onClick = onReloadLyrics, modifier = Modifier.size(24.dp)) {
                                        Icon(Icons.Default.Refresh, contentDescription = "Обновить текст", tint = iconTint, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    if (useLightTheme) {
                                        Color.White.copy(alpha = if (showInfoPanel || infoHovered) 0.18f else 0.08f)
                                    } else {
                                        if (showInfoPanel || infoHovered) palette.surfaceRaised else palette.surfaceSoft
                                    },
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (useLightTheme) {
                                        Color.White.copy(alpha = if (showInfoPanel) 0.24f else 0.14f)
                                    } else {
                                        palette.outline.copy(alpha = 0.35f)
                                    },
                                    shape = CircleShape,
                                )
                                .hoverable(infoInteraction)
                                .clickable { showInfoPanel = !showInfoPanel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = "Сведения и синхронизация текста",
                                tint = if (useLightTheme) {
                                    Color.White.copy(alpha = if (showInfoPanel || infoHovered) 0.95f else 0.68f)
                                } else {
                                    palette.textPrimary
                                },
                                modifier = Modifier.size(17.dp),
                            )
                            if (offsetNudgeMs != 0L && !showInfoPanel) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(5.dp)
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(highlightAccent),
                                )
                            }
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
    isNext: Boolean = false,
    isSynced: Boolean,
    fontScale: Float,
    fullscreen: Boolean = false,
    karaokeMode: Boolean = false,
    useWhiteTheme: Boolean = false,
    accentColor: Color = Color(0xFF1ED760),
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val alpha by animateFloatAsState(
        targetValue = when {
            !isSynced -> 0.88f
            isActive -> 1.0f
            karaokeMode && isNext -> 0.64f
            karaokeMode && isPast -> 0.24f
            karaokeMode -> 0.38f
            isPast -> 0.35f
            else -> 0.55f
        },
        animationSpec = tween(260, easing = FastOutSlowInEasing),
    )
    val scale by animateFloatAsState(
        targetValue = if (isActive) 1.02f else 1.0f,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
    )
    val alignment = if (line.alignEnd) Alignment.End else Alignment.Start
    val targetFontSp = when {
        karaokeMode && isActive -> if (fullscreen) 44f else 34f
        karaokeMode -> if (fullscreen) 21f else 17f
        isActive -> if (fullscreen) 30f else 22f
        else -> if (fullscreen) 24f else 19f
    } * fontScale
    val animatedFontSp by animateFloatAsState(
        targetValue = targetFontSp,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
    )
    val fontSize = animatedFontSp.sp
    val lineHeight = (animatedFontSp * if (karaokeMode && isActive) 1.24f else 1.38f).sp
    val activeWeight = if (karaokeMode && isActive) FontWeight.ExtraBold else FontWeight.Bold
    val subScale = if (fullscreen) fontScale * 1.25f else fontScale
    val lineShadow = if (useWhiteTheme) {
        Shadow(
            color = Color.Black.copy(alpha = if (isActive) 0.75f else 0.60f),
            offset = Offset(0f, if (isActive) 2.5f else 1.5f),
            blurRadius = when {
                isActive && karaokeMode -> 14f
                isActive -> 10f
                else -> 8f
            },
        )
    } else null
    val subShadow = if (useWhiteTheme) {
        Shadow(
            color = Color.Black.copy(alpha = 0.65f),
            offset = Offset(0f, 1.5f),
            blurRadius = 6f,
        )
    } else null

    Column(
        horizontalAlignment = alignment,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = isSynced, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .graphicsLayer {
                transformOrigin = TransformOrigin(if (line.alignEnd) 1f else 0f, 0.5f)
                this.alpha = alpha
                this.scaleX = scale
                this.scaleY = scale
            },
    ) {
        if (line.isWordSynced && isActive) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(
                    if (karaokeMode && isActive) 10.dp else 6.dp,
                    if (line.alignEnd) Alignment.End else Alignment.Start,
                ),
                verticalArrangement = Arrangement.spacedBy(if (karaokeMode && isActive) 6.dp else 4.dp),
            ) {
                line.words.forEach { word ->
                    SweptLyricWord(
                        word = word,
                        positionMs = positionMs,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        fontWeight = activeWeight,
                        liftAmountPx = if (karaokeMode && isActive) 4f else 2.5f,
                        activeColor = Color.White,
                        glowColor = if (useWhiteTheme) accentColor else palette.accent,
                        unsungColor = if (useWhiteTheme) Color.White.copy(alpha = 0.45f) else palette.textSecondary.copy(alpha = 0.55f),
                        shadow = lineShadow,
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
                fontWeight = if (isActive) activeWeight else FontWeight.SemiBold,
                textAlign = if (line.alignEnd) TextAlign.End else TextAlign.Start,
                style = TextStyle(shadow = lineShadow),
            )
        }

        // Optional translation line (e.g., from NetEase ytlrc / tlyric)
        line.translation?.takeIf { it.isNotBlank() }?.let { trans ->
            Spacer(Modifier.height(3.dp))
            Text(
                text = trans,
                color = (if (useWhiteTheme) Color.White else palette.textSecondary).copy(alpha = if (isActive) 0.78f else 0.42f),
                fontSize = ((if (karaokeMode && isActive) 16f else 13.5f) * subScale).sp,
                fontWeight = FontWeight.Medium,
                textAlign = if (line.alignEnd) TextAlign.End else TextAlign.Start,
                style = TextStyle(shadow = subShadow),
            )
        }

        // Backing vocal line (e.g. TTML ttm:role="x-bg")
        line.background?.let { bg ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = "(${bg.text})",
                color = (if (useWhiteTheme) Color.White else palette.accent).copy(alpha = if (isActive) 0.85f else 0.45f),
                fontSize = ((if (karaokeMode && isActive) 17f else 14f) * subScale).sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(shadow = subShadow),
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
    fontSize: TextUnit,
    lineHeight: TextUnit,
    fontWeight: FontWeight = FontWeight.Bold,
    liftAmountPx: Float = 2.5f,
    activeColor: Color,
    glowColor: Color,
    unsungColor: Color,
    shadow: Shadow? = null,
) {
    val progress = word.progressAt(positionMs)
    val isSingingNow = progress in 0.01f..0.99f
    val liftPx = if (isSingingNow) -liftAmountPx * kotlin.math.sin(progress * Math.PI).toFloat() else 0f

    Box(
        modifier = Modifier.graphicsLayer {
            translationY = liftPx
        },
    ) {
        // Base unsung layer carries the drop shadow so the clipped sweep never creates a hard shadow seam
        Text(
            text = word.text,
            color = unsungColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight,
            style = TextStyle(shadow = shadow),
        )
        // Left-to-right swept lit layer
        if (progress > 0f) {
            Text(
                text = word.text,
                color = if (isSingingNow) glowColor else activeColor,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = fontWeight,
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
private fun InstrumentalPauseDots(
    accentColor: Color,
    dotSize: Dp = 9.dp,
    dotSpacing: Dp = 8.dp,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition()
    Row(
        horizontalArrangement = Arrangement.spacedBy(dotSpacing),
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
                    .size(dotSize)
                    .shadow(
                        elevation = 4.dp,
                        shape = CircleShape,
                        clip = false,
                        ambientColor = Color.Black,
                        spotColor = Color.Black,
                    )
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = pulse)),
            )
        }
    }
}
