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

package com.music.spotui.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.audio.karaoke.KaraokeMode
import com.music.spotui.desktop.audio.karaoke.KaraokeState
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Modern frosted-glass control for real-time AI Karaoke (ONNX UVR-MDX-NET 9482 stem separation).
 * Styled to match Spotishit's monochrome glass transport controls: floating pill on wide lyrics
 * viewports and a sleek rounded card in narrow columns (fullscreen player & right side panel).
 */
@Composable
fun KaraokeControlBar(
    state: KaraokeState,
    onVocalLevelChange: (Float) -> Unit,
    onDisable: () -> Unit,
    onDarkBackdrop: Boolean = false,
    elevatedPopover: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val containerBg = when {
        elevatedPopover -> Color(0xEB15151B)
        onDarkBackdrop -> Color.White.copy(alpha = 0.08f)
        else -> palette.surfaceSoft
    }
    val borderColor = when {
        elevatedPopover -> Color.White.copy(alpha = 0.16f)
        onDarkBackdrop -> Color.White.copy(alpha = 0.13f)
        else -> palette.outline.copy(alpha = 0.35f)
    }
    val dividerColor = if (onDarkBackdrop) Color.White.copy(alpha = 0.14f) else palette.outline.copy(alpha = 0.35f)
    val textMain = if (onDarkBackdrop) Color.White else palette.textPrimary
    val textMuted = if (onDarkBackdrop) Color.White.copy(alpha = 0.62f) else palette.textSecondary
    val segmentTrackBg = if (onDarkBackdrop) Color.Black.copy(alpha = 0.24f) else palette.surface
    val segmentActiveBg = if (onDarkBackdrop) Color.White else palette.textPrimary
    val segmentActiveText = if (onDarkBackdrop) Color(0xFF121212) else palette.background
    val vocalPct = (state.vocalLevel * 100f).roundToInt()

    val (statusLabel, dotColor) = when (state.mode) {
        KaraokeMode.AI -> "AI" to Color(0xFF1ED760)
        KaraokeMode.PREPARING -> "Подготовка" to Color(0xFFF5A623)
        KaraokeMode.SIMPLE -> "Базовый" to Color(0xFFF5A623)
        KaraokeMode.OFF -> "Выкл" to textMuted
    }

    val presets = remember {
        listOf("Минус" to 0f, "Караоке" to 0.10f, "Оригинал" to 1f)
    }

    BoxWithConstraints(modifier = modifier) {
        val isWide = maxWidth >= 680.dp
        if (isWide) {
            val shape = if (state.progress == null) RoundedCornerShape(50) else RoundedCornerShape(16.dp)
            Column(
                modifier = Modifier
                    .wrapContentWidth()
                    .widthIn(max = 860.dp)
                    .then(if (elevatedPopover) Modifier.shadow(18.dp, shape) else Modifier)
                    .clip(shape)
                    .background(containerBg)
                    .border(1.dp, borderColor, shape)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = if (state.mode == KaraokeMode.PREPARING) dotColor else textMain,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "Вокал",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textMain,
                        maxLines = 1,
                    )
                    KaraokeStatusChip(
                        label = statusLabel,
                        dotColor = dotColor,
                        onDarkBackdrop = onDarkBackdrop,
                        textMuted = textMuted,
                    )
                    Box(modifier = Modifier.width(1.dp).height(16.dp).background(dividerColor))
                    KaraokeIconToggle(
                        icon = Icons.Default.MicOff,
                        contentDescription = "Выключить вокал (0%)",
                        active = state.vocalLevel <= 0.03f,
                        onDarkBackdrop = onDarkBackdrop,
                        textMain = textMain,
                        textMuted = textMuted,
                        onClick = { onVocalLevelChange(0f) },
                    )
                    SpotifySlimSlider(
                        value = state.vocalLevel.coerceIn(0f, 1f),
                        onValueChange = onVocalLevelChange,
                        modifier = Modifier.width(168.dp),
                    )
                    KaraokeIconToggle(
                        icon = Icons.Default.Mic,
                        contentDescription = "Полный вокал (100%)",
                        active = state.vocalLevel >= 0.97f,
                        onDarkBackdrop = onDarkBackdrop,
                        textMain = textMain,
                        textMuted = textMuted,
                        onClick = { onVocalLevelChange(1f) },
                    )
                    Text(
                        text = "$vocalPct%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textMain.copy(alpha = 0.85f),
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier.width(34.dp),
                    )
                    KaraokePresetSegmentedControl(
                        vocalLevel = state.vocalLevel,
                        presets = presets,
                        equalWidth = false,
                        onDarkBackdrop = onDarkBackdrop,
                        segmentTrackBg = segmentTrackBg,
                        activeBg = segmentActiveBg,
                        activeText = segmentActiveText,
                        inactiveText = textMuted,
                        onSelect = onVocalLevelChange,
                    )
                    KaraokeCloseButton(
                        onClick = onDisable,
                        onDarkBackdrop = onDarkBackdrop,
                        tint = textMuted,
                    )
                }

                state.progress?.let { frac ->
                    LinearProgressIndicator(
                        progress = { frac.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(2.5.dp).clip(RoundedCornerShape(2.dp)),
                        color = textMain,
                        trackColor = if (onDarkBackdrop) Color.White.copy(alpha = 0.16f) else palette.surface,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (elevatedPopover) Modifier.shadow(18.dp, RoundedCornerShape(16.dp)) else Modifier)
                    .clip(RoundedCornerShape(16.dp))
                    .background(containerBg)
                    .border(1.dp, borderColor, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = if (state.mode == KaraokeMode.PREPARING) dotColor else textMain,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "Вокал",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textMain,
                        maxLines = 1,
                    )
                    KaraokeStatusChip(
                        label = statusLabel,
                        dotColor = dotColor,
                        onDarkBackdrop = onDarkBackdrop,
                        textMuted = textMuted,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "$vocalPct%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textMain.copy(alpha = 0.85f),
                        maxLines = 1,
                    )
                    KaraokeCloseButton(
                        onClick = onDisable,
                        onDarkBackdrop = onDarkBackdrop,
                        tint = textMuted,
                    )
                }

                state.progress?.let { frac ->
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (!state.detail.isNullOrBlank()) {
                            Text(
                                text = state.detail!!,
                                fontSize = 10.sp,
                                color = textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { frac.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(2.5.dp).clip(RoundedCornerShape(2.dp)),
                            color = textMain,
                            trackColor = if (onDarkBackdrop) Color.White.copy(alpha = 0.16f) else palette.surface,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KaraokeIconToggle(
                        icon = Icons.Default.MicOff,
                        contentDescription = "Выключить вокал (0%)",
                        active = state.vocalLevel <= 0.03f,
                        onDarkBackdrop = onDarkBackdrop,
                        textMain = textMain,
                        textMuted = textMuted,
                        onClick = { onVocalLevelChange(0f) },
                    )
                    SpotifySlimSlider(
                        value = state.vocalLevel.coerceIn(0f, 1f),
                        onValueChange = onVocalLevelChange,
                        modifier = Modifier.weight(1f),
                    )
                    KaraokeIconToggle(
                        icon = Icons.Default.Mic,
                        contentDescription = "Полный вокал (100%)",
                        active = state.vocalLevel >= 0.97f,
                        onDarkBackdrop = onDarkBackdrop,
                        textMain = textMain,
                        textMuted = textMuted,
                        onClick = { onVocalLevelChange(1f) },
                    )
                }

                KaraokePresetSegmentedControl(
                    vocalLevel = state.vocalLevel,
                    presets = presets,
                    equalWidth = true,
                    onDarkBackdrop = onDarkBackdrop,
                    segmentTrackBg = segmentTrackBg,
                    activeBg = segmentActiveBg,
                    activeText = segmentActiveText,
                    inactiveText = textMuted,
                    onSelect = onVocalLevelChange,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun KaraokeStatusChip(
    label: String,
    dotColor: Color,
    onDarkBackdrop: Boolean,
    textMuted: Color,
) {
    val palette = LocalSpotishitPalette.current
    val chipBg = if (onDarkBackdrop) Color.White.copy(alpha = 0.09f) else palette.surface
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(chipBg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(dotColor))
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = textMuted,
            maxLines = 1,
        )
    }
}

@Composable
private fun KaraokeCloseButton(
    onClick: () -> Unit,
    onDarkBackdrop: Boolean,
    tint: Color,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val hoverBg = if (onDarkBackdrop) Color.White.copy(alpha = 0.14f) else palette.surfaceRaised

    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(if (hovered) hoverBg else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Выключить караоке",
            tint = if (hovered && onDarkBackdrop) Color.White else tint,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun KaraokeIconToggle(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onDarkBackdrop: Boolean,
    textMain: Color,
    textMuted: Color,
    onClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val hoverBg = if (onDarkBackdrop) Color.White.copy(alpha = 0.14f) else palette.surfaceRaised

    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(if (hovered) hoverBg else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active || hovered) textMain else textMuted,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun KaraokePresetSegmentedControl(
    vocalLevel: Float,
    presets: List<Pair<String, Float>>,
    equalWidth: Boolean,
    onDarkBackdrop: Boolean,
    segmentTrackBg: Color,
    activeBg: Color,
    activeText: Color,
    inactiveText: Color,
    onSelect: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(segmentTrackBg)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        presets.forEach { (label, level) ->
            val selected = abs(vocalLevel - level) < 0.03f
            val interactionSource = remember { MutableInteractionSource() }
            val hovered by interactionSource.collectIsHoveredAsState()
            val targetBg = when {
                selected -> activeBg
                hovered && onDarkBackdrop -> Color.White.copy(alpha = 0.10f)
                hovered -> Color.White.copy(alpha = 0.06f)
                else -> Color.Transparent
            }
            val bg by animateColorAsState(targetValue = targetBg, animationSpec = tween(durationMillis = 160))
            val fg by animateColorAsState(
                targetValue = when {
                    selected -> activeText
                    hovered && onDarkBackdrop -> Color.White
                    else -> inactiveText
                },
                animationSpec = tween(durationMillis = 160),
            )
            val segMod = (if (equalWidth) Modifier.weight(1f) else Modifier)
                .clip(RoundedCornerShape(50))
                .background(bg)
                .hoverable(interactionSource)
                .clickable { onSelect(level) }
                .padding(horizontal = if (equalWidth) 6.dp else 10.dp, vertical = 5.dp)

            Box(modifier = segMod, contentAlignment = Alignment.Center) {
                Text(
                    text = label,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
