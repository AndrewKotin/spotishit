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

package com.music.spotui.desktop.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import com.music.spotui.desktop.domain.model.PlaybackSnapshot
import com.music.spotui.desktop.domain.model.RepeatMode
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyAddCircleButton
import com.music.spotui.desktop.ui.components.SpotifySlimSlider
import com.music.spotui.desktop.ui.components.rememberArtworkColor
import com.music.spotui.desktop.ui.screens.formatDuration
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window as AwtWindow
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

private const val POPUP_WIDTH_DP = 368
private const val POPUP_HEIGHT_DP = 438

/**
 * Modern dark Windows 11 system-tray flyout mini-player replacing the legacy white AWT PopupMenu.
 *
 * Mount lazily inside `application { ... }` once first opened so subsequent right-clicks feel instant
 * while keeping idle CPU/recomposition overhead at zero when hidden.
 */
@Composable
fun TrayMiniPlayerWindow(
    visible: Boolean,
    anchorScreenX: Int,
    anchorScreenY: Int,
    container: AppContainer,
    onDismiss: () -> Unit,
    onOpenMainWindow: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenAudioStudio: () -> Unit,
    onExit: () -> Unit,
) {
    val windowState = rememberWindowState(size = DpSize(POPUP_WIDTH_DP.dp, POPUP_HEIGHT_DP.dp))
    var openedAtMs by remember { mutableLongStateOf(0L) }

    Window(
        onCloseRequest = onDismiss,
        visible = visible,
        state = windowState,
        title = "Spotishit Tray",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = true,
        onPreviewKeyEvent = { ev ->
            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                onDismiss()
                true
            } else {
                false
            }
        },
    ) {
        LaunchedEffect(window) {
            runCatching { window.type = AwtWindow.Type.UTILITY }
            runCatching { window.background = java.awt.Color(0, 0, 0, 0) }
        }

        DisposableEffect(window, visible) {
            val focusListener = object : WindowFocusListener {
                override fun windowGainedFocus(e: WindowEvent?) = Unit
                override fun windowLostFocus(e: WindowEvent?) {
                    if (visible && System.currentTimeMillis() - openedAtMs > 250L) {
                        SwingUtilities.invokeLater { onDismiss() }
                    }
                }
            }
            window.addWindowFocusListener(focusListener)
            onDispose { window.removeWindowFocusListener(focusListener) }
        }

        LaunchedEffect(visible, anchorScreenX, anchorScreenY) {
            if (visible) {
                openedAtMs = System.currentTimeMillis()
                SwingUtilities.invokeLater {
                    val loc = computePopupLocation(
                        anchorX = anchorScreenX,
                        anchorY = anchorScreenY,
                        popupWidth = window.width.takeIf { it > 0 } ?: POPUP_WIDTH_DP,
                        popupHeight = window.height.takeIf { it > 0 } ?: POPUP_HEIGHT_DP,
                    )
                    window.setLocation(loc.x, loc.y)
                    window.toFront()
                    window.requestFocus()
                    window.requestFocusInWindow()
                }
            }
        }

        if (visible) {
            TrayMiniPlayerCard(
                container = container,
                onDismiss = onDismiss,
                onOpenMainWindow = onOpenMainWindow,
                onOpenLyrics = onOpenLyrics,
                onOpenAudioStudio = onOpenAudioStudio,
                onExit = onExit,
            )
        }
    }
}

