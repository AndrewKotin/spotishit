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

package com.music.spotui.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.music.spotui.desktop.domain.net.DesktopProxyManager
import com.music.spotui.desktop.domain.net.SystemProxySnapshot
import com.music.spotui.desktop.platform.windows.WindowsDesktopPlatform
import com.music.spotui.desktop.state.AppContainer
import com.music.spotui.desktop.state.SingleInstanceGuard
import com.music.spotui.desktop.theme.SpotishitDesktopTheme
import com.music.spotui.desktop.theme.paletteFor
import com.music.spotui.desktop.ui.components.LocalTextInputFocusGuard
import com.music.spotui.desktop.ui.components.TextInputFocusGuard
import com.music.spotui.desktop.ui.shell.DesktopShell
import com.music.spotui.desktop.ui.shell.KeyboardCommand
import com.music.spotui.desktop.ui.shell.TrayMiniPlayerWindow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.awt.Color as AwtColor
import java.awt.Dimension
import java.awt.Frame
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

private fun buildSpotishitAppIcon(): BitmapPainter {
    val size = 64
    val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    val g = img.createGraphics() as Graphics2D
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    // Match spotishit.ico and Windows tray icon: dark disc with Spotify Green (#1ED760) ring & equalizer bars
    g.color = AwtColor(0x1E, 0xD7, 0x60)
    g.fillOval(2, 2, size - 4, size - 4)
    g.color = AwtColor(0x0A, 0x0A, 0x0A)
    g.fillOval(7, 7, size - 14, size - 14)
    g.color = AwtColor(0x1E, 0xD7, 0x60)
    g.fillRoundRect(16, 26, 8, 19, 8, 8)
    g.fillRoundRect(28, 15, 8, 32, 8, 8)
    g.fillRoundRect(40, 22, 8, 24, 8, 8)
    g.dispose()
    return BitmapPainter(img.toComposeImageBitmap())
}

