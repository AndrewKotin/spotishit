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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.state.BrowserLoginProfile
import com.music.spotui.desktop.state.BrowserSessionLoginHelper
import com.music.spotui.desktop.streaming.StreamingServiceId
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import com.music.spotui.desktop.theme.LocalSpotishitStyle
import com.music.spotui.desktop.ui.components.ArtworkThumbnail
import com.music.spotui.desktop.ui.components.SpotifyPillChip
import com.music.spotui.desktop.ui.components.trackTextInputFocus
import com.music.spotui.desktop.streaming.SpotifyCatalogService.Companion.bestUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI

private data class ServiceCardSpec(
    val id: StreamingServiceId?,
    val title: String,
    val icon: ImageVector,
    val brandColor: Color,
)

/**
 * Unified «Стриминговые сервисы» authentication hub supporting 1-click browser sign-in
 * (Spotify, YouTube Music, Apple Music, Tidal, Deezer, SoundCloud), Plex PIN OAuth,
 * Jellyfin/Subsonic credentials, and Offline mode — with zero manual cookie copy-paste.
 */
@Composable
fun StreamingServicesScreen(
    container: AppContainer,
    onOpenSpotifyFallback: () -> Unit = {},
) {
    val palette = LocalSpotishitPalette.current
    val style = LocalSpotishitStyle.current
    val authState by container.spotifyAuthState.collectAsState()
    val servicesState by container.streamingServices.state.collectAsState()
    val settings by container.settingsRepository.settings.collectAsState()

    var activeLoginJob by remember { mutableStateOf<Job?>(null) }
    var serverDialogService by remember { mutableStateOf<StreamingServiceId?>(null) }
    var showYandexDialog by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { activeLoginJob?.cancel() }
    }

    fun startBrowserLogin(service: StreamingServiceId, profile: BrowserLoginProfile) {
        if (!BrowserSessionLoginHelper.isSupportedBrowserAvailable()) {
            BrowserSessionLoginHelper.openInDefaultBrowser(profile.loginUrl)
            container.showToast("Открыт браузер по умолчанию для входа в ${profile.displayName}")
            if (service == StreamingServiceId.SPOTIFY) {
                onOpenSpotifyFallback()
            }
            return
        }
        activeLoginJob?.cancel()
        container.streamingServices.setBusy(service, "Подготовка браузера для входа в ${profile.displayName}…")
        activeLoginJob = container.scope.launch {
            try {
                val res = BrowserSessionLoginHelper.launchAndCaptureSession(
                    profile = profile,
                    appDataDir = container.appDataDir,
                    onStatus = { msg -> container.streamingServices.setBusy(service, msg) },
                )
                res.onSuccess { captured ->
                    if (service == StreamingServiceId.SPOTIFY) {
                        val signIn = container.signInSpotify(captured)
                        if (signIn.isSuccess) {
                            container.streamingServices.setBusy(null, "")
                        } else {
                            container.streamingServices.setError(signIn.exceptionOrNull()?.message)
                        }
                    } else if (service == StreamingServiceId.YOUTUBE_MUSIC) {
                        val ytRes = container.streamingServices.connectYouTubeMusic(captured)
                        if (ytRes.isFailure) {
                            container.streamingServices.setError(ytRes.exceptionOrNull()?.message)
                        }
                    } else if (service == StreamingServiceId.YANDEX_MUSIC) {
                        val ymRes = container.streamingServices.connectYandexMusic(captured)
                        if (ymRes.isFailure) {
                            container.streamingServices.setError(ymRes.exceptionOrNull()?.message)
                        }
                    } else {
                        val webRes = container.streamingServices.connectWebService(service, captured)
                        if (webRes.isFailure) {
                            container.streamingServices.setError(webRes.exceptionOrNull()?.message)
                        }
                    }
                }.onFailure { err ->
                    if (err !is CancellationException) {
                        container.streamingServices.setError(err.message)
                    } else {
                        container.streamingServices.setBusy(null, "")
                    }
                }
            } finally {
                activeLoginJob = null
            }
        }
    }

    fun startPlexLogin() {
        activeLoginJob?.cancel()
        activeLoginJob = container.scope.launch {
            try {
                container.streamingServices.connectPlexWithPin(
                    openBrowser = { url -> BrowserSessionLoginHelper.openInDefaultBrowser(url) },
                )
            } finally {
                activeLoginJob = null
            }
        }
    }

    fun startTidalDeviceLogin() {
        activeLoginJob?.cancel()
        activeLoginJob = container.scope.launch {
            try {
                container.streamingServices.connectTidalWithDeviceCode(
                    openBrowser = { url -> BrowserSessionLoginHelper.openInDefaultBrowser(url) },
                )
            } finally {
                activeLoginJob = null
            }
        }
    }

    fun startJellyfinQuickConnect(serverUrl: String) {
        activeLoginJob?.cancel()
        activeLoginJob = container.scope.launch {
            try {
                container.streamingServices.connectJellyfinWithQuickConnect(
                    serverUrl = serverUrl,
                    openBrowser = { url -> BrowserSessionLoginHelper.openInDefaultBrowser(url) },
                )
            } finally {
                activeLoginJob = null
            }
        }
    }

    val cards = remember {
        listOf(
            ServiceCardSpec(StreamingServiceId.YOUTUBE_MUSIC, "YouTube Music", Icons.Default.PlayCircle, Color(0xFFFF0033)),
            ServiceCardSpec(StreamingServiceId.SPOTIFY, "Spotify", Icons.Default.GraphicEq, Color(0xFF1ED760)),
            ServiceCardSpec(StreamingServiceId.APPLE_MUSIC, "Apple Music", Icons.Default.MusicNote, Color(0xFFFA2D48)),
            ServiceCardSpec(StreamingServiceId.TIDAL, "Tidal", Icons.Default.Album, Color(0xFF00E5FF)),
            ServiceCardSpec(StreamingServiceId.DEEZER, "Deezer", Icons.Default.GraphicEq, Color(0xFFA238FF)),
            ServiceCardSpec(StreamingServiceId.JELLYFIN, "Jellyfin", Icons.Default.Dns, Color(0xFFAA5CC3)),
            ServiceCardSpec(StreamingServiceId.PLEX, "Plex", Icons.Default.Podcasts, Color(0xFFE5A00D)),
            ServiceCardSpec(StreamingServiceId.SUBSONIC, "Subsonic", Icons.Default.Storage, Color(0xFFFF8C42)),
            ServiceCardSpec(StreamingServiceId.SOUNDCLOUD, "SoundCloud", Icons.Default.GraphicEq, Color(0xFFFF5500)),
            ServiceCardSpec(StreamingServiceId.YANDEX_MUSIC, "Яндекс Музыка", Icons.Default.MusicNote, Color(0xFFFFCC00)),
            ServiceCardSpec(null, "Офлайн", Icons.Default.CloudOff, palette.accent),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(
            text = "Стриминговые сервисы",
            fontSize = 26.sp,
            fontWeight = FontWeight.ExtraBold,
            color = palette.textPrimary,
        )

        // Active user banner (mirrors the user's reference screenshot)
        val user = authState.user
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        ) {
            if (authState.isSignedIn && user != null) {
                ArtworkThumbnail(
                    artworkUrl = user.images.bestUrl(),
                    size = 56.dp,
                    shape = CircleShape,
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(palette.surfaceSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "S",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (authState.isSignedIn && user != null) {
                        user.displayName?.ifBlank { user.id } ?: user.id
                    } else {
                        "Гостевой режим"
                    },
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                )
                val subtitle = buildList {
                    if (authState.isSignedIn && user != null) {
                        add("Spotify · ${user.id}")
                    } else {
                        add("Войдите в один или несколько сервисов ниже")
                    }
                    if (servicesState.sessions.isNotEmpty()) {
                        add("+${servicesState.sessions.size} подкл.")
                    }
                }.joinToString("  •  ")
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                )
            }
        }

        // Busy login status bar
        if (servicesState.busyService != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(style.cardRadius))
                    .background(palette.surfaceRaised)
                    .border(1.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(style.cardRadius))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = palette.accent,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = servicesState.statusMessage.ifBlank { "Авторизация…" },
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (servicesState.activeAuthCode.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.accent.copy(alpha = 0.22f))
                                    .border(1.dp, palette.accent.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = servicesState.activeAuthCode,
                                    color = palette.accent,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    if (servicesState.activeAuthUrl.isNotBlank()) {
                        Text(
                            text = servicesState.activeAuthUrl,
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val busyLoginUrl = servicesState.activeAuthUrl.takeIf { it.isNotBlank() } ?: when (servicesState.busyService) {
                    StreamingServiceId.SPOTIFY -> BrowserLoginProfile.SPOTIFY.loginUrl
                    StreamingServiceId.YOUTUBE_MUSIC -> BrowserLoginProfile.YOUTUBE_MUSIC.loginUrl
                    StreamingServiceId.APPLE_MUSIC -> BrowserLoginProfile.APPLE_MUSIC.loginUrl
                    StreamingServiceId.TIDAL -> BrowserLoginProfile.TIDAL.loginUrl
                    StreamingServiceId.DEEZER -> BrowserLoginProfile.DEEZER.loginUrl
                    StreamingServiceId.SOUNDCLOUD -> BrowserLoginProfile.SOUNDCLOUD.loginUrl
                    StreamingServiceId.YANDEX_MUSIC -> "https://oauth.yandex.ru/authorize?response_type=token&client_id=23cabbbdc6cd418abb4b39c32c41195d"
                    StreamingServiceId.PLEX -> "https://app.plex.tv/auth"
                    else -> null
                }
                if (busyLoginUrl != null) {
                    IconButton(
                        onClick = {
                            BrowserSessionLoginHelper.copyToClipboard(busyLoginUrl)
                            container.showToast("Ссылка авторизации скопирована")
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Скопировать ссылку",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    TextButton(
                        onClick = { BrowserSessionLoginHelper.openInDefaultBrowser(busyLoginUrl) },
                    ) {
                        Text("Открыть в браузере", color = palette.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
                TextButton(
                    onClick = {
                        activeLoginJob?.cancel()
                        activeLoginJob = null
                        container.streamingServices.setBusy(null, "")
                    },
                ) {
                    Text("Отмена", color = palette.textSecondary)
                }
            }
        }

        // Error banner
        val err = servicesState.lastError
        if (!err.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(style.cardRadius))
                    .background(Color(0x33EF4444))
                    .border(1.dp, Color(0x66EF4444), RoundedCornerShape(style.cardRadius))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(err, color = Color(0xFFFFB4B4), fontSize = 12.sp)
            }
        }

        // 2-column service grid
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            cards.chunked(2).forEach { rowSpecs ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowSpecs.forEach { spec ->
                        val isOfflineCard = spec.id == null
                        val isConnected = when (spec.id) {
                            StreamingServiceId.SPOTIFY -> authState.isSignedIn
                            null -> settings.offlineMode
                            else -> servicesState.isConnected(spec.id)
                        }
                        val subLabel = when {
                            isOfflineCard && settings.offlineMode -> "Включён"
                            isOfflineCard -> null
                            spec.id == StreamingServiceId.SPOTIFY && authState.isSignedIn -> "Используется"
                            isConnected -> {
                                val label = servicesState.sessionFor(spec.id)?.accountLabel.orEmpty()
                                if (label.isNotBlank() && label != spec.title) "Подключено · $label" else "Подключено"
                            }
                            else -> null
                        }
                        val rightText = when {
                            isOfflineCard -> if (settings.offlineMode) "Выкл" else ""
                            isConnected -> ""
                            spec.id == StreamingServiceId.YOUTUBE_MUSIC -> "Гость / Войти"
                            else -> "Войти"
                        }

                        ServiceAuthTile(
                            title = spec.title,
                            subtitle = subLabel,
                            rightLabel = rightText,
                            icon = spec.icon,
                            iconTint = if (isConnected) spec.brandColor else palette.textSecondary.copy(alpha = 0.65f),
                            active = isConnected,
                            showLogout = isConnected && !isOfflineCard,
                            onClick = {
                                when (spec.id) {
                                    null -> container.updateSettings { it.copy(offlineMode = !it.offlineMode) }
                                    StreamingServiceId.SPOTIFY -> {
                                        if (BrowserSessionLoginHelper.isSupportedBrowserAvailable()) {
                                            startBrowserLogin(StreamingServiceId.SPOTIFY, BrowserLoginProfile.SPOTIFY)
                                        } else {
                                            onOpenSpotifyFallback()
                                        }
                                    }
                                    StreamingServiceId.YOUTUBE_MUSIC ->
                                        startBrowserLogin(StreamingServiceId.YOUTUBE_MUSIC, BrowserLoginProfile.YOUTUBE_MUSIC)
                                    StreamingServiceId.APPLE_MUSIC ->
                                        startBrowserLogin(StreamingServiceId.APPLE_MUSIC, BrowserLoginProfile.APPLE_MUSIC)
                                    StreamingServiceId.TIDAL -> startTidalDeviceLogin()
                                    StreamingServiceId.DEEZER ->
                                        startBrowserLogin(StreamingServiceId.DEEZER, BrowserLoginProfile.DEEZER)
                                    StreamingServiceId.SOUNDCLOUD ->
                                        startBrowserLogin(StreamingServiceId.SOUNDCLOUD, BrowserLoginProfile.SOUNDCLOUD)
                                    StreamingServiceId.YANDEX_MUSIC -> showYandexDialog = true
                                    StreamingServiceId.PLEX -> startPlexLogin()
                                    StreamingServiceId.JELLYFIN -> serverDialogService = StreamingServiceId.JELLYFIN
                                    StreamingServiceId.SUBSONIC -> serverDialogService = StreamingServiceId.SUBSONIC
                                }
                            },
                            onLogout = {
                                if (spec.id == StreamingServiceId.SPOTIFY) {
                                    container.scope.launch { container.signOutSpotify() }
                                } else if (spec.id != null) {
                                    container.streamingServices.disconnect(spec.id)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowSpecs.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // Footer with persistent profile reset & fallback link
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Plex / Tidal / Jellyfin используют прямую ссылку в основном браузере; остальные — общий постоянный профиль входа.",
                fontSize = 11.sp,
                color = palette.textSecondary.copy(alpha = 0.75f),
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        BrowserSessionLoginHelper.clearPersistentProfile(container.appDataDir)
                        container.showToast("Постоянный профиль входа сброшен")
                    },
                ) {
                    Text("Сбросить профиль входа", fontSize = 11.sp, color = palette.textSecondary)
                }
                TextButton(onClick = onOpenSpotifyFallback) {
                    Text("Аккаунты Spotify", fontSize = 11.sp, color = palette.textSecondary)
                }
            }
        }
    }

    val activeServerDialog = serverDialogService
    if (showYandexDialog) {
        YandexMusicLoginDialog(
            busy = servicesState.busyService == StreamingServiceId.YANDEX_MUSIC,
            error = servicesState.lastError,
            onDismiss = { showYandexDialog = false },
            onBrowserLogin = {
                showYandexDialog = false
                startBrowserLogin(StreamingServiceId.YANDEX_MUSIC, BrowserLoginProfile.YANDEX_MUSIC)
            },
            onSubmit = { tokenOrCookie ->
                container.scope.launch {
                    val res = container.streamingServices.connectYandexMusic(tokenOrCookie)
                    if (res.isSuccess) showYandexDialog = false
                }
            },
        )
    }
    if (activeServerDialog != null) {
        SelfHostedLoginDialog(
            service = activeServerDialog,
            busy = servicesState.busyService == activeServerDialog,
            error = servicesState.lastError,
            onDismiss = { serverDialogService = null },
            onQuickConnect = if (activeServerDialog == StreamingServiceId.JELLYFIN) { url ->
                serverDialogService = null
                startJellyfinQuickConnect(url)
            } else null,
            onSubmit = { url, user, pass ->
                container.scope.launch {
                    val res = if (activeServerDialog == StreamingServiceId.JELLYFIN) {
                        container.streamingServices.connectJellyfin(url, user, pass)
                    } else {
                        container.streamingServices.connectSubsonic(url, user, pass)
                    }
                    if (res.isSuccess) serverDialogService = null
                }
            },
        )
    }
}

@Composable
private fun ServiceAuthTile(
    title: String,
    subtitle: String?,
    rightLabel: String,
    icon: ImageVector,
    iconTint: Color,
    active: Boolean,
    showLogout: Boolean,
    onClick: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalSpotishitPalette.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(14.dp)
    val dashColor = palette.outline.copy(alpha = if (hovered) 0.9f else 0.55f)

    Box(
        modifier = modifier
            .height(68.dp)
            .clip(shape)
            .background(
                when {
                    active -> palette.surfaceRaised
                    hovered -> palette.surfaceSoft.copy(alpha = 0.65f)
                    else -> palette.surface.copy(alpha = 0.55f)
                },
            )
            .then(
                if (active) {
                    Modifier.border(1.2.dp, palette.textPrimary.copy(alpha = 0.65f), shape)
                } else {
                    Modifier.drawBehind {
                        drawRoundRect(
                            color = dashColor,
                            cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                            style = Stroke(
                                width = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
                            ),
                        )
                    }
                },
            )
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    color = if (active || hovered) palette.textPrimary else palette.textSecondary,
                    fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = palette.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showLogout) {
                IconButton(onClick = onLogout, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = "Выйти",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else if (rightLabel.isNotBlank()) {
                Text(
                    text = rightLabel,
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SelfHostedLoginDialog(
    service: StreamingServiceId,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onQuickConnect: ((serverUrl: String) -> Unit)? = null,
    onSubmit: (serverUrl: String, username: String, password: String) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    var serverUrl by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var useQuickConnect by remember(service) { mutableStateOf(onQuickConnect != null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceRaised,
        shape = RoundedCornerShape(14.dp),
        title = {
            Text(
                text = "Подключение к ${service.displayName}",
                color = palette.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (onQuickConnect != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpotifyPillChip(
                            label = "Quick Connect (код)",
                            selected = useQuickConnect,
                            onClick = { useQuickConnect = true },
                        )
                        SpotifyPillChip(
                            label = "Логин и пароль",
                            selected = !useQuickConnect,
                            onClick = { useQuickConnect = false },
                        )
                    }
                }
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = {
                        Text(
                            if (service == StreamingServiceId.JELLYFIN) "Адрес сервера (http://192.168.1.10:8096)"
                            else "Адрес сервера (http://192.168.1.10:4533)",
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                )
                if (useQuickConnect && onQuickConnect != null) {
                    Text(
                        text = "Появится 6-значный код и ссылка на Quick Connect — введите код в основном браузере, где вы уже вошли в Jellyfin.",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                    )
                } else {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Имя пользователя") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Пароль") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                    )
                }
                if (!error.isNullOrBlank()) {
                    Text(error, color = palette.highlight, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            if (useQuickConnect && onQuickConnect != null) {
                SpotifyPrimaryPillButton(
                    text = if (busy) "Запрос…" else "Получить код",
                    enabled = !busy && serverUrl.isNotBlank(),
                    onClick = { onQuickConnect(serverUrl) },
                )
            } else {
                SpotifyPrimaryPillButton(
                    text = if (busy) "Подключение…" else "Войти",
                    enabled = !busy && serverUrl.isNotBlank() && username.isNotBlank(),
                    onClick = { onSubmit(serverUrl, username, password) },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = palette.textSecondary)
            }
        },
    )
}

@Composable
private fun YandexMusicLoginDialog(
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onBrowserLogin: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val palette = LocalSpotishitPalette.current
    var input by remember { mutableStateOf("") }
    val oauthUrl = "https://oauth.yandex.ru/authorize?response_type=token&client_id=23cabbbdc6cd418abb4b39c32c41195d"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceRaised,
        shape = RoundedCornerShape(14.dp),
        title = {
            Text("Подключение Яндекс Музыки", color = palette.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Откройте страницу OAuth в браузере, подтвердите доступ и вставьте итоговый URL (или токен) ниже. Либо войдите через окно браузера.",
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpotifyPillChip(
                        label = "Открыть OAuth",
                        selected = true,
                        onClick = { BrowserSessionLoginHelper.openInDefaultBrowser(oauthUrl) },
                    )
                    SpotifyPillChip(
                        label = "Войти в окне браузера",
                        selected = false,
                        onClick = onBrowserLogin,
                    )
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("URL с access_token=... или OAuth-токен") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus(),
                )
                if (!error.isNullOrBlank()) {
                    Text(error, color = palette.highlight, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            SpotifyPrimaryPillButton(
                text = if (busy) "Проверка…" else "Подключить",
                enabled = !busy && input.isNotBlank(),
                onClick = { onSubmit(input) },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = palette.textSecondary)
            }
        },
    )
}
