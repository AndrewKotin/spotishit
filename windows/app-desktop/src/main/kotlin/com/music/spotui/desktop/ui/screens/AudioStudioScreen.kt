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

package com.music.spotui.desktop.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.audio.dsp.EqualizerPresets
import com.music.spotui.desktop.audio.dsp.SoundScenes
import com.music.spotui.desktop.audio.karaoke.KaraokeMode
import com.music.spotui.desktop.domain.model.AudioPipelineConfig
import com.music.spotui.desktop.domain.model.LoudnessMode
import com.music.spotui.desktop.domain.model.LoudnessTarget
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.theme.LocalSpotishitStyle
import com.music.spotui.desktop.theme.spotishitCardSurface
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.components.SpotifySlimSlider
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Spotishit Audio DSP Studio styled to match Spotify Desktop.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioStudioScreen(container: AppContainer) {
    val settings by container.settingsRepository.settings.collectAsState()
    val snapshot by container.playbackSnapshot.collectAsState()
    val audio = settings.audio
    val palette = LocalSpotishitPalette.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Header
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Аудиостудия и DSP",
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                color = palette.textPrimary,
            )
            val lufsText = if (!snapshot.measuredLufs.isNaN()) {
                "Текущая громкость: %.1f LUFS · Лимитер -0.5 dBFS".format(snapshot.measuredLufs)
            } else {
                "10-полосный параметрический EQ · 24 сцены эффектов · Выравнивание ITU-R BS.1770 · Пик-лимитер"
            }
            Text(lufsText, fontSize = 13.sp, color = palette.textSecondary)
        }

        // ---- 1. 10-полосный эквалайзер ----
        StudioCard(
            title = "10-полосный эквалайзер",
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (audio.equalizer.enabled) "Активен" else "Отключён",
                        color = if (audio.equalizer.enabled) palette.accent else palette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    SpotifySwitch(
                        checked = audio.equalizer.enabled,
                        onCheckedChange = { enabled ->
                            container.updateAudioConfig { it.copy(equalizer = it.equalizer.copy(enabled = enabled)) }
                        },
                    )
                }
            },
        ) {
            EqualizerCurveCanvas(
                audio = audio,
                evaluateDb = { freq -> container.audioEngine.pipeline.eqResponseDb(freq) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.background)
                    .border(1.dp, palette.outline, RoundedCornerShape(8.dp)),
            )

            Spacer(Modifier.height(14.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EqualizerPresets.ALL.forEach { preset ->
                    val selected = audio.equalizer.presetName.equals(preset.name, ignoreCase = true)
                    SpotifyPillChip(
                        label = preset.name,
                        selected = selected,
                        onClick = {
                            container.updateAudioConfig { cfg ->
                                cfg.copy(
                                    equalizer = cfg.equalizer.copy(
                                        enabled = true,
                                        bandsDb = preset.bandsDb,
                                        bassBoostDb = preset.bassBoostDb,
                                        presetName = preset.name,
                                    )
                                )
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EqualizerPresets.BAND_LABELS.forEachIndexed { idx, label ->
                    val db = audio.equalizer.bandsDb[idx]
                    val norm = ((db + 12f) / 24f).coerceIn(0f, 1f)
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "%+.1f".format(db),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (db != 0f) palette.accent else palette.textSecondary,
                        )
                        SpotifySlimSlider(
                            value = norm,
                            onValueChange = { frac ->
                                val raw = frac * 24f - 12f
                                val rounded = (raw * 2f).roundToInt() / 2f
                                container.updateAudioConfig { cfg ->
                                    val updated = cfg.equalizer.bandsDb.toMutableList().apply { this[idx] = rounded }
                                    cfg.copy(equalizer = cfg.equalizer.copy(enabled = true, bandsDb = updated, presetName = "Custom"))
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(label, fontSize = 11.sp, color = palette.textSecondary)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                LabeledSlider(
                    label = "Предусиление",
                    valueText = "%+.1f дБ".format(audio.equalizer.preampDb),
                    value = audio.equalizer.preampDb,
                    range = -12f..12f,
                    onChange = { v ->
                        container.updateAudioConfig { it.copy(equalizer = it.equalizer.copy(preampDb = (v * 2f).roundToInt() / 2f)) }
                    },
                    modifier = Modifier.weight(1f),
                )
                LabeledSlider(
                    label = "Усиление баса",
                    valueText = "%.1f дБ".format(audio.equalizer.bassBoostDb),
                    value = audio.equalizer.bassBoostDb,
                    range = 0f..18f,
                    onChange = { v ->
                        container.updateAudioConfig { it.copy(equalizer = it.equalizer.copy(enabled = true, bassBoostDb = (v * 2f).roundToInt() / 2f)) }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // ---- 2. Сцены эффектов ----
        StudioCard(title = "Сцены эффектов (${SoundScenes.ALL.size - 1} пресетов)") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SoundScenes.ALL.forEach { scene ->
                    val active = audio.effect.sceneName.equals(scene.name, ignoreCase = true)
                    Column(
                        modifier = Modifier
                            .width(178.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) palette.accent.copy(alpha = 0.16f) else palette.surfaceRaised)
                            .border(
                                width = 1.dp,
                                color = if (active) palette.accent else palette.outline,
                                shape = RoundedCornerShape(8.dp),
                            )
                            .clickable {
                                container.updateAudioConfig { it.copy(effect = scene.config) }
                            }
                            .padding(12.dp),
                    ) {
                        Text(
                            scene.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) palette.accent else palette.textPrimary,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            scene.hint,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = palette.textSecondary,
                            maxLines = 2,
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                val effSpeed = if (audio.effect.speed > 0f) audio.effect.speed else 1.0f
                LabeledSlider(
                    label = "Скорость",
                    valueText = "%.2fx".format(effSpeed),
                    value = effSpeed,
                    range = 0.5f..2.0f,
                    onChange = { s ->
                        val snapped = (s * 20f).roundToInt() / 20f
                        container.updateAudioConfig {
                            it.copy(effect = it.effect.copy(sceneName = "Custom", speed = snapped))
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                LabeledSlider(
                    label = "Тональность (полутона)",
                    valueText = "%+.1f пт".format(audio.effect.semitones),
                    value = audio.effect.semitones,
                    range = -12f..12f,
                    onChange = { st ->
                        val snapped = (st * 2f).roundToInt() / 2f
                        container.updateAudioConfig {
                            it.copy(effect = it.effect.copy(sceneName = "Custom", semitones = snapped, linkedPitch = false))
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpotifySwitch(
                        checked = audio.effect.linkedPitch,
                        onCheckedChange = { linked ->
                            container.updateAudioConfig {
                                it.copy(effect = it.effect.copy(sceneName = "Custom", linkedPitch = linked))
                            }
                        },
                    )
                    Text("Связать тон со скоростью (винил / лента)", color = palette.textPrimary, fontSize = 13.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .border(1.dp, palette.outline, RoundedCornerShape(50))
                        .clickable {
                            container.updateAudioConfig {
                                it.copy(effect = it.effect.copy(speed = 0f, semitones = 0f, linkedPitch = false))
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                ) {
                    Text("Сбросить", color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                LabeledSlider(
                    label = "Реверберация",
                    valueText = "${(audio.effect.reverbMix * 100).roundToInt()}%",
                    value = audio.effect.reverbMix,
                    range = 0f..1f,
                    onChange = { v ->
                        container.updateAudioConfig {
                            it.copy(effect = it.effect.copy(sceneName = "Custom", reverbMix = v, reverbRoom = it.effect.reverbRoom.coerceAtLeast(0.45f)))
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                LabeledSlider(
                    label = "Ширина стерео",
                    valueText = "%+.0f%%".format(audio.effect.stereoWidth * 100),
                    value = audio.effect.stereoWidth,
                    range = -1f..1f,
                    onChange = { v ->
                        container.updateAudioConfig { it.copy(effect = it.effect.copy(sceneName = "Custom", stereoWidth = v)) }
                    },
                    modifier = Modifier.weight(1f),
                )
                LabeledSlider(
                    label = "Компрессор",
                    valueText = "${(audio.effect.compressor * 100).roundToInt()}%",
                    value = audio.effect.compressor,
                    range = 0f..1f,
                    onChange = { v ->
                        container.updateAudioConfig { it.copy(effect = it.effect.copy(sceneName = "Custom", compressor = v)) }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                LabeledSlider(
                    label = "Скорость 8D-панорамы",
                    valueText = "%.2f Гц".format(audio.effect.panSpeedHz),
                    value = audio.effect.panSpeedHz,
                    range = 0f..0.6f,
                    onChange = { v ->
                        container.updateAudioConfig { it.copy(effect = it.effect.copy(sceneName = "Custom", panSpeedHz = v)) }
                    },
                    modifier = Modifier.weight(1f),
                )
                LabeledSlider(
                    label = "Кроссфид для наушников",
                    valueText = "${(audio.effect.crossfeed * 100).roundToInt()}%",
                    value = audio.effect.crossfeed,
                    range = 0f..1f,
                    onChange = { v ->
                        container.updateAudioConfig { it.copy(effect = it.effect.copy(sceneName = "Custom", crossfeed = v)) }
                    },
                    modifier = Modifier.weight(1f),
                )
                LabeledSlider(
                    label = "Подавление вокала",
                    valueText = "${(audio.effect.vocalRemover * 100).roundToInt()}%",
                    value = audio.effect.vocalRemover,
                    range = 0f..1f,
                    onChange = { v ->
                        container.updateAudioConfig { it.copy(effect = it.effect.copy(sceneName = "Custom", vocalRemover = v)) }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // ---- 3. Бесшовное воспроизведение, кроссфейд и громкость ----
        StudioCard(title = "Бесшовное воспроизведение, кроссфейд и громкость") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                LabeledSlider(
                    label = "Длительность кроссфейда",
                    valueText = if (audio.crossfadeMs == 0) "Выкл (Gapless)" else "%.1f с".format(audio.crossfadeMs / 1000f),
                    value = audio.crossfadeMs / 1000f,
                    range = 0f..12f,
                    onChange = { sec ->
                        val ms = (sec * 2f).roundToInt() * 500
                        container.updateAudioConfig { it.copy(crossfadeMs = ms) }
                    },
                    modifier = Modifier.weight(1f),
                )
                LabeledSlider(
                    label = "Баланс (Л / П)",
                    valueText = when {
                        audio.balance < -0.05f -> "Л ${(-audio.balance * 100).roundToInt()}%"
                        audio.balance > 0.05f -> "П ${(audio.balance * 100).roundToInt()}%"
                        else -> "Центр"
                    },
                    value = audio.balance,
                    range = -1f..1f,
                    onChange = { b -> container.updateAudioConfig { it.copy(balance = b) } },
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpotifySwitch(
                        checked = audio.gaplessEnabled,
                        onCheckedChange = { v -> container.updateAudioConfig { it.copy(gaplessEnabled = v) } },
                    )
                    Text("Бесшовные переходы", color = palette.textPrimary, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpotifySwitch(
                        checked = audio.djCrossfadeFilter,
                        onCheckedChange = { v -> container.updateAudioConfig { it.copy(djCrossfadeFilter = v) } },
                    )
                    Text("DJ-фильтр кроссфейда", color = palette.textPrimary, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpotifySwitch(
                        checked = audio.automixEnabled,
                        onCheckedChange = { v -> container.updateAudioConfig { it.copy(automixEnabled = v) } },
                    )
                    Text("Умный Automix (BPM)", color = palette.textPrimary, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpotifySwitch(
                        checked = audio.mono,
                        onCheckedChange = { v -> container.updateAudioConfig { it.copy(mono = v) } },
                    )
                    Text("Моно-выход", color = palette.textPrimary, fontSize = 13.sp)
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("Выравнивание громкости", color = palette.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LoudnessMode.entries.forEach { mode ->
                    val label = when (mode) {
                        LoudnessMode.OFF -> "Выкл"
                        LoudnessMode.TRACK -> "По треку"
                        LoudnessMode.ALBUM -> "По альбому"
                    }
                    SpotifyPillChip(
                        label = label,
                        selected = audio.loudnessMode == mode,
                        onClick = { container.updateAudioConfig { it.copy(loudnessMode = mode) } },
                    )
                }
                Spacer(Modifier.width(12.dp))
                LoudnessTarget.entries.forEach { target ->
                    val label = when (target) {
                        LoudnessTarget.QUIET -> "Тихо (-18 LUFS)"
                        LoudnessTarget.NORMAL -> "Норма (-14 LUFS)"
                        LoudnessTarget.LOUD -> "Громко (-11 LUFS)"
                    }
                    SpotifyPillChip(
                        label = label,
                        selected = audio.loudnessTarget == target,
                        onClick = {
                            if (audio.loudnessMode != LoudnessMode.OFF) {
                                container.updateAudioConfig { it.copy(loudnessTarget = target) }
                            }
                        },
                    )
                }
            }
        }

        // ---- 4. Устройство вывода звука ----
        AudioOutputDeviceCard(container)

        // ---- 5. AI-Караоке (ONNX MDX-Net) ----
        KaraokeStudioCard(container)
    }
}

@Composable
private fun KaraokeStudioCard(container: AppContainer) {
    val karaoke by container.karaokeState.collectAsState()
    val palette = LocalSpotishitPalette.current
    val vocalPct = (karaoke.vocalLevel * 100f).roundToInt()

    StudioCard(
        title = "AI-Караоке (ONNX MDX-Net)",
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when (karaoke.mode) {
                        KaraokeMode.AI -> "AI-стемы"
                        KaraokeMode.PREPARING -> "Подготовка…"
                        KaraokeMode.SIMPLE -> "Базовый"
                        KaraokeMode.OFF -> "Выкл"
                    },
                    color = when (karaoke.mode) {
                        KaraokeMode.AI -> palette.accent
                        KaraokeMode.PREPARING, KaraokeMode.SIMPLE -> Color(0xFFF5A623)
                        KaraokeMode.OFF -> palette.textSecondary
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                SpotifySwitch(
                    checked = karaoke.isOn,
                    onCheckedChange = { container.toggleKaraoke() },
                )
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (karaoke.modelInstalled) {
                        "Модель UVR-MDX-NET 9482 (28 МБ) · Установлена"
                    } else {
                        "Модель UVR-MDX-NET 9482 (28 МБ) · Не загружена"
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary,
                )
                Text(
                    text = karaoke.detail ?: if (karaoke.modelInstalled) {
                        "Разделение вокала и минусовки выполняется локально на CPU через ONNX Runtime."
                    } else {
                        "Скачается автоматически при первом включении караоке (с проверкой SHA-256)."
                    },
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            if (karaoke.modelInstalled) {
                SpotifyOutlinedPillButton(
                    text = "Удалить модель",
                    onClick = container::deleteKaraokeModel,
                )
            } else {
                SpotifyOutlinedPillButton(
                    text = if (karaoke.modelDownloading) "Загрузка…" else "Скачать модель",
                    onClick = { if (!karaoke.modelDownloading) container.prefetchKaraokeModel() },
                )
            }
        }
        karaoke.progress?.let { frac ->
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { frac.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = palette.accent,
                trackColor = palette.surfaceSoft,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Громкость вокала", color = palette.textSecondary, fontSize = 12.sp)
            Text("$vocalPct%", color = palette.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(4.dp))
        SpotifySlimSlider(
            value = karaoke.vocalLevel.coerceIn(0f, 1f),
            onValueChange = container::setKaraokeVocalLevel,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioOutputDeviceCard(container: AppContainer) {
    val settings by container.settingsRepository.settings.collectAsState()
    val telemetry by container.audioTelemetry.collectAsState()
    val palette = LocalSpotishitPalette.current
    var devices by remember { mutableStateOf(container.listAudioOutputDevices()) }
    val selectedDevice = settings.audio.outputDeviceName.trim()

    StudioCard(
        title = "Устройство вывода звука",
        trailing = {
            SpotifyOutlinedPillButton(
                text = "Обновить",
                onClick = {
                    devices = container.listAudioOutputDevices()
                    container.showToast("Найдено устройств вывода: ${devices.size}")
                },
            )
        },
    ) {
        Text(
            "Активный микшер: ${telemetry.outputDeviceName.ifBlank { "Системное по умолчанию" }}",
            fontSize = 12.sp,
            color = palette.textSecondary,
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SpotifyPillChip(
                label = "Системное по умолчанию",
                selected = selectedDevice.isEmpty(),
                onClick = {
                    container.updateAudioConfig { it.copy(outputDeviceName = "") }
                    container.showToast("Вывод: системное устройство по умолчанию")
                },
            )
            devices.forEach { deviceName ->
                SpotifyPillChip(
                    label = deviceName,
                    selected = selectedDevice.equals(deviceName, ignoreCase = true),
                    onClick = {
                        container.updateAudioConfig { it.copy(outputDeviceName = deviceName) }
                        container.showToast("Вывод переключён на: $deviceName")
                    },
                )
            }
        }
    }
}

@Composable
private fun EqualizerCurveCanvas(
    audio: AudioPipelineConfig,
    evaluateDb: (Double) -> Double,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val midY = h / 2f

        drawLine(Color(0xFF333333), Offset(0f, midY), Offset(w, midY), strokeWidth = 1f)
        drawLine(Color(0xFF222222), Offset(0f, h * 0.25f), Offset(w, h * 0.25f), strokeWidth = 1f)
        drawLine(Color(0xFF222222), Offset(0f, h * 0.75f), Offset(w, h * 0.75f), strokeWidth = 1f)

        val steps = 96
        val linePath = Path()
        val fillPath = Path()
        val minFreq = 24.0
        val maxFreq = 19_000.0

        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val freq = minFreq * (maxFreq / minFreq).pow(t.toDouble())
            val db = evaluateDb(freq).coerceIn(-15.0, 15.0)
            val x = t * w
            val y = (midY - (db.toFloat() / 15f) * (h * 0.44f)).coerceIn(4f, h - 4f)
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, midY)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, midY)
        fillPath.close()

        val curveColor = if (audio.equalizer.enabled) palette.accent else palette.textSecondary.copy(alpha = 0.5f)
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(curveColor.copy(alpha = 0.30f), curveColor.copy(alpha = 0.02f)),
            ),
        )
        drawPath(
            path = linePath,
            color = curveColor,
            style = Stroke(width = 2.6f, cap = StrokeCap.Round),
        )
    }
}

@Composable
fun StudioCard(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .spotishitCardSurface(palette, style)
            .padding(style.cardPadding),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
            )
            trailing?.invoke()
        }
        Spacer(Modifier.height(14.dp))
        content()
    }
}

@Composable
internal fun SpotifySwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = palette.accent,
            checkedBorderColor = palette.accent,
            uncheckedThumbColor = palette.textSecondary,
            uncheckedTrackColor = palette.surfaceSoft,
            uncheckedBorderColor = palette.outline,
        ),
    )
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    val norm = ((value - range.start) / span).coerceIn(0f, 1f)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 12.sp, color = palette.textPrimary, fontWeight = FontWeight.Medium)
            Text(valueText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
        }
        SpotifySlimSlider(
            value = norm,
            onValueChange = { frac -> onChange(range.start + frac * span) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