private fun computePopupLocation(
    anchorX: Int,
    anchorY: Int,
    popupWidth: Int,
    popupHeight: Int,
): Point {
    val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val toolkit = Toolkit.getDefaultToolkit()
    val targetDevice = ge.screenDevices.firstOrNull { dev ->
        dev.defaultConfiguration.bounds.contains(anchorX, anchorY)
    } ?: ge.defaultScreenDevice
    val gc = targetDevice.defaultConfiguration
    val bounds: Rectangle = gc.bounds
    val insets = toolkit.getScreenInsets(gc)

    val workX = bounds.x + insets.left
    val workY = bounds.y + insets.top
    val workW = bounds.width - insets.left - insets.right
    val workH = bounds.height - insets.top - insets.bottom

    val x = (anchorX - popupWidth / 2).coerceIn(workX + 4, (workX + workW - popupWidth - 4).coerceAtLeast(workX + 4))
    val y = if (anchorY < workY + popupHeight) {
        (workY + 6).coerceAtMost(workY + workH - popupHeight - 4)
    } else {
        (workY + workH - popupHeight - 4).coerceAtLeast(workY + 4)
    }
    return Point(x, y)
}

@Composable
private fun TrayMiniPlayerCard(
    container: AppContainer,
    onDismiss: () -> Unit,
    onOpenMainWindow: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenAudioStudio: () -> Unit,
    onExit: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val snap by container.playbackSnapshot.collectAsState()
    val queue by container.queueState.collectAsState()
    val settings by container.settingsRepository.settings.collectAsState()
    val likedIds by container.likedTrackIds.collectAsState()

    val track = snap.currentTrack
    val isLiked = track?.let { it.id in likedIds || it.liked } ?: false
    val ambient = rememberArtworkColor(
        artworkPath = track?.artworkPath,
        artworkUrl = track?.artworkUrl,
        fallback = if (palette.isDark) Color(0xFF1F3326) else palette.accent.copy(alpha = 0.25f),
    )

    val cardBg = if (palette.isDark) Color(0xF7141417) else palette.surfaceRaised
    val borderColor = if (palette.isDark) Color(0x28FFFFFF) else palette.outline

    Box(modifier = Modifier.fillMaxSize().padding(10.dp)) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .border(1.dp, borderColor, RoundedCornerShape(16.dp)),
            shape = RoundedCornerShape(16.dp),
            color = cardBg,
            shadowElevation = 10.dp,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to ambient.copy(alpha = if (palette.isDark) 0.42f else 0.16f),
                                0.42f to Color.Transparent,
                            ),
                        ),
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    // Header row: Brand + source badge + open icon
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent),
                            )
                            Text(
                                text = "Spotishit",
                                color = palette.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            if (snap.activeSourceLabel.isNotBlank()) {
                                Text(
                                    text = snap.activeSourceLabel,
                                    color = palette.textSecondary,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (palette.isDark) Color(0x1FFFFFFF) else palette.surfaceSoft)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                onOpenMainWindow()
                                onDismiss()
                            },
                            modifier = Modifier.size(26.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Открыть окно",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Now Playing Hero Row
                    if (track != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ArtworkThumbnail(
                                artworkPath = track.artworkPath,
                                artworkUrl = track.artworkUrl,
                                size = 58.dp,
                                shape = RoundedCornerShape(10.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = track.title,
                                    color = palette.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track.displayArtist,
                                    color = palette.textSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (track.displayAlbum.isNotBlank()) {
                                    Text(
                                        text = track.displayAlbum,
                                        color = palette.textSecondary.copy(alpha = 0.7f),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            SpotifyAddCircleButton(
                                saved = isLiked,
                                onClick = { container.toggleLike(track) },
                                size = 26.dp,
                            )
                            IconButton(
                                onClick = { container.shareTrack(track) },
                                modifier = Modifier.size(26.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = "Поделиться ссылкой",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(58.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (palette.isDark) Color(0x18FFFFFF) else palette.surfaceSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Ничего не играет", color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("Выберите трек в Spotishit", color = palette.textSecondary, fontSize = 12.sp)
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // Interactive Seekbar
                    TraySeekbar(
                        snapshot = snap,
                        onSeekToMs = container::seekToMs,
                    )

                    Spacer(Modifier.height(8.dp))

                    // Transport Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { container.queueController.toggleShuffle() },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = "Перемешать",
                                tint = if (queue.shuffleEnabled) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(
                            onClick = container::skipPrevious,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipPrevious,
                                contentDescription = "Предыдущий трек",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(palette.accent)
                                .clickable(onClick = container::togglePlayPause),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (snap.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (snap.isPlaying) "Пауза" else "Воспроизвести",
                                tint = if (palette.isDark) Color.Black else Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        IconButton(
                            onClick = container::skipNext,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = "Следующий трек",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        IconButton(
                            onClick = { container.queueController.cycleRepeatMode() },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = if (queue.repeatMode == RepeatMode.TRACK) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                contentDescription = "Повтор",
                                tint = if (queue.repeatMode != RepeatMode.OFF) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // Volume Row
                    val volume = settings.audio.masterVolume
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(
                            onClick = container::toggleMute,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = when {
                                    volume <= 0.01f -> Icons.AutoMirrored.Filled.VolumeOff
                                    volume < 0.45f -> Icons.AutoMirrored.Filled.VolumeMute
                                    else -> Icons.AutoMirrored.Filled.VolumeUp
                                },
                                contentDescription = "Громкость",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        SpotifySlimSlider(
                            value = volume.coerceIn(0f, 1f),
                            onValueChange = { next ->
                                container.updateAudioConfig { it.copy(masterVolume = next.coerceIn(0f, 1f)) }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${(volume * 100f).roundToInt()}%",
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier.width(34.dp),
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(if (palette.isDark) Color(0x1FFFFFFF) else palette.outline),
                    )
                    Spacer(Modifier.height(6.dp))

                    // Modern Fluent Action Rows
                    TrayActionRow(
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        label = "Открыть Spotishit",
                        onClick = {
                            onOpenMainWindow()
                            onDismiss()
                        },
                    )
                    TrayActionRow(
                        icon = Icons.Default.Lyrics,
                        label = "Текст песни",
                        onClick = {
                            onOpenLyrics()
                            onDismiss()
                        },
                    )
                    TrayActionRow(
                        icon = Icons.Default.Tune,
                        label = "Эквалайзер и DSP",
                        onClick = {
                            onOpenAudioStudio()
                            onDismiss()
                        },
                    )
                    TrayActionRow(
                        icon = Icons.Default.PowerSettingsNew,
                        label = "Выход",
                        accentHover = palette.highlight,
                        onClick = {
                            onDismiss()
                            onExit()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TraySeekbar(
    snapshot: PlaybackSnapshot,
    onSeekToMs: (Long) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val dur = snapshot.durationMs.coerceAtLeast(0L)
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val fraction = if (dragging) {
        dragFraction
    } else if (dur > 0L) {
        (snapshot.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val displayPosMs = if (dragging) (dragFraction * dur).toLong() else snapshot.positionMs

    Column(modifier = Modifier.fillMaxWidth()) {
        SpotifySlimSlider(
            value = fraction,
            onValueChange = { f ->
                dragging = true
                dragFraction = f.coerceIn(0f, 1f)
            },
            onValueChangeFinished = {
                if (dur > 0L) {
                    onSeekToMs((dragFraction * dur).toLong())
                }
                dragging = false
            },
            enabled = dur > 0L,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(formatDuration(displayPosMs), color = palette.textSecondary, fontSize = 10.sp)
            Text(if (dur > 0L) formatDuration(dur) else "—:—", color = palette.textSecondary, fontSize = 10.sp)
        }
    }
}

@Composable
private fun TrayActionRow(
    icon: ImageVector,
    label: String,
    accentHover: Color? = null,
    onClick: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        hovered && accentHover != null -> accentHover.copy(alpha = 0.16f)
        hovered -> if (palette.isDark) Color(0x18FFFFFF) else palette.surfaceSoft
        else -> Color.Transparent
    }
    val fg = when {
        hovered && accentHover != null -> accentHover
        hovered -> palette.textPrimary
        else -> palette.textPrimary.copy(alpha = 0.88f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(33.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (hovered && accentHover != null) accentHover else palette.textSecondary,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
