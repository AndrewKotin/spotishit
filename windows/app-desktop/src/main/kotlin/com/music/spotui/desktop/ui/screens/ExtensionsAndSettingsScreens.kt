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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.domain.model.AudioQualityTier
import com.music.spotui.desktop.domain.model.CoverShape
import com.music.spotui.desktop.domain.model.LookStyle
import com.music.spotui.desktop.domain.model.PlayerBackdropStyle
import com.music.spotui.desktop.domain.model.ThemePreset
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.state.CURRENT_APP_VERSION
import com.music.spotui.desktop.state.FfmpegStatus
import com.music.spotui.desktop.state.GITHUB_REPO_URL
import com.music.spotui.desktop.state.UpdateCheckState
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.components.SpotifySlimSlider
import com.music.spotui.desktop.ui.components.trackTextInputFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI
import kotlin.math.roundToInt

/**
 * Orpheon JS Extensions Manager & Rhino 1.8.1 Debug Console in Spotify Desktop style.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExtensionsScreen(container: AppContainer) {
    val extensions by container.extensionHost.extensions.collectAsState()
    val palette = LocalSpotishitPalette.current
    var debugExtId by remember { mutableStateOf<String?>(null) }
    var urlInput by remember { mutableStateOf("") }
    var installingUrl by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Расширения Orpheon", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary)
                Text(
                    "Изолированные JS-расширения на движке Mozilla Rhino 1.8.1 с контролем списка разрешённых хостов.",
                    fontSize = 13.sp,
                    color = palette.textSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SpotifyOutlinedPillButton(
                    text = "Обновить",
                    icon = Icons.Default.Refresh,
                    onClick = { container.extensionHost.reload() },
                )
                SpotifyOutlinedPillButton(
                    text = "Из папки",
                    icon = Icons.Default.FolderOpen,
                    onClick = {
                        container.scope.launch(Dispatchers.IO) {
                            container.platform.pickFolder("Выберите папку расширения Orpheon")?.let { folder ->
                                val res = container.extensionHost.installFromFile(folder)
                                res.onSuccess { m -> container.showToast("Установлено: ${m.name} v${m.version}") }
                                    .onFailure { err -> container.showToast("Ошибка установки: ${err.message}") }
                            }
                        }
                    },
                )
                SpotifyPrimaryPillButton(
                    text = "Установить .zip",
                    icon = Icons.Default.Add,
                    onClick = {
                        container.scope.launch(Dispatchers.IO) {
                            container.platform.pickFile(
                                title = "Выберите расширение Orpheon (.zip)",
                                filterDescription = "Архивы расширений Orpheon (*.zip)",
                                extensions = listOf("zip"),
                            )?.let { file ->
                                val res = container.extensionHost.installFromFile(file)
                                res.onSuccess { m -> container.showToast("Установлено: ${m.name} v${m.version}") }
                                    .onFailure { err -> container.showToast("Ошибка установки: ${err.message}") }
                            }
                        }
                    },
                )
            }
        }

        // Install from URL (GitHub / GitLab / Codeberg / direct .zip)
        StudioCard(title = "Установить по URL (GitHub / GitLab / Codeberg / .zip)") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("https://github.com/owner/repo или прямая ссылка на .zip") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).trackTextInputFocus(),
                )
                if (installingUrl) {
                    CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                }
                SpotifyPrimaryPillButton(
                    text = if (installingUrl) "Загрузка…" else "Установить",
                    enabled = urlInput.isNotBlank() && !installingUrl,
                    onClick = {
                        val addr = urlInput.trim()
                        installingUrl = true
                        container.scope.launch {
                            try {
                                container.extensionHost.installFromUrl(addr)
                                    .onSuccess { m ->
                                        urlInput = ""
                                        container.showToast("Установлено: ${m.name} v${m.version}")
                                    }
                                    .onFailure { err ->
                                        container.showToast("Ошибка загрузки: ${err.message}")
                                    }
                            } finally {
                                installingUrl = false
                            }
                        }
                    },
                )
            }
        }

        if (extensions.isEmpty()) {
            StudioCard(title = "Расширения не установлены") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(Icons.Default.Extension, contentDescription = null, tint = palette.accent, modifier = Modifier.size(36.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Spotishit поставляется без встроенных сторонних источников.",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                        )
                        Text(
                            "Установите любое JS-расширение в формате Orpheon (manifest.json + main.js), чтобы добавить источники аудио, тексты песен или обработчики воспроизведения.",
                            fontSize = 13.sp,
                            color = palette.textSecondary,
                        )
                    }
                }
            }
        } else {
            extensions.forEach { ext ->
                StudioCard(
                    title = "${ext.manifest.name}  v${ext.manifest.version}",
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(onClick = { debugExtId = if (debugExtId == ext.manifest.id) null else ext.manifest.id }) {
                                Icon(Icons.Default.Terminal, contentDescription = "Консоль отладки", tint = palette.accent)
                            }
                            SpotifySwitch(
                                checked = ext.enabled,
                                onCheckedChange = { container.extensionHost.setEnabled(ext.manifest.id, it) },
                            )
                            IconButton(onClick = { container.extensionHost.remove(ext.manifest.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Удалить", tint = palette.highlight)
                            }
                        }
                    },
                ) {
                    Text(
                        "${ext.manifest.id}${if (ext.manifest.author.isNotBlank()) " · автор: ${ext.manifest.author}" else ""}",
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                    )
                    if (ext.manifest.description.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(ext.manifest.description, fontSize = 13.sp, color = palette.textPrimary)
                    }
                    ext.loadError?.let { err ->
                        Spacer(Modifier.height(8.dp))
                        Text("Ошибка загрузки: $err", color = palette.highlight, fontSize = 13.sp)
                    }

                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ext.manifest.actions.forEach { action ->
                            val label = if (action.hosts.isNotEmpty()) "${action.name} (${action.hosts.joinToString()})" else action.name
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                color = palette.accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.surfaceSoft)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    if (ext.manifest.settings.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        ext.manifest.settings.forEach { setting ->
                            var value by remember(ext.manifest.id, setting.key) {
                                mutableStateOf(container.extensionHost.getSetting(ext.manifest.id, setting.key).ifEmpty { setting.defaultValue })
                            }
                            OutlinedTextField(
                                value = value,
                                onValueChange = {
                                    value = it
                                    container.extensionHost.setSetting(ext.manifest.id, setting.key, it)
                                },
                                label = { Text(setting.label) },
                                supportingText = if (setting.description.isNotBlank()) {
                                    { Text(setting.description) }
                                } else null,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).trackTextInputFocus(),
                            )
                        }
                    }

                    if (debugExtId == ext.manifest.id) {
                        Spacer(Modifier.height(12.dp))
                        val logs = container.extensionHost.logsFor(ext.manifest.id)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.background)
                                .border(1.dp, palette.outline, RoundedCornerShape(8.dp))
                                .padding(12.dp),
                        ) {
                            Text("Консоль отладки Rhino", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
                            Spacer(Modifier.height(6.dp))
                            if (logs.isEmpty()) {
                                Text("Записей пока нет.", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = palette.textSecondary)
                            } else {
                                logs.takeLast(20).forEach { line ->
                                    Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = palette.textPrimary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Settings Screen styled to match Spotify Desktop.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(container: AppContainer) {
    val settings by container.settingsRepository.settings.collectAsState()
    val palette = LocalSpotishitPalette.current
    var cacheStats by remember(settings.cacheLimitMb) { mutableStateOf(container.smartCache.stats()) }
    var ffmpegDraft by remember(settings.ffmpegPath) { mutableStateOf(settings.ffmpegPath) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text("Настройки", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary)

        // Оформление
        StudioCard(title = "Оформление") {
            Text("Цветовая тема", fontSize = 12.sp, color = palette.textSecondary, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemePreset.entries.forEach { preset ->
                    SpotifyPillChip(
                        label = preset.displayName,
                        selected = settings.themePreset == preset,
                        onClick = { container.updateSettings { it.copy(themePreset = preset) } },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Стиль скруглений", fontSize = 12.sp, color = palette.textSecondary, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LookStyle.entries.forEach { look ->
                    SpotifyPillChip(
                        label = look.displayName,
                        selected = settings.lookStyle == look,
                        onClick = { container.updateSettings { it.copy(lookStyle = look) } },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Форма обложки плеера", fontSize = 12.sp, color = palette.textSecondary, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CoverShape.entries.forEach { shape ->
                    SpotifyPillChip(
                        label = shape.displayName,
                        selected = settings.coverShape == shape,
                        onClick = { container.updateSettings { it.copy(coverShape = shape) } },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Фон плеера и текста", fontSize = 12.sp, color = palette.textSecondary, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerBackdropStyle.entries.forEach { style ->
                    SpotifyPillChip(
                        label = style.displayName,
                        selected = settings.playerBackdropStyle == style,
                        onClick = { container.updateSettings { it.copy(playerBackdropStyle = style) } },
                    )
                }
            }
        }

        // Локальные папки с музыкой
        StudioCard(
            title = "Локальные папки с музыкой",
            trailing = {
                SpotifyPrimaryPillButton(
                    text = "Добавить папку",
                    icon = Icons.Default.FolderOpen,
                    onClick = {
                        container.scope.launch(Dispatchers.IO) {
                            container.platform.pickFolder("Выберите папку с музыкой")?.let(container::addMusicFolderAndScan)
                        }
                    },
                )
            },
        ) {
            if (settings.musicFolders.isEmpty()) {
                Text("Локальные папки ещё не добавлены.", color = palette.textSecondary, fontSize = 13.sp)
            } else {
                settings.musicFolders.forEach { folder ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(folder, color = palette.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { container.removeMusicFolder(folder) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Удалить папку", tint = palette.highlight)
                        }
                    }
                }
            }
        }

        // Умный кэш и качество
        StudioCard(title = "Умный кэш и качество") {
            var artworkStats by remember { mutableStateOf(com.music.spotui.desktop.ui.components.DesktopArtworkLoader.diskCacheStats()) }
            val usedMb = cacheStats.usedBytes / (1024.0 * 1024.0)
            val artMb = artworkStats.second / (1024.0 * 1024.0)
            val limitMb = settings.cacheLimitMb
            val ratio = (usedMb / limitMb.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Аудио: %.1f МБ / %d МБ (%d файл.)".format(usedMb, limitMb, cacheStats.entryCount),
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                    )
                    Text(
                        "Обложки: %.1f МБ (%d файл.) · RAM-лимит 48 МБ".format(artMb, artworkStats.first),
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpotifyOutlinedPillButton(
                        text = "Очистить аудио",
                        onClick = {
                            container.smartCache.clear()
                            cacheStats = container.smartCache.stats()
                            container.showToast("Аудио-кэш очищен")
                        },
                    )
                    SpotifyOutlinedPillButton(
                        text = "Обложки / каталог",
                        onClick = {
                            container.clearArtworkAndCatalogCaches()
                            artworkStats = 0 to 0L
                        },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { ratio },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = palette.accent,
                trackColor = Color(0xFF3A3A3A),
            )
            Spacer(Modifier.height(14.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Лимит кэша", color = palette.textSecondary, fontSize = 12.sp)
                Text("$limitMb МБ", color = palette.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(4.dp))
            SpotifySlimSlider(
                value = ((limitMb - 256f) / (8192f - 256f)).coerceIn(0f, 1f),
                onValueChange = { frac ->
                    val mb = 256f + frac * (8192f - 256f)
                    container.updateSettings { it.copy(cacheLimitMb = (mb / 128f).roundToInt() * 128) }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(14.dp))
            Text("Предпочтительное качество расширений", color = palette.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AudioQualityTier.entries.forEach { tier ->
                    SpotifyPillChip(
                        label = tier.label,
                        selected = settings.preferredQuality == tier,
                        onClick = { container.updateSettings { it.copy(preferredQuality = tier) } },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            SettingToggleRow(
                title = "Офлайн-режим",
                subtitle = "Воспроизводить только локальные файлы, загрузки и треки из умного кэша без сетевых запросов",
                checked = settings.offlineMode,
                onChange = { v ->
                    container.updateSettings { it.copy(offlineMode = v) }
                    container.showToast(if (v) "Офлайн-режим включён" else "Онлайн-режим восстановлен")
                },
            )
        }

        // Устройство вывода звука
        AudioOutputDeviceCard(container)

        // Интеграция с Windows
        StudioCard(title = "Интеграция с Windows") {
            var startupEnabled by remember { mutableStateOf(container.platform.isLaunchAtStartupEnabled()) }
            SettingToggleRow(
                title = "Запускать вместе с Windows",
                subtitle = "Автоматически запускать Spotishit в системном трее при входе в систему",
                checked = startupEnabled,
                onChange = { v ->
                    val ok = container.platform.setLaunchAtStartup(v)
                    if (ok) {
                        startupEnabled = v
                        container.showToast(if (v) "Автозапуск с Windows включён" else "Автозапуск с Windows отключён")
                    } else {
                        container.showToast("Автозапуск доступен только для установленного Spotishit.exe")
                    }
                },
            )
            SettingToggleRow(
                title = "Сворачивать в системный трей при закрытии",
                subtitle = "Продолжать воспроизведение в фоне после закрытия окна",
                checked = settings.minimizeToTrayOnClose,
                onChange = { v -> container.updateSettings { it.copy(minimizeToTrayOnClose = v) } },
            )
            SettingToggleRow(
                title = "Глобальные медиа-клавиши",
                subtitle = "Управление Play/Pause, Далее, Назад и Стоп из любого окна Windows",
                checked = settings.globalMediaKeysEnabled,
                onChange = { v -> container.updateSettings { it.copy(globalMediaKeysEnabled = v) } },
            )
            SettingToggleRow(
                title = "Windows SMTC (виджет в Quick Settings)",
                subtitle = "Показывать обложку, трек, перемотку, shuffle и кнопки в оверлее Windows 11 и на экране блокировки",
                checked = settings.smtcEnabled,
                onChange = { v -> container.updateSettings { it.copy(smtcEnabled = v) } },
            )
            SettingToggleRow(
                title = "Уведомления о смене трека",
                subtitle = "Показывать карточку трека с обложкой и кнопками управления в уведомлениях Windows 11",
                checked = settings.showTrackNotifications,
                onChange = { v -> container.updateSettings { it.copy(showTrackNotifications = v) } },
            )
            SettingToggleRow(
                title = "Предзагрузка следующего трека",
                subtitle = "Заранее кэшировать следующий трек для мгновенного старта",
                checked = settings.prefetchNextTrack,
                onChange = { v -> container.updateSettings { it.copy(prefetchNextTrack = v) } },
            )
            SettingToggleRow(
                title = "Пропуск рекламы в подкастах (SponsorBlock)",
                subtitle = "Автоматически пропускать спонсорские вставки, интро и аутро в выпусках",
                checked = settings.sponsorSkipEnabled,
                onChange = { v -> container.updateSettings { it.copy(sponsorSkipEnabled = v) } },
            )
            val lanUrl by container.lanServer.runningUrl.collectAsState()
            SettingToggleRow(
                title = "Веб-пульт по локальной сети (LAN)",
                subtitle = if (lanUrl != null) "Активен: $lanUrl — откройте с телефона в той же Wi-Fi сети" else "Управление плеером с телефона/планшета в локальной сети",
                checked = settings.lanRemoteEnabled,
                onChange = { v -> container.updateSettings { it.copy(lanRemoteEnabled = v) } },
            )
            if (lanUrl != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(lanUrl!!, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = palette.accent, modifier = Modifier.weight(1f))
                    SpotifyOutlinedPillButton(
                        text = "Скопировать адрес",
                        onClick = {
                            if (com.music.spotui.desktop.state.ShareLinkBuilder.copyToClipboard(lanUrl!!)) {
                                container.showToast("Адрес LAN-пульта скопирован")
                            }
                        },
                    )
                }
            }
        }

        // Источники пословных текстов
        StudioCard(title = "Источники пословных текстов") {
            val ls = settings.lyricsSources
            SettingToggleRow(
                title = "Пословная / послоговая синхронизация",
                subtitle = "Параллельный поиск таймингов слов (караоке-режим) с автоматическим приоритетом над построчным текстом",
                checked = ls.wordSyncedEnabled,
                onChange = { v -> container.updateSettings { it.copy(lyricsSources = ls.copy(wordSyncedEnabled = v)) } },
            )
            if (ls.wordSyncedEnabled) {
                SettingToggleRow(
                    title = "LyricsPlus",
                    subtitle = "Послоговые тайминги и дуэты из открытых зеркал сообщества",
                    checked = ls.lyricsPlusEnabled,
                    onChange = { v -> container.updateSettings { it.copy(lyricsSources = ls.copy(lyricsPlusEnabled = v)) } },
                )
                SettingToggleRow(
                    title = "BetterLyrics",
                    subtitle = "Кэш пословных TTML-текстов Apple Music",
                    checked = ls.betterLyricsEnabled,
                    onChange = { v -> container.updateSettings { it.copy(lyricsSources = ls.copy(betterLyricsEnabled = v)) } },
                )
                SettingToggleRow(
                    title = "PaxSenix (Apple Music TTML)",
                    subtitle = "Пословные тексты Apple Music с бэк-вокалом и дуэтами",
                    checked = ls.paxSenixEnabled,
                    onChange = { v -> container.updateSettings { it.copy(lyricsSources = ls.copy(paxSenixEnabled = v)) } },
                )
                SettingToggleRow(
                    title = "NetEase Cloud Music (YRC)",
                    subtitle = "Пословные тайминги + переводы строк (если доступны)",
                    checked = ls.neteaseEnabled,
                    onChange = { v -> container.updateSettings { it.copy(lyricsSources = ls.copy(neteaseEnabled = v)) } },
                )
            }
            SettingToggleRow(
                title = "LRCLIB (запасной источник)",
                subtitle = "Открытая база построчных и обычных текстов",
                checked = ls.lrclibEnabled,
                onChange = { v -> container.updateSettings { it.copy(lyricsSources = ls.copy(lrclibEnabled = v)) } },
            )
        }

        // Скробблинг Last.fm / ListenBrainz
        ScrobblingSettingsCard(container)

        // Горячие клавиши
        StudioCard(title = "Горячие клавиши") {
            val shortcuts = listOf(
                "Space" to "Воспроизведение / Пауза",
                "← / →" to "Перемотка назад / вперёд на 5 сек",
                "Ctrl + ← / →" to "Предыдущий / Следующий трек",
                "Ctrl + ↑ / ↓" to "Громкость +5% / -5%",
                "Ctrl + F" to "Поиск по Spotify и локальным файлам",
                "M" to "Выключить / включить звук",
                "L" to "Полноэкранный режим текста",
                "Esc" to "Закрыть полноэкранный режим",
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shortcuts.forEach { (key, desc) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(desc, color = palette.textSecondary, fontSize = 13.sp)
                        Text(
                            key,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.surfaceSoft)
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }

        // Декодер (FFmpeg) и резервная копия
        StudioCard(title = "Декодер (FFmpeg) и резервная копия") {
            val ffmpegStatus by container.ffmpegBootstrap.status.collectAsState()
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val (statusText, statusColor) = when (val st = ffmpegStatus) {
                    FfmpegStatus.Checking -> "Проверка FFmpeg…" to palette.textSecondary
                    is FfmpegStatus.Ready -> "Готов: ${st.version}" + (if (st.managed) " (встроенный)" else "") to palette.accent
                    FfmpegStatus.Missing -> "Не найден — нажмите кнопку для автоустановки" to palette.highlight
                    is FfmpegStatus.Downloading -> "${st.stage} ${(st.progress * 100).toInt()}%" to palette.accent
                    is FfmpegStatus.Error -> "Ошибка: ${st.message}" to palette.highlight
                }
                Text(statusText, color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                if (ffmpegStatus !is FfmpegStatus.Downloading) {
                    Spacer(Modifier.width(8.dp))
                    SpotifyOutlinedPillButton(
                        text = if (ffmpegStatus is FfmpegStatus.Ready) "Перепроверить" else "Установить FFmpeg",
                        onClick = {
                            if (ffmpegStatus is FfmpegStatus.Ready) {
                                container.scope.launch {
                                    container.ffmpegBootstrap.checkAvailability(settings.ffmpegPath)
                                }
                            } else {
                                container.ffmpegBootstrap.startDownloadAndInstall()
                            }
                        },
                    )
                }
            }
            if (ffmpegStatus is FfmpegStatus.Downloading) {
                val dl = ffmpegStatus as FfmpegStatus.Downloading
                LinearProgressIndicator(
                    progress = { dl.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = palette.accent,
                    trackColor = palette.surfaceSoft,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = ffmpegDraft,
                    onValueChange = { ffmpegDraft = it },
                    label = { Text("Путь к FFmpeg (для потоков M4A/AAC/Opus/HTTP)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).trackTextInputFocus(),
                )
                SpotifyPrimaryPillButton(
                    text = "Сохранить",
                    onClick = {
                        container.updateSettings { it.copy(ffmpegPath = ffmpegDraft.trim().ifBlank { "ffmpeg" }) }
                        container.scope.launch {
                            container.ffmpegBootstrap.checkAvailability(ffmpegDraft.trim().ifBlank { "ffmpeg" })
                        }
                        container.showToast("Путь к FFmpeg сохранён")
                    },
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SpotifyOutlinedPillButton(
                    text = "Экспорт настроек JSON",
                    onClick = {
                        container.scope.launch(Dispatchers.IO) {
                            val target = container.platform.saveFile(
                                title = "Экспорт настроек Spotishit",
                                defaultFileName = "spotishit-settings-backup.json",
                                filterDescription = "Файлы JSON (*.json)",
                                extensions = listOf("json"),
                            ) ?: return@launch
                            runCatching { container.settingsRepository.exportBackup(target) }
                                .onSuccess { container.showToast("Настройки экспортированы") }
                                .onFailure { container.showToast("Ошибка экспорта: ${it.message}") }
                        }
                    },
                )
                SpotifyOutlinedPillButton(
                    text = "Импорт настроек JSON",
                    onClick = {
                        container.scope.launch(Dispatchers.IO) {
                            val source = container.platform.pickFile(
                                title = "Импорт настроек Spotishit",
                                filterDescription = "Файлы JSON (*.json)",
                                extensions = listOf("json"),
                            ) ?: return@launch
                            runCatching { container.settingsRepository.importBackup(source) }
                                .onSuccess { container.showToast("Настройки восстановлены") }
                                .onFailure { container.showToast("Ошибка импорта: ${it.message}") }
                        }
                    },
                )
            }
        }

        // О программе и обновления
        StudioCard(title = "О программе и обновления") {
            val updateState by container.updateChecker.state.collectAsState()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                    Text(
                        "Spotishit Desktop v$CURRENT_APP_VERSION",
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val subtitle = when (val st = updateState) {
                        UpdateCheckState.Idle -> "Лицензия AGPL-3.0 · Kotlin + Compose Multiplatform"
                        UpdateCheckState.Checking -> "Проверка обновлений на GitHub…"
                        is UpdateCheckState.UpToDate -> "Установлена актуальная версия (v${st.currentVersion})"
                        is UpdateCheckState.UpdateAvailable -> "Доступна новая версия v${st.latestVersion}!"
                        is UpdateCheckState.Error -> "Ошибка проверки: ${st.message}"
                    }
                    Text(
                        subtitle,
                        color = if (updateState is UpdateCheckState.UpdateAvailable) palette.accent else palette.textSecondary,
                        fontSize = 12.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (updateState is UpdateCheckState.UpdateAvailable) {
                        val upd = updateState as UpdateCheckState.UpdateAvailable
                        SpotifyPrimaryPillButton(
                            text = "Скачать v${upd.latestVersion}",
                            onClick = { runCatching { Desktop.getDesktop().browse(URI(upd.downloadUrl)) } },
                        )
                    }
                    SpotifyOutlinedPillButton(
                        text = "Проверить обновления",
                        onClick = { container.updateChecker.checkForUpdatesAsync(force = true) },
                    )
                    SpotifyOutlinedPillButton(
                        text = "GitHub",
                        icon = Icons.Default.OpenInBrowser,
                        onClick = { runCatching { Desktop.getDesktop().browse(URI(GITHUB_REPO_URL)) } },
                    )
                }
            }
        }
    }
}

@Composable
internal fun SpotifyPrimaryPillButton(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val palette = LocalSpotishitPalette.current
    val fg = if (enabled) (if (palette.isDark) Color.Black else Color.White) else palette.textSecondary.copy(alpha = 0.5f)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (enabled) palette.accent else palette.surfaceSoft)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            }
            Text(
                text = text,
                color = fg,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
internal fun SpotifyOutlinedPillButton(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    textColor: Color? = null,
) {
    val palette = LocalSpotishitPalette.current
    val resolvedColor = textColor ?: palette.textPrimary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .border(1.dp, palette.outline, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = resolvedColor, modifier = Modifier.size(16.dp))
            }
            Text(text = text, color = resolvedColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ScrobblingSettingsCard(container: AppContainer) {
    val palette = LocalSpotishitPalette.current
    val st by container.scrobbler.state.collectAsState()
    var lbToken by remember { mutableStateOf("") }
    var lbBusy by remember { mutableStateOf(false) }
    var lfmKey by remember(st.lastFmApiKey) { mutableStateOf(st.lastFmApiKey) }
    var lfmSecret by remember { mutableStateOf("") }
    var lfmBusy by remember { mutableStateOf(false) }

    StudioCard(title = "Скробблинг (Last.fm и ListenBrainz)") {
        // ListenBrainz block
        Text("ListenBrainz", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
        Spacer(Modifier.height(6.dp))
        if (st.listenBrainzConnected) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Подключён: @${st.listenBrainzUser}", fontSize = 13.sp, color = palette.accent, fontWeight = FontWeight.SemiBold)
                    if (st.listenBrainzStatus.isNotBlank()) {
                        Text(st.listenBrainzStatus, fontSize = 11.sp, color = palette.highlight)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpotifySwitch(checked = st.listenBrainzEnabled, onCheckedChange = { container.scrobbler.setListenBrainzEnabled(it) })
                    SpotifyOutlinedPillButton(text = "Отключить", textColor = palette.highlight, onClick = { container.scrobbler.disconnectListenBrainz() })
                }
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = lbToken,
                    onValueChange = { lbToken = it },
                    label = { Text("User Token (listenbrainz.org/settings)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f).trackTextInputFocus(),
                )
                SpotifyPrimaryPillButton(
                    text = if (lbBusy) "Проверка…" else "Подключить",
                    enabled = lbToken.isNotBlank() && !lbBusy,
                    onClick = {
                        lbBusy = true
                        container.scope.launch {
                            try {
                                container.scrobbler.connectListenBrainz(lbToken)
                                    .onSuccess { lbToken = "" }
                                    .onFailure { container.showToast("ListenBrainz: ${it.message}") }
                            } finally {
                                lbBusy = false
                            }
                        }
                    },
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        // Last.fm block
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Last.fm", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
            if (!st.lastFmConnected) {
                SpotifyOutlinedPillButton(
                    text = "Создать API Key",
                    icon = Icons.Default.OpenInBrowser,
                    onClick = {
                        runCatching { Desktop.getDesktop().browse(URI("https://www.last.fm/api/account/create")) }
                    },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        if (st.lastFmConnected) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Подключён: @${st.lastFmUser}", fontSize = 13.sp, color = palette.accent, fontWeight = FontWeight.SemiBold)
                    if (st.lastFmStatus.isNotBlank()) {
                        Text(st.lastFmStatus, fontSize = 11.sp, color = palette.highlight)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpotifySwitch(checked = st.lastFmEnabled, onCheckedChange = { container.scrobbler.setLastFmEnabled(it) })
                    SpotifyOutlinedPillButton(text = "Отключить", textColor = palette.highlight, onClick = { container.scrobbler.disconnectLastFm() })
                }
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = lfmKey,
                    onValueChange = { lfmKey = it },
                    label = { Text("API Key") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).trackTextInputFocus(),
                )
                OutlinedTextField(
                    value = lfmSecret,
                    onValueChange = { lfmSecret = it },
                    label = { Text("Shared Secret") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f).trackTextInputFocus(),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (st.lastFmAuthPending) {
                    CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Text(st.lastFmStatus.ifBlank { "Подтвердите доступ в браузере…" }, fontSize = 12.sp, color = palette.textSecondary, modifier = Modifier.weight(1f))
                    SpotifyOutlinedPillButton(text = "Отмена", onClick = { container.scrobbler.cancelLastFmAuth() })
                } else {
                    SpotifyPrimaryPillButton(
                        text = if (lfmBusy) "Запрос…" else "Войти через браузер",
                        enabled = lfmKey.isNotBlank() && lfmSecret.isNotBlank() && !lfmBusy,
                        onClick = {
                            lfmBusy = true
                            container.scope.launch {
                                try {
                                    container.scrobbler.startLastFmAuth(lfmKey, lfmSecret)
                                        .onSuccess { authUrl ->
                                            runCatching { Desktop.getDesktop().browse(URI(authUrl)) }
                                                .onFailure { container.showToast("Откройте: $authUrl") }
                                        }
                                        .onFailure { container.showToast("Last.fm: ${it.message}") }
                                } finally {
                                    lfmBusy = false
                                }
                            }
                        },
                    )
                    if (st.lastFmStatus.isNotBlank()) {
                        Text(st.lastFmStatus, fontSize = 12.sp, color = palette.highlight)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        SettingToggleRow(
            title = "Отправлять «Сейчас играет» (Now Playing)",
            subtitle = "Показывать активный трек в профиле Last.fm и ListenBrainz сразу при запуске",
            checked = st.nowPlayingEnabled,
            onChange = { container.scrobbler.setNowPlayingEnabled(it) },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Отправлено: ${st.totalScrobbled}  ·  Ожидает отправки: ${st.pendingCount}",
                fontSize = 12.sp,
                color = palette.textSecondary,
            )
            if (st.pendingCount > 0) {
                SpotifyOutlinedPillButton(
                    text = "Отправить сейчас",
                    onClick = { container.scope.launch { container.scrobbler.flushNow() } },
                )
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
            Text(subtitle, fontSize = 12.sp, color = palette.textSecondary)
        }
        SpotifySwitch(checked = checked, onCheckedChange = onChange)
    }
}
