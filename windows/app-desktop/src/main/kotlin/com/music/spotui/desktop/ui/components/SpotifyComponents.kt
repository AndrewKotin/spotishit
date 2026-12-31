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

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.theme.LocalSpotishitStyle
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks whether any text field currently has keyboard focus so single-letter
 * global playback shortcuts (Space, M, L, arrows) do not hijack typing.
 */
class TextInputFocusGuard {
    private val activeCount = AtomicInteger(0)

    val isTextInputFocused: Boolean
        get() = activeCount.get() > 0

    fun setFocused(wasFocused: Boolean, isFocused: Boolean) {
        if (!wasFocused && isFocused) {
            activeCount.incrementAndGet()
        } else if (wasFocused && !isFocused) {
            activeCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        }
    }
}

val LocalTextInputFocusGuard = staticCompositionLocalOf { TextInputFocusGuard() }

fun Modifier.trackTextInputFocus(): Modifier = composed {
    val guard = LocalTextInputFocusGuard.current
    var focused by remember { mutableStateOf(false) }

    DisposableEffect(guard) {
        onDispose {
            if (focused) {
                guard.setFocused(wasFocused = true, isFocused = false)
                focused = false
            }
        }
    }

    this.onFocusChanged { state ->
        val next = state.isFocused
        if (next != focused) {
            guard.setFocused(wasFocused = focused, isFocused = next)
            focused = next
        }
    }
}

/**
 * Spotify-style slim interactive slider (seekbar & volume).
 * Uses `rememberUpdatedState` so callbacks never capture stale track durations across changes.
 */
@Composable
fun SpotifySlimSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: ((Float) -> Unit)? = null,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(value.coerceIn(0f, 1f)) }

    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)

    val activeFraction = if (dragging) dragFraction else value.coerceIn(0f, 1f)
    val highlighted = enabled && (hovered || dragging)
    val activeColor = if (highlighted) palette.accent else palette.textPrimary
    val inactiveColor = if (palette.isDark) Color(0xFF4D4D4D) else palette.outline

    Canvas(
        modifier = modifier
            .height(16.dp)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val frac = (offset.x / w).coerceIn(0f, 1f)
                    currentOnChange(frac)
                    currentOnFinished?.invoke(frac)
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        dragFraction = (offset.x / w).coerceIn(0f, 1f)
                        currentOnChange(dragFraction)
                    },
                    onDragEnd = {
                        dragging = false
                        currentOnFinished?.invoke(dragFraction)
                    },
                    onDragCancel = {
                        dragging = false
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        dragFraction = (change.position.x / w).coerceIn(0f, 1f)
                        currentOnChange(dragFraction)
                    },
                )
            },
    ) {
        val trackHeight = 4.dp.toPx()
        val cy = size.height / 2f
        val top = cy - trackHeight / 2f
        val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

        drawRoundRect(
            color = inactiveColor,
            topLeft = Offset(0f, top),
            size = Size(size.width, trackHeight),
            cornerRadius = radius,
        )

        val activeWidth = (size.width * activeFraction).coerceIn(0f, size.width)
        if (activeWidth > 0f) {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(0f, top),
                size = Size(activeWidth, trackHeight),
                cornerRadius = radius,
            )
        }

        if (highlighted) {
            val thumbRadius = 6.dp.toPx()
            val thumbX = activeWidth.coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius))
            drawCircle(
                color = palette.textPrimary,
                radius = thumbRadius,
                center = Offset(thumbX, cy),
            )
        }
    }
}

/**
 * Spotify pill filter chip (`Все`, `Музыка`, `Плейлисты`, `Исполнители`).
 */
@Composable
fun SpotifyPillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val chipShape = RoundedCornerShape(style.controlRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val bgColor = when {
        selected -> palette.textPrimary
        style.isGlass && hovered -> palette.outline.copy(alpha = if (palette.isDark) 0.70f else 0.85f)
        style.isGlass -> palette.surfaceSoft.copy(alpha = if (palette.isDark) 0.55f else 0.72f)
        hovered -> palette.outline
        else -> palette.surfaceSoft
    }
    val textColor = if (selected) palette.background else palette.textPrimary

    Box(
        modifier = modifier
            .height(32.dp)
            .clip(chipShape)
            .background(bgColor)
            .then(
                if (style.isGlass && !selected) {
                    Modifier.border(
                        width = 1.dp,
                        color = if (palette.isDark) Color.White.copy(alpha = 0.16f) else palette.outline,
                        shape = chipShape,
                    )
                } else Modifier,
            )
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
        )
    }
}

