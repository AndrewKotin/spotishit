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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ThumbDownOffAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.domain.model.PlaybackSnapshot
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.state.WaveCharacter
import com.music.spotui.desktop.state.WaveMood
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Full-bleed atmospheric «Моя волна» backdrop meant to sit behind the top of [HomeScreen]
 * (extending behind the filter chips and flowing seamlessly underneath the Quick Tiles below).
 */
@Composable
fun MyWaveBackdrop(
    container: AppContainer,
    surfaceColor: Color,
    hoverAccent: Color? = null,
    modifier: Modifier = Modifier,
) {
    val currentTrack by container.currentTrack.collectAsState()
    val contextTitle by container.currentContextTitle.collectAsState()
    val isPlaying by container.isPlaying.collectAsState()
    val activeMood by container.activeWaveMood.collectAsState()

    val track = currentTrack
    val isWaveActive = contextTitle.startsWith("Моя волна") && track != null

    DisposableEffect(isWaveActive && isPlaying) {
        if (isWaveActive && isPlaying) {
            container.audioEngine.acquireSpectrum()
            onDispose { container.audioEngine.releaseSpectrum() }
        } else {
            onDispose {}
        }
    }

    val artPalette = rememberArtworkPalette(
        artworkPath = if (isWaveActive) track?.artworkPath else null,
        artworkUrl = if (isWaveActive) track?.artworkUrl else null,
    )

    val basePrimary = if (isWaveActive) artPalette.primary else Color(activeMood.primaryColor)
    val baseSecondary = if (isWaveActive) artPalette.accent else Color(activeMood.secondaryColor)
    val rawPrimary = if (hoverAccent != null) lerp(basePrimary, hoverAccent, 0.35f) else basePrimary
    val rawSecondary = if (hoverAccent != null) lerp(baseSecondary, hoverAccent, 0.35f) else baseSecondary
    val primaryColor by animateColorAsState(rawPrimary, animationSpec = tween(700))
    val secondaryColor by animateColorAsState(rawSecondary, animationSpec = tween(700))

    MyWaveAnimatedBackground(
        primary = primaryColor,
        secondary = secondaryColor,
        spectrumFlow = if (isWaveActive && isPlaying) container.spectrumBars else null,
        active = isWaveActive && isPlaying,
        surfaceColor = surfaceColor,
        bleedMode = true,
        modifier = modifier,
    )
}

