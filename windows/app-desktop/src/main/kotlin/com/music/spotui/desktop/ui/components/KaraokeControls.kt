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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.audio.karaoke.KaraokeMode
import com.music.spotui.desktop.audio.karaoke.KaraokeState
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import kotlin.math.roundToInt

/**
 * Reusable control strip for real-time AI Karaoke (ONNX UVR-MDX-NET 9482 stem separation).
 * Renders cleanly both over translucent glass backdrops (Lyrics / Fullscreen) and solid cards.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KaraokeControlBar(
    state: KaraokeState,
    onVocalLevelChange: (Float) -> Unit,
    onDisable: () -> Unit,
    onDarkBackdrop: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val bgColor = if (onDarkBackdrop) Color.Black.copy(alpha = 0.42f) else palette.surfaceRaised
    val borderColor = if (onDarkBackdrop) Color.White.copy(alpha = 0.16f) else palette.outline
    val textMain = if (onDarkBackdrop) Color.White else palette.textPrimary
    val textMuted = if (onDarkBackdrop) Color.White.copy(alpha = 0.72f) else palette.textSecondary
    val vocalPct = (state.vocalLevel * 100f).roundToInt()

    val (badgeText, badgeColor) = when (state.mode) {
        KaraokeMode.AI -> "AI MDX-Net" to Color(0xFF1ED760)
        KaraokeMode.PREPARING -> "Подготовка…" to Color(0xFFF5A623)
        KaraokeMode.SIMPLE -> "Базовый" to Color(0xFFF5A623)
        KaraokeMode.OFF -> "Выкл" to textMuted
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Default.Mic, contentDescription = null, tint = badgeColor, modifier = Modifier.size(16.dp))
            Text(
                text = "Караоке",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = textMain,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(badgeColor.copy(alpha = 0.18f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(badgeColor))
                Text(badgeText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = badgeColor)
            }
            if (!state.detail.isNullOrBlank()) {
                Text(
                    text = state.detail!!,
                    fontSize = 11.sp,
                    color = textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            IconButton(onClick = onDisable, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Выключить караоке", tint = textMuted, modifier = Modifier.size(15.dp))
            }
        }

        state.progress?.let { frac ->
            LinearProgressIndicator(
                progress = { frac.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                color = badgeColor,
                trackColor = if (onDarkBackdrop) Color.White.copy(alpha = 0.16f) else palette.surfaceSoft,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Вокал: $vocalPct%",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = textMain,
            )
            SpotifySlimSlider(
                value = state.vocalLevel.coerceIn(0f, 1f),
                onValueChange = onVocalLevelChange,
                modifier = Modifier.weight(1f),
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "Минус 0%" to 0f,
                "Тихо 15%" to 0.15f,
                "Оригинал 100%" to 1f,
            ).forEach { (label, level) ->
                val selected = kotlin.math.abs(state.vocalLevel - level) < 0.03f
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            when {
                                selected -> palette.accent.copy(alpha = if (onDarkBackdrop) 0.85f else 0.22f)
                                onDarkBackdrop -> Color.White.copy(alpha = 0.12f)
                                else -> palette.surfaceSoft
                            },
                        )
                        .clickable { onVocalLevelChange(level) }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (selected && onDarkBackdrop) Color.Black else textMain,
                    )
                }
            }
        }
    }
}