/**
 * Solid Spotify Green (`#1ED760`) circular Play/Pause FAB.
 */
@Composable
fun SpotifyPlayFab(
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val bg = if (hovered) palette.accent.copy(alpha = 0.88f) else palette.accent

    Box(
        modifier = modifier
            .size(size)
            .shadow(8.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(CircleShape)
            .background(bg)
            .hoverable(interactionSource)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isPlaying) "Пауза" else "Воспроизвести",
            tint = if (palette.isDark) Color.Black else Color.White,
            modifier = Modifier.size(size * 0.52f),
        )
    }
}

/**
 * Circular `+` / green checkmark button matching Spotify's Like / Add-to-library control.
 */
@Composable
fun SpotifyAddCircleButton(
    saved: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    val palette = LocalSpotishitPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val strokeColor = if (hovered) palette.textPrimary else palette.textSecondary
    val checkColor = if (palette.isDark) Color.Black else Color.White

    Box(
        modifier = modifier
            .size(size)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val minDim = minOf(this.size.width, this.size.height)
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f

            if (saved) {
                val r = minDim / 2f
                drawCircle(color = palette.accent, radius = r, center = Offset(cx, cy))
                val checkPath = Path().apply {
                    moveTo(cx - r * 0.42f, cy + r * 0.02f)
                    lineTo(cx - r * 0.10f, cy + r * 0.34f)
                    lineTo(cx + r * 0.44f, cy - r * 0.30f)
                }
                drawPath(
                    path = checkPath,
                    color = checkColor,
                    style = Stroke(
                        width = (minDim * 0.115f).coerceAtLeast(1.8f),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            } else {
                val strokeW = (minDim * 0.092f).coerceAtLeast(1.5f)
                val r = (minDim - strokeW) / 2f
                drawCircle(
                    color = strokeColor,
                    radius = r,
                    center = Offset(cx, cy),
                    style = Stroke(width = strokeW),
                )
                val arm = r * 0.48f
                drawLine(
                    color = strokeColor,
                    start = Offset(cx - arm, cy),
                    end = Offset(cx + arm, cy),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = strokeColor,
                    start = Offset(cx, cy - arm),
                    end = Offset(cx, cy + arm),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/**
 * Triggers [onRightClick] when the user presses the secondary (right) mouse button,
 * without restarting the pointerInput coroutine on recomposition.
 */
fun Modifier.onRightClick(onRightClick: () -> Unit): Modifier = composed {
    val currentCallback by rememberUpdatedState(onRightClick)
    this.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    currentCallback()
                }
            }
        }
    }
}

/**
 * Triggers [onRightClick] with the local pointer position on secondary (right) mouse press.
 */
fun Modifier.onRightClickAt(onRightClick: (Offset) -> Unit): Modifier = composed {
    val currentCallback by rememberUpdatedState(onRightClick)
    this.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    val pos = event.changes.firstOrNull()?.position ?: Offset.Zero
                    event.changes.forEach { it.consume() }
                    currentCallback(pos)
                }
            }
        }
    }
}

/**
 * Standard Spotify shelf card (transparent at rest, `surfaceRaised` on hover,
 * bottom-right green Play button revealed on hover, optional right-click context menu).
 */