/**
 * Yandex Music-inspired animated «Моя волна» hero stage for the top of [HomeScreen].
 *
 * When [embeddedInBackdrop] is true, the foreground controls float directly over [MyWaveBackdrop]
 * with no card bounds or clipping so the fluid animation extends behind neighboring blocks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyWaveHeroBanner(
    container: AppContainer,
    onOpenArtist: (String) -> Unit,
    onOpenFullscreen: () -> Unit = {},
    embeddedInBackdrop: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val currentTrack by container.currentTrack.collectAsState()
    val contextTitle by container.currentContextTitle.collectAsState()
    val isPlaying by container.isPlaying.collectAsState()
    val likedTrackIds by container.likedTrackIds.collectAsState()
    val activeMood by container.activeWaveMood.collectAsState()
    val activeCharacter by container.activeWaveCharacter.collectAsState()
    val waveLoading by container.waveLoading.collectAsState()
    val isMuted by remember {
        container.playbackSnapshot.map { it.volume <= 0.01f }.distinctUntilChanged()
    }.collectAsState(initial = false)

    val track = currentTrack
    val isWaveActive = contextTitle.startsWith("Моя волна") && track != null
    var tuningExpanded by remember { mutableStateOf(false) }

    if (!embeddedInBackdrop) {
        DisposableEffect(isWaveActive && isPlaying) {
            if (isWaveActive && isPlaying) {
                container.audioEngine.acquireSpectrum()
                onDispose { container.audioEngine.releaseSpectrum() }
            } else {
                onDispose {}
            }
        }
    }

    val shape = RoundedCornerShape(22.dp)
    val textShadow = remember {
        Shadow(color = Color.Black.copy(alpha = 0.45f), offset = Offset(0f, 3f), blurRadius = 18f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (tuningExpanded) 340.dp else 296.dp)
            .then(if (embeddedInBackdrop) Modifier else Modifier.clip(shape)),
    ) {
        if (!embeddedInBackdrop) {
            val artPalette = rememberArtworkPalette(
                artworkPath = if (isWaveActive) track?.artworkPath else null,
                artworkUrl = if (isWaveActive) track?.artworkUrl else null,
            )
            val rawPrimary = if (isWaveActive) artPalette.primary else Color(activeMood.primaryColor)
            val rawSecondary = if (isWaveActive) artPalette.accent else Color(activeMood.secondaryColor)
            val primaryColor by animateColorAsState(rawPrimary, animationSpec = tween(700))
            val secondaryColor by animateColorAsState(rawSecondary, animationSpec = tween(700))
            MyWaveAnimatedBackground(
                primary = primaryColor,
                secondary = secondaryColor,
                spectrumFlow = if (isWaveActive && isPlaying) container.spectrumBars else null,
                active = isWaveActive && isPlaying,
                modifier = Modifier.matchParentSize(),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (tuningExpanded) 340.dp else 296.dp)
                .padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar: centered warm gold label + right «Настроить» glass pill
            Box(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Моя волна",
                    color = Color(0xFFFFD600),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.4f), Offset(0f, 1f), 8f)),
                    modifier = Modifier.align(Alignment.Center),
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = if (tuningExpanded) 0.24f else 0.14f))
                        .clickable { tuningExpanded = !tuningExpanded }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = "Настроить",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Center hero stage
            val activeWaveTrack = if (isWaveActive) track else null
            if (activeWaveTrack != null) {
                val isLiked = activeWaveTrack.id in likedTrackIds
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = activeWaveTrack.artist.ifBlank { activeWaveTrack.title },
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        style = TextStyle(shadow = textShadow),
                        modifier = if (!activeWaveTrack.spotifyArtistId.isNullOrBlank()) {
                            Modifier.clickable { onOpenArtist(activeWaveTrack.spotifyArtistId!!) }
                        } else Modifier,
                    )

                    ArtworkThumbnail(
                        artworkPath = activeWaveTrack.artworkPath,
                        artworkUrl = activeWaveTrack.artworkUrl,
                        size = 56.dp,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .shadow(16.dp, RoundedCornerShape(10.dp), clip = false)
                            .clickable(onClick = onOpenFullscreen),
                    )

                    // Inline translucent control row flanking the progress pill
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WaveCircleIconButton(
                            icon = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isMuted) "Включить звук" else "Выключить звук",
                            active = isMuted,
                            onClick = container::toggleMute,
                        )
                        WaveCircleIconButton(
                            icon = Icons.Default.ThumbDownOffAlt,
                            contentDescription = "Не нравится — пропустить",
                            onClick = { container.dislikeTrack(activeWaveTrack) },
                        )
                        WaveTrackProgressPill(
                            title = activeWaveTrack.title,
                            snapshotFlow = container.playbackSnapshot,
                            trackKey = activeWaveTrack.id,
                            onSeekMs = container::seekToMs,
                            onClickFallback = onOpenFullscreen,
                        )
                        WaveCircleIconButton(
                            icon = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = if (isLiked) "Убрать из любимых" else "Добавить в любимые",
                            active = isLiked,
                            tint = if (isLiked) Color(0xFFFF4D6D) else Color.White,
                            onClick = { container.toggleLike(activeWaveTrack) },
                        )
                        WaveCircleIconButton(
                            icon = Icons.Default.Refresh,
                            contentDescription = "Обновить волну",
                            onClick = { container.startPersonalWave() },
                        )
                    }

                    // Bottom transport buttons
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        WaveTransportIcon(
                            icon = Icons.Default.SkipPrevious,
                            contentDescription = "Предыдущий",
                            onClick = container::skipPrevious,
                        )
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.22f))
                                .clickable { container.togglePlayPause() },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (waveLoading) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Пауза" else "Играть",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                        WaveTransportIcon(
                            icon = Icons.Default.SkipNext,
                            contentDescription = "Следующий",
                            onClick = container::skipNext,
                        )
                    }
                }
            } else {
                // Idle state before launching wave
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Моя волна",
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        style = TextStyle(shadow = textShadow),
                    )
                    val presetSummary = remember(activeMood, activeCharacter) {
                        if (activeMood == WaveMood.ANY && activeCharacter == WaveCharacter.DEFAULT) {
                            "Бесконечный поток музыки под ваш вкус"
                        } else {
                            listOfNotNull(
                                activeCharacter.label.takeIf { activeCharacter != WaveCharacter.DEFAULT },
                                activeMood.label.takeIf { activeMood != WaveMood.ANY },
                            ).joinToString(" · ")
                        }
                    }
                    Text(
                        text = presetSummary,
                        fontSize = 14.sp,
                        color = Color.White.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White)
                            .clickable(enabled = !waveLoading) { container.startPersonalWave() }
                            .padding(horizontal = 26.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (waveLoading) {
                            CircularProgressIndicator(
                                color = Color(0xFF141414),
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color(0xFF141414),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Text(
                            text = if (waveLoading) "Загрузка…" else "Запустить",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF141414),
                        )
                    }
                }
            }

            // Expandable inline mood / character tuning chips
            AnimatedVisibility(
                visible = tuningExpanded,
                enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(180)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Black.copy(alpha = 0.28f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Характер",
                            color = Color.White.copy(alpha = 0.68f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.widthIn(min = 76.dp),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            WaveCharacter.entries.forEach { character ->
                                WaveTuningChip(
                                    label = character.label,
                                    selected = character == activeCharacter,
                                    onClick = {
                                        container.startPersonalWave(mood = activeMood, character = character)
                                    },
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Настроение",
                            color = Color.White.copy(alpha = 0.68f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.widthIn(min = 76.dp),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            WaveMood.entries.forEach { mood ->
                                WaveTuningChip(
                                    label = mood.label,
                                    selected = mood == activeMood,
                                    onClick = {
                                        container.startPersonalWave(mood = mood, character = activeCharacter)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class EmberSeed(
    val xBase: Float,
    val yPhase: Float,
    val driftSpeed: Float,
    val swayAmp: Float,
    val swayFreq: Float,
    val radius: Float,
    val shimmerFreq: Float,
    val layerDepth: Float,
)

@Composable
private fun MyWaveAnimatedBackground(
    primary: Color,
    secondary: Color,
    spectrumFlow: StateFlow<FloatArray>?,
    active: Boolean,
    surfaceColor: Color = Color(0xFF0E0408),
    bleedMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val activeState = rememberUpdatedState(active)
    val spectrumFlowState = rememberUpdatedState(spectrumFlow)

    // Monotonic clock with smoothly modulated speed so the fluid never snaps or restarts.
    var timeSec by remember { mutableFloatStateOf(0f) }
    var bassEnergy by remember { mutableFloatStateOf(0f) }
    var midEnergy by remember { mutableFloatStateOf(0f) }
    var highEnergy by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        var simTime = 0f
        var sBass = 0f
        var sMid = 0f
        var sHigh = 0f
        var speed = 0.45f
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos == 0L) {
                    lastNanos = nanos
                    return@withFrameNanos
                }
                val dt = ((nanos - lastNanos) * 1e-9f).coerceIn(0f, 0.05f)
                lastNanos = nanos

                val bars = if (activeState.value) spectrumFlowState.value?.value else null
                var targetBass = 0f
                var targetMid = 0f
                var targetHigh = 0f
                if (bars != null && bars.isNotEmpty()) {
                    val n = bars.size
                    val bEnd = minOf(6, n)
                    val mEnd = minOf(18, n)
                    val hEnd = minOf(36, n)
                    var sum = 0f
                    for (i in 0 until bEnd) sum += bars[i]
                    targetBass = if (bEnd > 0) (sum / bEnd).coerceIn(0f, 1f) else 0f

                    sum = 0f
                    for (i in bEnd until mEnd) sum += bars[i]
                    targetMid = if (mEnd > bEnd) (sum / (mEnd - bEnd)).coerceIn(0f, 1f) else 0f

                    sum = 0f
                    for (i in mEnd until hEnd) sum += bars[i]
                    targetHigh = if (hEnd > mEnd) (sum / (hEnd - mEnd)).coerceIn(0f, 1f) else 0f
                }

                // Frame-rate-independent exponential smoothing
                val kFast = 1f - exp(-dt * 10f)
                val kMed = 1f - exp(-dt * 6f)
                val kSlow = 1f - exp(-dt * 3.5f)
                sBass += (targetBass - sBass) * kFast
                sMid += (targetMid - sMid) * kMed
                sHigh += (targetHigh - sHigh) * kMed

                val targetSpeed = if (activeState.value) {
                    0.95f + sBass * 1.10f + sMid * 0.40f
                } else {
                    0.45f
                }
                speed += (targetSpeed - speed) * kSlow
                simTime += dt * speed

                timeSec = simTime
                bassEnergy = sBass
                midEnergy = sMid
                highEnergy = sHigh
            }
        }
    }

    val ribbonPaths = remember { List(3) { Path() } }
    val pointXs = remember { FloatArray(28) }
    val pointYs = remember { FloatArray(28) }
    val embers = remember {
        List(16) { i ->
            val fi = (i + 1).toFloat()
            EmberSeed(
                xBase = ((i * 0.618034f) % 1f) * 0.88f + 0.06f,
                yPhase = (i * 0.371f) % 1f,
                driftSpeed = 0.032f + (i % 5) * 0.011f,
                swayAmp = 0.018f + (i % 4) * 0.008f,
                swayFreq = 0.55f + (fi * 0.13f),
                radius = 2.0f + (i % 4) * 1.25f,
                shimmerFreq = 1.1f + (i % 6) * 0.37f,
                layerDepth = 0.6f + (i % 3) * 0.25f,
            )
        }
    }

    val baseDark = lerp(surfaceColor, primary, if (bleedMode) 0.24f else 0.20f)
    val midTone = lerp(surfaceColor, primary, if (bleedMode) 0.46f else 0.54f)
    val warmAccent = lerp(primary, Color(0xFFFF9F43), 0.35f)
    val coolAccent = lerp(secondary, Color(0xFF7C3AED), 0.35f)
    val glowHighlight = lerp(secondary, Color.White, 0.30f)

    Canvas(modifier = modifier.clipToBounds()) {
        val w = size.width
        val h = size.height
        val maxDim = maxOf(w, h)
        val t = timeSec
        val bass = bassEnergy
        val mid = midEnergy
        val high = highEnergy
        val focalY = if (bleedMode) 0.40f else 0.50f

        // Base deep liquid wash shifting gently with time and merging seamlessly into surfaceColor
        val bgShift = 0.5f + 0.5f * sin(t * 0.17f)
        if (bleedMode) {
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.00f to lerp(surfaceColor, primary, 0.36f),
                        0.38f to lerp(surfaceColor, lerp(secondary, primary, 0.5f), 0.24f + 0.08f * bgShift),
                        0.76f to surfaceColor.copy(alpha = 0.92f),
                        1.00f to surfaceColor,
                    ),
                ),
            )
        } else {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        baseDark,
                        lerp(midTone, coolAccent, 0.18f * bgShift),
                        lerp(baseDark, warmAccent, 0.38f + 0.14f * (1f - bgShift)),
                    ),
                    start = Offset(w * (0.15f * sin(t * 0.13f)), 0f),
                    end = Offset(w, h * (0.85f + 0.15f * cos(t * 0.11f))),
                ),
            )
        }

        // Smooth cosine-blended morph weights across evolving fluid moods
        val stylePhase = t * 0.085f
        val morphA = 0.5f + 0.5f * cos(stylePhase)
        val morphB = 0.5f + 0.5f * cos(stylePhase + (2.0 * PI / 3.0).toFloat())
        val morphC = 0.5f + 0.5f * cos(stylePhase + (4.0 * PI / 3.0).toFloat())

        // Layer 1: Volumetric Liquid Nebula — 5 drifting radial light clouds on incommensurate orbits
        val nebulaConfigs = arrayOf(
            Triple(
                Offset(w * (0.50f + 0.22f * cos(t * 0.31f)), h * (focalY - 0.04f + 0.16f * sin(t * 0.47f))),
                maxDim * (0.56f + bass * 0.14f + 0.06f * morphA),
                primary.copy(alpha = (if (bleedMode) 0.54f else 0.62f) + bass * 0.20f),
            ),
            Triple(
                Offset(w * (0.58f + 0.25f * sin(t * 0.23f + 1.4f)), h * (focalY + 0.12f + 0.18f * cos(t * 0.37f))),
                maxDim * (0.50f + mid * 0.12f + 0.05f * morphB),
                secondary.copy(alpha = (if (bleedMode) 0.44f else 0.50f) + bass * 0.18f),
            ),
            Triple(
                Offset(w * (0.26f + 0.18f * cos(t * 0.59f + 2.1f)), h * (focalY - 0.08f + 0.20f * sin(t * 0.29f))),
                maxDim * (0.44f + mid * 0.10f + 0.07f * morphC),
                warmAccent.copy(alpha = 0.24f + 0.18f * morphA + bass * 0.14f),
            ),
            Triple(
                Offset(w * (0.76f + 0.17f * sin(t * 0.19f + 0.7f)), h * (focalY - 0.10f + 0.19f * cos(t * 0.43f + 1.0f))),
                maxDim * (0.45f + high * 0.08f + 0.06f * morphB),
                coolAccent.copy(alpha = 0.22f + 0.18f * morphC + mid * 0.12f),
            ),
            Triple(
                Offset(w * (0.50f + 0.12f * sin(t * 0.41f)), h * (focalY + 0.08f * cos(t * 0.53f))),
                maxDim * (0.34f + bass * 0.16f),
                glowHighlight.copy(alpha = 0.16f + bass * 0.20f + mid * 0.08f),
            ),
        )
        for (i in nebulaConfigs.indices) {
            val (center, radius, color) = nebulaConfigs[i]
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color, color.copy(alpha = color.alpha * 0.35f), Color.Transparent),
                    center = center,
                    radius = radius,
                ),
                center = center,
                radius = radius,
            )
        }

        // Layer 2: 3 Layered Silk Wave Ribbons built with closed quadratic midpoint splines
        val twoPi = (2.0 * PI).toFloat()
        val steps = pointXs.size
        for (layer in 0 until 3) {
            val lf = layer.toFloat()
            val path = ribbonPaths[layer]
            path.reset()

            val cx = w * (0.50f + (0.045f + lf * 0.018f) * sin(t * (0.29f + lf * 0.09f) + lf * 2.1f))
            val cy = h * (focalY + (0.036f + lf * 0.014f) * cos(t * (0.23f + lf * 0.07f) + lf * 1.3f))
            val rxBase = w * ((if (bleedMode) 0.28f else 0.22f) + lf * (if (bleedMode) 0.095f else 0.075f) + bass * (0.06f + lf * 0.015f))
            val ryBase = h * ((if (bleedMode) 0.28f else 0.34f) + lf * (if (bleedMode) 0.085f else 0.095f) + bass * (0.07f + lf * 0.018f))

            val amp2 = 0.10f + 0.08f * (0.5f + 0.5f * sin(stylePhase * 1.3f + lf * 1.7f)) + bass * 0.12f
            val amp3 = 0.08f + 0.07f * (0.5f + 0.5f * cos(stylePhase * 1.7f + lf * 0.9f)) + mid * 0.11f
            val amp5 = 0.04f + 0.05f * (0.5f + 0.5f * sin(stylePhase * 2.1f + lf * 2.5f)) + high * 0.09f
            val rot = t * (0.14f - lf * 0.045f) * (if (layer % 2 == 0) 1f else -1f)

            for (i in 0 until steps) {
                val theta = (i.toFloat() / steps) * twoPi
                val ripple = 1f +
                    amp2 * sin(theta * 2f + t * (0.85f + lf * 0.21f) + lf * 1.5f) +
                    amp3 * cos(theta * 3f - t * (1.13f - lf * 0.19f) + lf * 2.4f) +
                    amp5 * sin(theta * 5f + t * (1.47f + lf * 0.27f) - lf * 0.8f)
                val a = theta + rot
                pointXs[i] = cx + cos(a) * rxBase * ripple
                pointYs[i] = cy + sin(a) * ryBase * ripple
            }

            // Closed quadratic midpoint spline for silky curves
            val startMidX = (pointXs[steps - 1] + pointXs[0]) * 0.5f
            val startMidY = (pointYs[steps - 1] + pointYs[0]) * 0.5f
            path.moveTo(startMidX, startMidY)
            for (i in 0 until steps) {
                val next = (i + 1) % steps
                val midX = (pointXs[i] + pointXs[next]) * 0.5f
                val midY = (pointYs[i] + pointYs[next]) * 0.5f
                path.quadraticTo(pointXs[i], pointYs[i], midX, midY)
            }
            path.close()

            val ribbonColor = when (layer) {
                0 -> lerp(glowHighlight, warmAccent, 0.25f * morphA)
                1 -> lerp(primary, coolAccent, 0.35f * morphC)
                else -> lerp(secondary, glowHighlight, 0.40f * morphB)
            }

            // Delicate translucent fill
            drawPath(
                path = path,
                brush = Brush.radialGradient(
                    colors = listOf(
                        ribbonColor.copy(alpha = (0.13f - lf * 0.03f) + bass * 0.08f),
                        ribbonColor.copy(alpha = 0.015f),
                    ),
                    center = Offset(cx, cy),
                    radius = maxOf(rxBase, ryBase) * 1.35f,
                ),
            )
            // Wide soft outer glow stroke
            drawPath(
                path = path,
                color = ribbonColor.copy(alpha = 0.11f + bass * 0.09f + (if (layer == 0) 0.02f else 0f)),
                style = Stroke(width = 9f + lf * 3f + bass * 6f, cap = StrokeCap.Round),
            )
            // Crisp silky inner core stroke
            drawPath(
                path = path,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (0.28f - lf * 0.05f) + bass * 0.16f),
                        ribbonColor.copy(alpha = 0.24f + mid * 0.16f),
                        Color.White.copy(alpha = 0.08f + high * 0.10f),
                    ),
                    start = Offset(cx - rxBase, cy - ryBase),
                    end = Offset(cx + rxBase, cy + ryBase),
                ),
                style = Stroke(width = (2.1f - lf * 0.3f) + bass * 1.6f, cap = StrokeCap.Round),
            )
        }

        // Layer 3: Pulsing Harmonic Aura Ring + Floating Luminous Embers
        val auraCenter = Offset(w * 0.5f, h * focalY)
        val auraRadius = minOf(w, h) * ((if (bleedMode) 0.30f else 0.34f) + 0.10f * sin(t * 0.72f) + bass * 0.18f)
        val auraAlpha = (0.07f + bass * 0.16f + 0.04f * morphA).coerceIn(0f, 0.28f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.Transparent, glowHighlight.copy(alpha = auraAlpha), Color.Transparent),
                center = auraCenter,
                radius = auraRadius * 1.25f,
            ),
            center = auraCenter,
            radius = auraRadius * 1.25f,
        )

        for (i in embers.indices) {
            val e = embers[i]
            val yNorm = (1f - ((t * e.driftSpeed + e.yPhase) % 1f))
            val edgeFade = sin(yNorm * PI.toFloat()).coerceIn(0f, 1f)
            val xNorm = e.xBase + sin(t * e.swayFreq + e.yPhase * 6.28f) * e.swayAmp * e.layerDepth
            val shimmer = 0.45f + 0.55f * sin(t * e.shimmerFreq + i * 1.3f)
            val alpha = (edgeFade * shimmer * (0.20f + high * 0.42f + bass * 0.12f)).coerceIn(0f, 0.78f)
            val pos = Offset(xNorm * w, yNorm * h * (if (bleedMode) 0.88f else 1f))
            val r = e.radius * (0.9f + high * 0.45f + bass * 0.25f)
            val emberColor = lerp(Color.White, glowHighlight, (i % 3) * 0.35f)
            drawCircle(
                color = emberColor.copy(alpha = alpha * 0.35f),
                radius = r * 2.6f,
                center = pos,
            )
            drawCircle(
                color = emberColor.copy(alpha = alpha),
                radius = r,
                center = pos,
            )
        }

        if (bleedMode) {
            // Seamless bottom dissolve into surfaceColor with zero hard edge or frame
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.00f to Color.Transparent,
                        0.55f to Color.Transparent,
                        0.75f to surfaceColor.copy(alpha = 0.42f),
                        0.90f to surfaceColor.copy(alpha = 0.86f),
                        1.00f to surfaceColor,
                    ),
                ),
            )
        } else {
            // Soft radial vignette so white text and controls remain crisp without looking framed
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.34f)),
                    center = Offset(w * 0.5f, h * 0.5f),
                    radius = maxDim * 0.80f,
                ),
            )
        }
    }
}

@Composable
private fun WaveTrackProgressPill(
    title: String,
    snapshotFlow: StateFlow<PlaybackSnapshot>,
    trackKey: String?,
    onSeekMs: (Long) -> Unit,
    onClickFallback: () -> Unit,
) {
    val snap by snapshotFlow.collectAsState()
    val duration = snap.durationMs.coerceAtLeast(0L)
    val fraction = if (duration > 0L && snap.currentTrack?.id == trackKey) {
        (snap.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Box(
        modifier = Modifier
            .widthIn(min = 210.dp, max = 380.dp)
            .height(42.dp)
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.15f))
            .pointerInput(trackKey, duration) {
                detectTapGestures { offset ->
                    if (duration > 0L && size.width > 0) {
                        val target = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeekMs((target * duration).toLong())
                    } else {
                        onClickFallback()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Fill progress bar layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (fraction > 0f) {
                    drawRect(
                        color = Color.White.copy(alpha = 0.22f),
                        size = size.copy(width = size.width * fraction),
                    )
                }
            }
        }
        Text(
            text = title,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
    }
}

@Composable
private fun WaveCircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean = false,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (active) 0.26f else 0.14f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun WaveTransportIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White.copy(alpha = 0.86f),
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun WaveTuningChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.13f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color(0xFF141414) else Color.White,
            maxLines = 1,
        )
    }
}
