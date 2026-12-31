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

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.streaming.DriveBackupDevice
import com.music.spotui.desktop.streaming.DriveCloudSong
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.theme.LocalSpotishitStyle
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.trackTextInputFocus
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val driveDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru-RU"))
        .withZone(ZoneId.systemDefault())

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoogleDriveScreen(container: AppContainer) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val state by container.googleDrive.state.collectAsState()
    val currentTrack by container.currentTrack.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(style.controlRadius))
                    .background(palette.accent.copy(alpha = if (state.connected) 0.22f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (state.connected) Icons.Default.CloudDone else Icons.Default.Cloud,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(26.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Google Диск",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.textPrimary,
                )
                Text(
                    "Общая папка Spotishit/Backups и Spotishit/Music — совместимо с Android-версией",
                    fontSize = 13.sp,
                    color = palette.textSecondary,
                )
            }
        }

        // Busy indicator banner
        if (state.busy) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(style.cardRadius))
                    .background(palette.surfaceRaised)
                    .border(1.dp, palette.accent.copy(alpha = 0.4f), RoundedCornerShape(style.cardRadius))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = palette.accent,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        state.busyMessage.ifBlank { "Синхронизация…" },
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (state.uploadProgress > 0f && state.uploadProgress < 1f) {
                        LinearProgressIndicator(
                            progress = { state.uploadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = palette.accent,
                            trackColor = palette.surfaceSoft,
                        )
                    }
                    if (state.activeAuthUrl.isNotBlank()) {
                        Text(
                            state.activeAuthUrl,
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (state.activeAuthUrl.isNotBlank()) {
                    SpotifyOutlinedPillButton(
                        text = "Скопировать ссылку",
                        icon = Icons.Default.ContentCopy,
                        onClick = {
                            runCatching {
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                    StringSelection(state.activeAuthUrl),
                                    null,
                                )
                            }
                            container.showToast("Ссылка авторизации скопирована")
                        },
                    )
                }
            }
        }

        // Error banner
        val errMsg = state.error
        if (!errMsg.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(style.cardRadius))
                    .background(Color(0x33EF4444))
                    .border(1.dp, Color(0x66EF4444), RoundedCornerShape(style.cardRadius))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(errMsg, color = Color(0xFFFFB4B4), fontSize = 12.sp)
            }
        }

        if (!state.connected) {
            DisconnectedDriveContent(container = container, busy = state.busy)
        } else {
            val ownDeviceId = remember { container.googleDrive.currentDeviceId() }

            // Account & Quota Card
            StudioCard(
                title = "Аккаунт Google",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.homeFolderUrl.isNotBlank()) {
                            SpotifyOutlinedPillButton(
                                text = "Открыть в Google Диске",
                                icon = Icons.Default.OpenInBrowser,
                                onClick = { openExternalUrl(state.homeFolderUrl) },
                            )
                        }
                        SpotifyOutlinedPillButton(
                            text = "Обновить",
                            icon = Icons.Default.Refresh,
                            onClick = { container.scope.launch { container.googleDrive.refreshAll() } },
                        )
                        SpotifyOutlinedPillButton(
                            text = "Отключить",
                            icon = Icons.AutoMirrored.Filled.Logout,
                            textColor = Color(0xFFEF5350),
                            onClick = { container.googleDrive.disconnect() },
                        )
                    }
                },
            ) {
                val acc = state.account
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(palette.accent.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val initial = acc?.displayName?.firstOrNull()?.uppercaseChar()?.toString()
                            ?: acc?.email?.firstOrNull()?.uppercaseChar()?.toString()
                            ?: "G"
                        Text(initial, color = palette.accent, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            acc?.displayName?.ifBlank { "Google аккаунт" } ?: "Подключено",
                            color = palette.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (!acc?.email.isNullOrBlank()) {
                            Text(acc!!.email, color = palette.textSecondary, fontSize = 12.sp)
                        }
                        val syncText = if (state.lastSyncedAtMs > 0L) {
                            "Синхронизировано: ${driveDateFormatter.format(Instant.ofEpochMilli(state.lastSyncedAtMs))}"
                        } else {
                            "Ожидает первой синхронизации"
                        }
                        Text(syncText, color = palette.textSecondary.copy(alpha = 0.8f), fontSize = 11.sp)
                    }
                }

                if (acc != null && acc.limitBytes > 0L) {
                    Spacer(Modifier.height(14.dp))
                    val ratio = (acc.usedBytes.toFloat() / acc.limitBytes.toFloat()).coerceIn(0f, 1f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Занято на Google Диске", color = palette.textSecondary, fontSize = 12.sp)
                        Text(
                            "${formatBytes(acc.usedBytes)} из ${formatBytes(acc.limitBytes)}",
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { ratio },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = if (ratio > 0.9f) Color(0xFFEF5350) else palette.accent,
                        trackColor = palette.surfaceSoft,
                    )
                }
            }

            // Backups Card
            StudioCard(
                title = "Бэкапы (Spotishit/Backups)",
                trailing = {
                    SpotifyPrimaryPillButton(
                        text = "Сохранить бэкап сейчас",
                        icon = Icons.Default.Save,
                        enabled = !state.busy,
                        onClick = { container.backupToGoogleDrive() },
                    )
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Автобэкап", color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("Автоматически сохранять настройки и плейлисты", color = palette.textSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = state.autoSyncEnabled,
                        onCheckedChange = { container.googleDrive.setAutoSyncEnabled(it) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Хранить треки в облаке", color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("Показывать и синхронизировать Spotishit/Music", color = palette.textSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = state.keepSongsEnabled,
                        onCheckedChange = { container.googleDrive.setKeepSongsEnabled(it) },
                    )
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = palette.outline.copy(alpha = 0.45f))
                Spacer(Modifier.height(12.dp))

                if (state.backups.isEmpty()) {
                    Text(
                        "Резервные копии ещё не найдены. Нажмите «Сохранить бэкап сейчас», чтобы создать копию этого ПК.",
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.backups.forEach { device ->
                            BackupDeviceRow(
                                device = device,
                                isCurrentPc = device.deviceId == ownDeviceId,
                                onRestore = {
                                    val target = device.primaryDesktopBackup
                                    if (target != null) {
                                        container.restoreFromGoogleDrive(target.id)
                                    } else {
                                        container.showToast("Этот бэкап создан на Android — используйте «Открыть в Google Диске» для просмотра")
                                    }
                                },
                                onDelete = {
                                    container.scope.launch { container.googleDrive.deleteBackup(device) }
                                },
                            )
                        }
                    }
                }
            }

            // Cloud Songs Card
            StudioCard(
                title = "Облачные треки (Spotishit/Music)",
                trailing = {
                    SpotifyPrimaryPillButton(
                        text = if (currentTrack != null) "Загрузить текущий трек" else "Нет активного трека",
                        icon = Icons.Default.CloudUpload,
                        enabled = !state.busy && currentTrack != null,
                        onClick = { currentTrack?.let(container::uploadTrackToGoogleDrive) },
                    )
                },
            ) {
                if (state.cloudSongs.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = palette.textSecondary.copy(alpha = 0.6f),
                            modifier = Modifier.size(30.dp),
                        )
                        Text(
                            "В папке Spotishit/Music пока нет треков",
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Загружайте локальные или закэшированные треки с ПК либо синхронизируйте их с телефона.",
                            color = palette.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.cloudSongs.forEach { song ->
                            CloudSongRow(
                                song = song,
                                onPlay = { container.playDriveCloudSong(song) },
                                onDelete = {
                                    container.scope.launch { container.googleDrive.deleteCloudSong(song) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisconnectedDriveContent(
    container: AppContainer,
    busy: Boolean,
) {
    val palette = LocalSpotishitPalette.current
    var clientId by remember { mutableStateOf(container.googleDrive.savedClientId()) }
    var clientSecret by remember { mutableStateOf(container.googleDrive.savedClientSecret()) }
    var showTokenFallback by remember { mutableStateOf(false) }
    var accessTokenDraft by remember { mutableStateOf("") }

    StudioCard(
        title = "Вход через Google OAuth (Desktop)",
        trailing = {
            SpotifyOutlinedPillButton(
                text = "Google Cloud Console",
                icon = Icons.Default.OpenInBrowser,
                onClick = { openExternalUrl("https://console.cloud.google.com/apis/credentials") },
            )
        },
    ) {
        Text(
            "Авторизация выполняется локально через браузер (OAuth 2.0 Loopback PKCE). " +
                "Приложение запрашивает доступ только к файлам, которые создаёт само (drive.file и drive.appdata).",
            color = palette.textSecondary,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = clientId,
            onValueChange = { clientId = it },
            label = { Text("OAuth Client ID (Desktop app)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = clientSecret,
            onValueChange = { clientSecret = it },
            label = { Text("OAuth Client Secret (необязательно)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
        )
        Spacer(Modifier.height(14.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SpotifyPrimaryPillButton(
                text = "Войти через Google",
                icon = Icons.Default.Cloud,
                enabled = !busy && clientId.isNotBlank(),
                onClick = {
                    container.scope.launch {
                        container.googleDrive.connectWithOAuth(
                            clientId = clientId,
                            clientSecret = clientSecret,
                            openBrowser = ::openExternalUrl,
                        )
                    }
                },
            )
        }

        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = palette.outline.copy(alpha = 0.4f))
        Spacer(Modifier.height(12.dp))
        Text("Как получить Client ID за 1 минуту:", color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            "1. Откройте Google Cloud Console и включите Google Drive API.\n" +
                "2. В разделе Credentials создайте OAuth client ID → тип Desktop app.\n" +
                "3. Скопируйте Client ID (и Client Secret, если выдан) выше и нажмите «Войти через Google».",
            color = palette.textSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }

    StudioCard(
        title = "Вход по Access Token",
        trailing = {
            IconButton(onClick = { showTokenFallback = !showTokenFallback }) {
                Icon(
                    imageVector = if (showTokenFallback) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = palette.textSecondary,
                )
            }
        },
    ) {
        Text(
            "Резервный способ для быстрого теста с готовым OAuth Bearer-токеном (например, из OAuth Playground).",
            color = palette.textSecondary,
            fontSize = 12.sp,
        )
        AnimatedVisibility(visible = showTokenFallback) {
            Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = accessTokenDraft,
                    onValueChange = { accessTokenDraft = it },
                    label = { Text("Google Access Token (ya29.…)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpotifyPrimaryPillButton(
                        text = "Подключить по токену",
                        enabled = !busy && accessTokenDraft.isNotBlank(),
                        onClick = {
                            val token = accessTokenDraft
                            container.scope.launch {
                                container.googleDrive.connectWithAccessToken(token)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BackupDeviceRow(
    device: DriveBackupDevice,
    isCurrentPc: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val isDesktopBackup = device.primaryDesktopBackup != null
    val formattedTime = remember(device.savedAt) {
        runCatching { driveDateFormatter.format(Instant.parse(device.savedAt)) }
            .getOrDefault(device.savedAt)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(style.controlRadius))
            .background(palette.surfaceSoft.copy(alpha = 0.6f))
            .border(1.dp, palette.outline.copy(alpha = 0.35f), RoundedCornerShape(style.controlRadius))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (isDesktopBackup) Icons.Default.FolderOpen else Icons.Default.PhoneAndroid,
            contentDescription = null,
            tint = if (isCurrentPc) palette.accent else palette.textSecondary,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    device.name,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isCurrentPc) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.accent.copy(alpha = 0.2f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text("Этот ПК", color = palette.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text(
                "${device.model} · $formattedTime · ${device.files.size} файл. · ${formatBytes(device.totalBytes)}",
                color = palette.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isDesktopBackup) {
            SpotifyOutlinedPillButton(
                text = "Восстановить",
                icon = Icons.Default.Restore,
                onClick = onRestore,
            )
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = "Удалить бэкап", tint = palette.textSecondary)
        }
    }
}

@Composable
private fun CloudSongRow(
    song: DriveCloudSong,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(style.controlRadius))
            .background(palette.surfaceSoft.copy(alpha = 0.45f))
            .clickable(onClick = onPlay)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ArtworkThumbnail(
            artworkUrl = song.coverUrl.takeIf { it.isNotBlank() },
            size = 44.dp,
            shape = RoundedCornerShape(8.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                song.title,
                color = palette.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { song.fileName },
                color = palette.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val meta = listOfNotNull(
            song.quality.takeIf { it.isNotBlank() } ?: song.container.uppercase().takeIf { it.isNotBlank() },
            formatBytes(song.sizeBytes).takeIf { song.sizeBytes > 0L },
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(meta, color = palette.textSecondary, fontSize = 11.sp)
        }
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = onPlay) {
            Icon(Icons.Default.PlayArrow, contentDescription = "Играть", tint = palette.accent)
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = "Удалить", tint = palette.textSecondary)
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 Б"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f КБ", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f МБ", mb)
    return String.format(Locale.US, "%.2f ГБ", mb / 1024.0)
}

private fun openExternalUrl(url: String) {
    runCatching { Desktop.getDesktop().browse(URI(url)) }
}