fun main(args: Array<String>) {
    val startMinimized = args.any { it.equals("--minimized", ignoreCase = true) }
    val externalFiles = args
        .filterNot { it.startsWith("--") }
        .map(::File)
        .filter { it.isFile }

    val appDataDir = AppContainer.defaultAppDataDir()

    // Install Windows system proxy selector BEFORE any HTTP client or window initializes
    if (WindowsDesktopPlatform.isWindowsOs()) {
        DesktopProxyManager.systemProxyReader = {
            WindowsDesktopPlatform.readWindowsSystemProxy()?.let { (enabled, server, override) ->
                SystemProxySnapshot(enabled = enabled, proxyServer = server, proxyOverride = override)
            }
        }
    }
    DesktopProxyManager.installAsJvmDefault()

    // Register explicit Windows AppUserModelID BEFORE creating any AWT/Compose window
    if (WindowsDesktopPlatform.isWindowsOs()) {
        WindowsDesktopPlatform.prepareProcessIdentityStatic(appDataDir)
    }

    // Ensure only one Spotishit instance runs at a time so tray icons never multiply
    val instanceGuard = SingleInstanceGuard(appDataDir)
    if (!instanceGuard.tryAcquireOrNotify(externalFiles)) {
        exitProcess(0)
    }

    application {
        val container = remember { AppContainer(appDataDir) }
        val exiting = remember { AtomicBoolean(false) }
        val settings by container.settingsRepository.settings.collectAsState()
        var windowVisible by remember { mutableStateOf(!startMinimized) }
        var mainAwtWindow by remember { mutableStateOf<Frame?>(null) }
        var trayPopupVisible by remember { mutableStateOf(false) }
        var trayPopupEverOpened by remember { mutableStateOf(false) }
        var trayAnchor by remember { mutableStateOf(0 to 0) }
        val keyCommands = remember { MutableSharedFlow<KeyboardCommand>(extraBufferCapacity = 16) }
        val textInputFocusGuard = remember { TextInputFocusGuard() }

        fun showAndFocusMainWindow() {
            windowVisible = true
            SwingUtilities.invokeLater {
                mainAwtWindow?.let { w ->
                    w.extendedState = w.extendedState and Frame.ICONIFIED.inv()
                    w.toFront()
                    w.requestFocus()
                }
            }
        }

        fun shutdownAndExit() {
            if (!exiting.compareAndSet(false, true)) return
            trayPopupVisible = false
            windowVisible = false
            runCatching { container.close() }
            runCatching { instanceGuard.close() }
            // Fail-safe so stray non-daemon OkHttp/AWT threads can never leave ghost tray processes
            Thread({
                runCatching { Thread.sleep(1_200L) }
                exitProcess(0)
            }, "spotishit-exit-watchdog").apply {
                isDaemon = true
                start()
            }
            exitApplication()
        }

        LaunchedEffect(Unit) {
            instanceGuard.setActivationHandler { files ->
                showAndFocusMainWindow()
                if (files.isNotEmpty()) {
                    container.openExternalAudioFiles(files)
                }
            }
            container.bindPlatform(
                onShowWindow = { showAndFocusMainWindow() },
                onExit = { shutdownAndExit() },
                onTrayMenuRequested = { x, y ->
                    SwingUtilities.invokeLater {
                        trayAnchor = x to y
                        trayPopupEverOpened = true
                        trayPopupVisible = !trayPopupVisible
                    }
                },
            )
            if (externalFiles.isNotEmpty()) {
                container.openExternalAudioFiles(externalFiles)
            }
        }

        val windowState = rememberWindowState(
            size = DpSize(1320.dp, 840.dp),
            position = WindowPosition(Alignment.Center),
        )
        val appIcon = remember { buildSpotishitAppIcon() }

        Window(
            onCloseRequest = {
                if (settings.minimizeToTrayOnClose && container.platform.supportsSystemTray) {
                    windowVisible = false
                } else {
                    shutdownAndExit()
                }
            },
            visible = windowVisible,
            state = windowState,
            title = "Spotishit",
            icon = appIcon,
            onPreviewKeyEvent = { event ->
                if (event.type != KeyEventType.KeyDown) return@Window false
                when {
                    event.isCtrlPressed && event.key == Key.F -> {
                        keyCommands.tryEmit(KeyboardCommand.OpenSearch); true
                    }
                    event.isCtrlPressed && event.key == Key.I -> {
                        keyCommands.tryEmit(KeyboardCommand.ToggleNerdStats); true
                    }
                    event.isCtrlPressed && event.key == Key.DirectionRight -> {
                        container.skipNext(); true
                    }
                    event.isCtrlPressed && event.key == Key.DirectionLeft -> {
                        container.skipPrevious(); true
                    }
                    event.isCtrlPressed && event.key == Key.DirectionUp -> {
                        container.adjustVolumeBy(0.05f); true
                    }
                    event.isCtrlPressed && event.key == Key.DirectionDown -> {
                        container.adjustVolumeBy(-0.05f); true
                    }
                    event.key == Key.Escape -> {
                        keyCommands.tryEmit(KeyboardCommand.ExitFullscreenLyrics); false
                    }
                    else -> false
                }
            },
            onKeyEvent = { event ->
                if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || textInputFocusGuard.isTextInputFocused) {
                    return@Window false
                }
                when (event.key) {
                    Key.Spacebar -> {
                        container.togglePlayPause(); true
                    }
                    Key.DirectionRight -> {
                        container.seekRelativeMs(5_000L); true
                    }
                    Key.DirectionLeft -> {
                        container.seekRelativeMs(-5_000L); true
                    }
                    Key.M -> {
                        container.toggleMute(); true
                    }
                    Key.L -> {
                        keyCommands.tryEmit(KeyboardCommand.ToggleFullscreenLyrics); true
                    }
                    else -> false
                }
            },
        ) {
            mainAwtWindow = window
            window.minimumSize = Dimension(980, 640)
            val skins by container.skinManager.skins.collectAsState()
            val activeSkin = remember(settings.activeSkinId, skins) {
                container.skinManager.findSkin(settings.activeSkinId)
            }
            val palette = activeSkin?.palette ?: paletteFor(settings.themePreset, settings.customAccentHex)
            LaunchedEffect(palette.isDark) {
                container.platform.applyNativeWindowChrome(window, darkMode = palette.isDark)
            }

            SpotishitDesktopTheme(
                preset = settings.themePreset,
                lookStyle = settings.lookStyle,
                customAccentHex = settings.customAccentHex,
                activeSkin = activeSkin,
            ) {
                CompositionLocalProvider(LocalTextInputFocusGuard provides textInputFocusGuard) {
                    DesktopShell(container = container, keyboardCommands = keyCommands)
                }
            }
        }

        if (trayPopupEverOpened) {
            val skins by container.skinManager.skins.collectAsState()
            val activeSkin = remember(settings.activeSkinId, skins) {
                container.skinManager.findSkin(settings.activeSkinId)
            }
            SpotishitDesktopTheme(
                preset = settings.themePreset,
                lookStyle = settings.lookStyle,
                customAccentHex = settings.customAccentHex,
                activeSkin = activeSkin,
            ) {
                TrayMiniPlayerWindow(
                    visible = trayPopupVisible,
                    anchorScreenX = trayAnchor.first,
                    anchorScreenY = trayAnchor.second,
                    container = container,
                    onDismiss = { trayPopupVisible = false },
                    onOpenMainWindow = { showAndFocusMainWindow() },
                    onOpenLyrics = {
                        showAndFocusMainWindow()
                        keyCommands.tryEmit(KeyboardCommand.OpenCenterLyrics)
                    },
                    onOpenAudioStudio = {
                        showAndFocusMainWindow()
                        keyCommands.tryEmit(KeyboardCommand.OpenAudioStudio)
                    },
                    onExit = { shutdownAndExit() },
                )
            }
        }
    }
}