@Composable
fun SpotifyCard(
    title: String,
    subtitle: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    circular: Boolean = false,
    onPlayClick: (() -> Unit)? = null,
    artworkSize: Dp = 152.dp,
    onHoverChange: ((Boolean) -> Unit)? = null,
    contextMenuItems: List<Pair<String, () -> Unit>> = emptyList(),
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val cardShape = RoundedCornerShape(style.cardRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var hoverInitialized by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(hovered) {
        if (hoverInitialized || hovered) {
            hoverInitialized = true
            onHoverChange?.invoke(hovered)
        }
    }

    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .width(artworkSize + 24.dp)
                .clip(cardShape)
                .background(
                    when {
                        hovered && style.isGlass -> palette.surfaceRaised.copy(alpha = if (palette.isDark) 0.62f else 0.78f)
                        hovered -> palette.surfaceRaised
                        else -> Color.Transparent
                    },
                )
                .then(
                    if (style.isGlass && hovered) {
                        Modifier.border(
                            width = 1.dp,
                            color = if (palette.isDark) Color.White.copy(alpha = 0.16f) else palette.outline,
                            shape = cardShape,
                        )
                    } else Modifier,
                )
                .hoverable(interactionSource)
                .then(if (contextMenuItems.isNotEmpty()) Modifier.onRightClick { menuOpen = true } else Modifier)
                .clickable(onClick = onClick)
                .padding(12.dp),
        ) {
            Box(modifier = Modifier.size(artworkSize)) {
                ArtworkThumbnail(
                    artworkUrl = imageUrl,
                    size = artworkSize,
                    shape = if (circular) CircleShape else RoundedCornerShape(style.artworkRadius),
                )
                if (onPlayClick != null) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = hovered,
                        enter = fadeIn() + scaleIn(initialScale = 0.85f),
                        exit = fadeOut() + scaleOut(targetScale = 0.85f),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    ) {
                        SpotifyPlayFab(isPlaying = false, onClick = onPlayClick, size = 44.dp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = palette.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (contextMenuItems.isNotEmpty()) {
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = palette.surfaceRaised,
            ) {
                contextMenuItems.forEach { (label, action) ->
                    DropdownMenuItem(
                        text = { Text(label, color = palette.textPrimary, fontSize = 13.sp) },
                        onClick = {
                            menuOpen = false
                            action()
                        },
                    )
                }
            }
        }
    }
}

/**
 * Spotify Home quick-access horizontal tile (`56.dp` tall, flush cover art, right hover Play FAB,
 * optional hover callback & right-click context menu).
 */
@Composable
fun SpotifyQuickTile(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    imageUrl: String? = null,
    iconFallback: ImageVector? = null,
    gradientBg: Brush? = null,
    onPlayClick: (() -> Unit)? = null,
    onHoverChange: ((Boolean) -> Unit)? = null,
    contextMenuItems: List<Pair<String, () -> Unit>> = emptyList(),
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val tileRadius = style.artworkRadius.coerceAtLeast(2.dp)
    val tileShape = RoundedCornerShape(tileRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var hoverInitialized by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(hovered) {
        if (hoverInitialized || hovered) {
            hoverInitialized = true
            onHoverChange?.invoke(hovered)
        }
    }

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(tileShape)
                .background(
                    when {
                        hovered && style.isGlass -> palette.surfaceRaised.copy(alpha = if (palette.isDark) 0.65f else 0.82f)
                        hovered -> palette.surfaceRaised
                        style.isGlass -> palette.surfaceSoft.copy(alpha = if (palette.isDark) 0.50f else 0.68f)
                        else -> palette.surfaceSoft.copy(alpha = 0.78f)
                    },
                )
                .then(
                    if (style.isGlass) {
                        Modifier.border(
                            width = 1.dp,
                            color = if (palette.isDark) Color.White.copy(alpha = 0.14f) else palette.outline.copy(alpha = 0.55f),
                            shape = tileShape,
                        )
                    } else Modifier,
                )
                .hoverable(interactionSource)
                .then(if (contextMenuItems.isNotEmpty()) Modifier.onRightClick { menuOpen = true } else Modifier)
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (gradientBg != null && iconFallback != null) {
                Box(
                    modifier = Modifier.size(56.dp).background(gradientBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(iconFallback, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
            } else {
                ArtworkThumbnail(
                    artworkUrl = imageUrl,
                    size = 56.dp,
                    shape = RoundedCornerShape(topStart = tileRadius, bottomStart = tileRadius),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
                maxLines = 2,
                lineHeight = 17.sp,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(modifier = Modifier.padding(end = 8.dp), contentAlignment = Alignment.Center) {
                if (onPlayClick != null) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = hovered,
                        enter = fadeIn() + scaleIn(initialScale = 0.85f),
                        exit = fadeOut() + scaleOut(targetScale = 0.85f),
                    ) {
                        SpotifyPlayFab(isPlaying = false, onClick = onPlayClick, size = 38.dp)
                    }
                }
            }
        }

        if (contextMenuItems.isNotEmpty()) {
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = palette.surfaceRaised,
            ) {
                contextMenuItems.forEach { (label, action) ->
                    DropdownMenuItem(
                        text = { Text(label, color = palette.textPrimary, fontSize = 13.sp) },
                        onClick = {
                            menuOpen = false
                            action()
                        },
                    )
                }
            }
        }
    }
}

/** Formats large listener counts with non-breaking spaces, e.g. `11 088 245`. */
fun formatCompactNumber(value: Long): String {
    val digits = value.toString()
    val sb = StringBuilder()
    var count = 0
    for (i in digits.length - 1 downTo 0) {
        if (count > 0 && count % 3 == 0) sb.append('\u00A0')
        sb.append(digits[i])
        count++
    }
    return sb.reverse().toString()
}
