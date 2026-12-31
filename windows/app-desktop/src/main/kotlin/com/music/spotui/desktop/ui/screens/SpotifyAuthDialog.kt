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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.state.SpotifyBrowserLoginHelper
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import com.music.spotui.desktop.streaming.SpotifySessionManager
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.trackTextInputFocus
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.net.URI

private fun readClipboardText(): String? = runCatching {
    val cb = Toolkit.getDefaultToolkit().systemClipboard
    if (cb.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
        cb.getData(DataFlavor.stringFlavor) as? String
    } else null
}.getOrNull()

/**
 * Dialog for connecting / managing a Spotify account via `sp_dc` cookie in Spotify Desktop style.
 */
@Composable
fun SpotifyAuthDialog(
    container: AppContainer,
    onDismiss: () -> Unit,
) {
    val authState by container.spotifyAuthState.collectAsState()
    val palette = LocalSpotishitPalette.current
    var cookieInput by remember { mutableStateOf("") }
    var detectedClipboardCookie by remember { mutableStateOf<String?>(null) }
    val browserLoginAvailable = remember { SpotifyBrowserLoginHelper.isSupportedBrowserAvailable() }
    var browserLoginJob by remember { mutableStateOf<Job?>(null) }
    var browserLoginStatus by remember { mutableStateOf<String?>(null) }
    var browserLoginError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { browserLoginJob?.cancel() }
    }

    fun scanClipboard() {
        val clip = readClipboardText()?.trim().orEmpty()
        val (dc, _) = SpotifySessionManager.parseCookieInput(clip)
        detectedClipboardCookie = if (dc.length >= 20) clip else null
    }

    LaunchedEffect(Unit) {
        if (!authState.isSignedIn) scanClipboard()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceRaised,
        shape = RoundedCornerShape(12.dp),
        title = {
            Text(
                text = if (authState.isSignedIn) "Аккаунт Spotify подключён" else "Вход в аккаунт Spotify",
                color = palette.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (authState.isSignedIn && authState.user != null) {
                    val user = authState.user!!
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surfaceSoft)
                            .padding(12.dp),
                    ) {
                        ArtworkThumbnail(artworkUrl = user.images.bestUrl(), size = 48.dp, shape = CircleShape)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                user.displayName?.ifBlank { user.id } ?: user.id,
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Icon(Icons.Default.CheckCircle, null, tint = palette.accent, modifier = Modifier.size(14.dp))
                                Text("Главная, плейлисты, любимые и тексты синхронизированы", fontSize = 11.sp, color = palette.textSecondary)
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpotifyOutlinedPillButton(
                            text = "Синхронизировать",
                            icon = Icons.Default.Refresh,
                            onClick = { container.refreshSpotifyLibrary() },
                        )
                        SpotifyOutlinedPillButton(
                            text = "Выйти",
                            textColor = palette.highlight,
                            onClick = {
                                container.scope.launch {
                                    container.signOutSpotify()
                                    onDismiss()
                                }
                            },
                        )
                    }

                    val otherAccounts = authState.savedAccounts.filterNot { it.id == user.id }
                    if (otherAccounts.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            Text("Другие сохранённые аккаунты", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textSecondary)
                            otherAccounts.forEach { acc ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(palette.surface)
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    ArtworkThumbnail(artworkUrl = acc.avatarUrl, size = 32.dp, shape = CircleShape)
                                    Text(acc.displayName.ifBlank { acc.id }, color = palette.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    SpotifyPrimaryPillButton(
                                        text = "Войти",
                                        enabled = !authState.isConnecting,
                                        onClick = {
                                            container.scope.launch {
                                                if (container.switchSpotifyAccount(acc.id).isSuccess) onDismiss()
                                            }
                                        },
                                    )
                                    SpotifyOutlinedPillButton(
                                        text = "×",
                                        textColor = palette.highlight,
                                        onClick = { container.scope.launch { container.removeSpotifyAccount(acc.id) } },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = if (authState.hasAnonymousCatalog) {
                            "Гостевой каталог уже активен — поиск и воспроизведение работают. Войдите в Spotify, чтобы загрузить свою медиатеку, миксы и тексты."
                        } else {
                            "Войдите в свой аккаунт Spotify, чтобы синхронизировать ленту «Главная», плейлисты, любимые треки и тексты."
                        },
                        fontSize = 13.sp,
                        color = palette.textSecondary,
                    )

                    if (authState.savedAccounts.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            Text("Сохранённые аккаунты (вход в 1 клик)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
                            authState.savedAccounts.forEach { acc ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(palette.surface)
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    ArtworkThumbnail(artworkUrl = acc.avatarUrl, size = 32.dp, shape = CircleShape)
                                    Text(acc.displayName.ifBlank { acc.id }, color = palette.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    SpotifyPrimaryPillButton(
                                        text = "Переключить",
                                        enabled = !authState.isConnecting,
                                        onClick = {
                                            container.scope.launch {
                                                if (container.switchSpotifyAccount(acc.id).isSuccess) onDismiss()
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (browserLoginAvailable) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.accent.copy(alpha = 0.12f))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Быстрый вход без DevTools",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.accent,
                            )
                            Text(
                                browserLoginStatus
                                    ?: "Откроется официальное окно входа Spotify. После авторизации сессия подключится автоматически, а временный профиль удалится.",
                                fontSize = 11.sp,
                                color = palette.textPrimary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (browserLoginJob?.isActive == true) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.accent)
                                    SpotifyOutlinedPillButton(
                                        text = "Отменить",
                                        onClick = {
                                            browserLoginJob?.cancel()
                                            browserLoginJob = null
                                            browserLoginStatus = null
                                        },
                                    )
                                } else {
                                    SpotifyPrimaryPillButton(
                                        text = "Войти в окне Spotify",
                                        icon = Icons.AutoMirrored.Filled.Login,
                                        enabled = !authState.isConnecting,
                                        onClick = {
                                            browserLoginError = null
                                            browserLoginStatus = "Подготовка окна входа…"
                                            browserLoginJob = container.scope.launch {
                                                val res = SpotifyBrowserLoginHelper.launchAndCaptureCookie(
                                                    appDataDir = container.appDataDir,
                                                    onStatus = { st -> browserLoginStatus = st },
                                                )
                                                res.onSuccess { cookie ->
                                                    browserLoginStatus = "Подключение аккаунта…"
                                                    val signInRes = container.signInSpotify(cookie)
                                                    if (signInRes.isSuccess) {
                                                        browserLoginStatus = null
                                                        onDismiss()
                                                    } else {
                                                        browserLoginError = signInRes.exceptionOrNull()?.message
                                                        browserLoginStatus = null
                                                    }
                                                }.onFailure { err ->
                                                    if (err !is kotlinx.coroutines.CancellationException) {
                                                        browserLoginError = err.message
                                                    }
                                                    browserLoginStatus = null
                                                }
                                                browserLoginJob = null
                                            }
                                        },
                                    )
                                }
                            }
                            browserLoginError?.let { err ->
                                Text(err, color = palette.highlight, fontSize = 11.sp)
                            }
                        }
                    }

                    if (detectedClipboardCookie != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.accent.copy(alpha = 0.14f))
                                .padding(12.dp),
                        ) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Найден sp_dc в буфере обмена!", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                                Text("Можно подключиться сразу в 1 клик.", fontSize = 11.sp, color = palette.textPrimary)
                            }
                            SpotifyPrimaryPillButton(
                                text = "Подключить",
                                enabled = !authState.isConnecting,
                                onClick = {
                                    val raw = detectedClipboardCookie ?: return@SpotifyPrimaryPillButton
                                    container.scope.launch {
                                        val res = container.signInSpotify(raw)
                                        if (res.isSuccess) {
                                            detectedClipboardCookie = null
                                            cookieInput = ""
                                            onDismiss()
                                        }
                                    }
                                },
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpotifyOutlinedPillButton(
                            text = "Открыть Spotify",
                            icon = Icons.Default.OpenInBrowser,
                            onClick = {
                                runCatching {
                                    Desktop.getDesktop().browse(URI("https://open.spotify.com/"))
                                }.onFailure {
                                    container.showToast("Откройте https://open.spotify.com/ в браузере")
                                }
                            },
                        )
                        SpotifyOutlinedPillButton(
                            text = "Проверить буфер",
                            icon = Icons.Default.ContentPaste,
                            onClick = {
                                scanClipboard()
                                if (detectedClipboardCookie == null) {
                                    container.showToast("В буфере пока нет sp_dc / cURL")
                                }
                            },
                        )
                    }

                    SpotifyOutlinedPillButton(
                        text = "Импорт cookies.txt / JSON",
                        icon = Icons.Default.FolderOpen,
                        onClick = {
                            container.scope.launch(Dispatchers.IO) {
                                val file = container.platform.pickFile(
                                    title = "Выберите cookies.txt или JSON",
                                    filterDescription = "Файлы cookies (*.txt, *.json)",
                                    extensions = listOf("txt", "json"),
                                ) ?: return@launch
                                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
                                val (dc, _) = SpotifySessionManager.parseCookieInput(text)
                                if (dc.isNotBlank()) {
                                    val res = container.signInSpotify(text)
                                    if (res.isSuccess) onDismiss()
                                } else {
                                    container.showToast("В файле не найден cookie sp_dc")
                                }
                            }
                        },
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surface)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Самый быстрый способ (10 секунд):", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
                        Text("• Войдите на open.spotify.com и нажмите F12 → Network", fontSize = 11.sp, color = palette.textSecondary)
                        Text("• Правый клик по любому запросу → Copy as cURL (или Cookies → sp_dc)", fontSize = 11.sp, color = palette.textSecondary)
                        Text("• Нажмите «Проверить буфер» — формат cURL, JSON, cookies.txt и сам sp_dc поддерживаются автоматически", fontSize = 11.sp, color = palette.textSecondary)
                    }

                    OutlinedTextField(
                        value = cookieInput,
                        onValueChange = { cookieInput = it },
                        label = { Text("Вставьте sp_dc, cURL, Cookie: или JSON") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                    )

                    authState.lastError?.let { err ->
                        Text(err, color = palette.highlight, fontSize = 12.sp)
                    }

                    if (authState.isConnecting) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.accent)
                            Text(authState.statusMessage, fontSize = 12.sp, color = palette.textSecondary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!authState.isSignedIn) {
                SpotifyPrimaryPillButton(
                    text = "Подключить",
                    enabled = cookieInput.isNotBlank() && !authState.isConnecting,
                    onClick = {
                        container.scope.launch {
                            val res = container.signInSpotify(cookieInput)
                            if (res.isSuccess) {
                                cookieInput = ""
                                onDismiss()
                            }
                        }
                    },
                )
            } else {
                SpotifyPrimaryPillButton(text = "Готово", onClick = onDismiss)
            }
        },
        dismissButton = {
            if (!authState.isSignedIn) {
                TextButton(onClick = onDismiss) {
                    Text("Отмена", color = palette.textSecondary, fontWeight = FontWeight.Medium)
                }
            }
        },
    )
}
