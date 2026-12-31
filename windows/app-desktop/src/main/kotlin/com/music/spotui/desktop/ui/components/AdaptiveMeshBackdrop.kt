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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.music.spotui.desktop.domain.model.PlayerBackdropStyle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * GPU-accelerated adaptive backdrop driven by the active album cover's [ArtworkPalette],
 * user-selected [PlayerBackdropStyle], optional real-time spectrum [beatEnergyFlow], and
 * optional silent YouTube [videoFrameFlow].
 *
 * High-frequency state (24 fps video frames, 30 Hz spectrum bars, 60 fps orb phases) is
 * isolated inside [BackdropBackgroundLayer] so [content] never recomposes on animation ticks.
 */
@Composable
fun AdaptiveMeshBackdrop(
    artworkPalette: ArtworkPalette,
    beatEnergy: Float = 0f,
    beatEnergyFlow: StateFlow<FloatArray>? = null,
    style: PlayerBackdropStyle = PlayerBackdropStyle.ADAPTIVE_MESH,
    videoFrameFlow: StateFlow<ImageBitmap?>? = null,
    videoDimAlpha: Float = 0.48f,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    Box(modifier = modifier) {
        BackdropBackgroundLayer(
            artworkPalette = artworkPalette,
            staticBeatEnergy = beatEnergy,
            beatEnergyFlow = beatEnergyFlow,
            style = style,
            videoFrameFlow = videoFrameFlow,
            videoDimAlpha = videoDimAlpha,
        )
        content()
    }
}

@Composable
private fun BackdropBackgroundLayer(
    artworkPalette: ArtworkPalette,
    staticBeatEnergy: Float,
    beatEnergyFlow: StateFlow<FloatArray>?,
    style: PlayerBackdropStyle,
    videoFrameFlow: StateFlow<ImageBitmap?>?,
    videoDimAlpha: Float,
) {
    val hasVideo = if (videoFrameFlow != null) {
        val flag by remember(videoFrameFlow) {
            videoFrameFlow.map { it != null }.distinctUntilChanged()
        }.collectAsState(initial = videoFrameFlow.value != null)
        flag
    } else false

    if (hasVideo && videoFrameFlow != null) {
        // When opaque video covers the screen, skip the hidden 60 FPS mesh Canvas entirely
        // and only recompose when video toggles on/off (never on individual video frames).
        VideoBackdropOverlay(videoFrameFlow = videoFrameFlow, dimAlpha = videoDimAlpha)
    } else {
        MeshCanvasLayer(
            artworkPalette = artworkPalette,
            staticBeatEnergy = staticBeatEnergy,
            beatEnergyFlow = beatEnergyFlow,
            style = style,
        )
    }
}

@Composable
private fun MeshCanvasLayer(
    artworkPalette: ArtworkPalette,
    staticBeatEnergy: Float,
    beatEnergyFlow: StateFlow<FloatArray>?,
    style: PlayerBackdropStyle,
) {
    val energy = if (beatEnergyFlow != null) {
        val bars by beatEnergyFlow.collectAsState()
        if (bars.isEmpty()) 0f else bars.take(4).average().toFloat().coerceIn(0f, 1f)
    } else {
        staticBeatEnergy.coerceIn(0f, 1f)
    }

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
}

@Composable
private fun VideoBackdropOverlay(
    videoFrameFlow: StateFlow<ImageBitmap?>,
    dimAlpha: Float,
) {
    val alpha by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(durationMillis = 350),
    )
    // Read frameState.value exclusively inside the Canvas draw lambda so 24 fps ticks
    // skip Compose recomposition/layout completely and only repaint the GPU surface.
    val frameState = videoFrameFlow.collectAsState()
    val scrimBrush = remember(dimAlpha) {
        Brush.verticalGradient(
            colors = listOf(
                Color.Black.copy(alpha = (dimAlpha * 0.80f).coerceIn(0f, 0.9f)),
                Color.Black.copy(alpha = dimAlpha.coerceIn(0f, 0.9f)),
                Color.Black.copy(alpha = (dimAlpha + 0.24f).coerceIn(0f, 0.94f)),
            ),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val frame = frameState.value ?: return@Canvas
            val dstW = size.width.roundToInt().coerceAtLeast(1)
            val dstH = size.height.roundToInt().coerceAtLeast(1)
            val srcW = frame.width
            val srcH = frame.height
            if (srcW <= 0 || srcH <= 0) return@Canvas
            val dstAspect = size.width / size.height.coerceAtLeast(1f)
            val srcAspect = srcW.toFloat() / srcH.toFloat()
            val cropW: Int
            val cropH: Int
            val cropX: Int
            val cropY: Int
            if (srcAspect > dstAspect) {
                cropH = srcH
                cropW = (srcH * dstAspect).roundToInt().coerceIn(1, srcW)
                cropX = (srcW - cropW) / 2
                cropY = 0
            } else {
                cropW = srcW
                cropH = (srcW / dstAspect).roundToInt().coerceIn(1, srcH)
                cropX = 0
                cropY = (srcH - cropH) / 2
            }
            drawImage(
                image = frame,
                srcOffset = IntOffset(cropX, cropY),
                srcSize = IntSize(cropW, cropH),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(dstW, dstH),
                filterQuality = FilterQuality.Low,
            )
        }
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(brush = scrimBrush)
        }
    }
}
