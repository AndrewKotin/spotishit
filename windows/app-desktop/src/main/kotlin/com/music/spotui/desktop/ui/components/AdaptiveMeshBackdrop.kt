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

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * GPU-accelerated animated mesh gradient backdrop driven by the active album cover's
 * [ArtworkPalette] and subtle real-time [beatEnergy] from the audio spectrum analyzer.
 */
@Composable
fun AdaptiveMeshBackdrop(
    artworkPalette: ArtworkPalette,
    beatEnergy: Float = 0f,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val transition = rememberInfiniteTransition()
    val phaseA by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 14_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
    )
    val phaseB by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 19_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
    )
    val energy = beatEnergy.coerceIn(0f, 1f)

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(Color(0xFF09090C))

            val maxDim = max(size.width, size.height).coerceAtLeast(1f)
            val pulseScale = 1f + energy * 0.14f

            // Orb 1: Primary cover tone drifting smoothly across top-left
            val c1 = Offset(
                x = size.width * (0.28f + 0.14f * cos(phaseA)),
                y = size.height * (0.30f + 0.12f * sin(phaseA)),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        artworkPalette.primary.copy(alpha = 0.85f + energy * 0.12f),
                        artworkPalette.primary.copy(alpha = 0.25f),
                        Color.Transparent,
                    ),
                    center = c1,
                    radius = maxDim * 0.68f * pulseScale,
                ),
            )

            // Orb 2: Secondary complementary shadow drifting bottom-right
            val c2 = Offset(
                x = size.width * (0.76f + 0.12f * sin(phaseB)),
                y = size.height * (0.72f + 0.14f * cos(phaseB)),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        artworkPalette.secondary.copy(alpha = 0.90f),
                        artworkPalette.secondary.copy(alpha = 0.30f),
                        Color.Transparent,
                    ),
                    center = c2,
                    radius = maxDim * 0.72f * pulseScale,
                ),
            )

            // Orb 3: Soft vibrant accent highlight near center-right
            val c3 = Offset(
                x = size.width * (0.62f + 0.16f * cos(phaseB + 1.4f)),
                y = size.height * (0.28f + 0.16f * sin(phaseA + 0.9f)),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        artworkPalette.accent.copy(alpha = 0.24f + energy * 0.16f),
                        artworkPalette.accent.copy(alpha = 0.06f),
                        Color.Transparent,
                    ),
                    center = c3,
                    radius = maxDim * 0.48f * pulseScale,
                ),
            )

            // Subtle dark vignette for crisp white typography readability
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.12f),
                        Color.Black.copy(alpha = 0.22f),
                        Color.Black.copy(alpha = 0.56f),
                    ),
                ),
            )
        }
        content()
    }
}
