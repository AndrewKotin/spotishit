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
import com.music.spotui.desktop.domain.model.PlayerBackdropStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * GPU-accelerated adaptive backdrop driven by the active album cover's [ArtworkPalette],
 * user-selected [PlayerBackdropStyle], and subtle real-time [beatEnergy].
 */
@Composable
fun AdaptiveMeshBackdrop(
    artworkPalette: ArtworkPalette,
    beatEnergy: Float = 0f,
    style: PlayerBackdropStyle = PlayerBackdropStyle.ADAPTIVE_MESH,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val energy = beatEnergy.coerceIn(0f, 1f)
    val needsAnim = style == PlayerBackdropStyle.ADAPTIVE_MESH || style == PlayerBackdropStyle.RADIAL_GLOW
    val transition = if (needsAnim) rememberInfiniteTransition() else null
    val phaseA = if (transition != null) {
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 14_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
        )
        animated
    } else 0f
    val phaseB = if (transition != null) {
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 19_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
        )
        animated
    } else 0f

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val maxDim = max(size.width, size.height).coerceAtLeast(1f)
            val pulseScale = 1f + energy * 0.14f

            when (style) {
                PlayerBackdropStyle.ADAPTIVE_MESH -> {
                    drawRect(Color(0xFF09090C))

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

                PlayerBackdropStyle.RADIAL_GLOW -> {
                    drawRect(Color(0xFF09090C))
                    val center = Offset(size.width * 0.5f, size.height * 0.42f)
                    val radiusPulse = 1f + 0.05f * sin(phaseA) + energy * 0.14f
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                artworkPalette.primary.copy(alpha = 0.88f),
                                artworkPalette.accent.copy(alpha = 0.30f + energy * 0.14f),
                                artworkPalette.secondary.copy(alpha = 0.16f),
                                Color.Transparent,
                            ),
                            center = center,
                            radius = maxDim * 0.62f * radiusPulse,
                        ),
                    )
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.18f),
                                Color.Black.copy(alpha = 0.10f),
                                Color.Black.copy(alpha = 0.62f),
                            ),
                        ),
                    )
                }

                PlayerBackdropStyle.AMBIENT_GRADIENT -> {
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                artworkPalette.primary.copy(alpha = 0.92f),
                                artworkPalette.secondary.copy(alpha = 0.84f),
                                Color(0xFF0C0C10),
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height),
                        ),
                    )
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.14f),
                                Color.Black.copy(alpha = 0.28f),
                                Color.Black.copy(alpha = 0.64f),
                            ),
                        ),
                    )
                }

                PlayerBackdropStyle.MINIMAL_DARK -> {
                    drawRect(Color(0xFF0D0D10))
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                artworkPalette.primary.copy(alpha = 0.20f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.36f),
                            ),
                        ),
                    )
                }
            }
        }
        content()
    }
}
