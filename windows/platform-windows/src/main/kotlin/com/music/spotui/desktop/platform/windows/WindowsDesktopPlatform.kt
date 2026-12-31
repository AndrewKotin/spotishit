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

package com.music.spotui.desktop.platform.windows

import com.music.spotui.desktop.domain.model.RepeatMode
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.platform.DesktopPlatform
import com.music.spotui.desktop.platform.DesktopPlatformCallbacks
import com.music.spotui.desktop.platform.MediaKeyAction
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.Image
import java.awt.MouseInfo
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Windows 10/11 desktop integration using JNA + Win32 / WinRT APIs:
 * - System Tray icon delegating right-click to our modern dark Compose mini-player flyout
 * - Native Windows 10/11 SMTC v2 (artwork, metadata, live seekbar/timeline, shuffle, repeat)
 * - Rich Windows 11 Toast Notifications (`Win+N` Notification Center) with artwork & buttons
 * - Global hardware media keys (`VK_MEDIA_PLAY_PAUSE`, `NEXT`, `PREV`, `STOP`) via RegisterHotKey
 * - Native immersive dark title bar via DWM (`DWMWA_USE_IMMERSIVE_DARK_MODE`)
 * - Windows auto-start registry integration (`HKCU\...\Run`)
 */
class WindowsDesktopPlatform : DesktopPlatform {

    private interface DwmApi : StdCallLibrary {
        fun DwmSetWindowAttribute(
            hwnd: WinDef.HWND,
            dwAttribute: Int,
            pvAttribute: Pointer,
            cbAttribute: Int,
        ): Int

        companion object {
            val INSTANCE: DwmApi? = runCatching { Native.load("dwmapi", DwmApi::class.java) }.getOrNull()
        }
    }

    override val platformName: String = "Windows"
    override val supportsSystemTray: Boolean
        get() = runCatching { SystemTray.isSupported() }.getOrDefault(false)

    private var callbacks: DesktopPlatformCallbacks? = null
    @Volatile
    private var mainWindow: Window? = null
    private var trayIcon: TrayIcon? = null

    private val lastPopupTriggerMs = AtomicLong(0L)
    private val mediaKeysEnabled = AtomicBoolean(true)
    private val hotkeyThreadRunning = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private var hotkeyThread: Thread? = null
    private var hotkeyThreadId: Int = 0
    private var shutdownHook: Thread? = null

    private val smtc = WindowsSmtcController(
        onMediaAction = { action -> callbacks?.onMediaKey(action) },
        onSeekToMs = { posMs -> callbacks?.onSeekToMs(posMs) },
        onSetShuffle = { enabled -> callbacks?.onSetShuffle(enabled) },
        onSetRepeatMode = { mode -> callbacks?.onSetRepeatMode(mode) },
    )
    private val toastController = WindowsToastController(
        onMediaAction = { action -> callbacks?.onMediaKey(action) },
        onShowMainWindow = { callbacks?.onShowMainWindow() },
    )

    override fun prepareProcessIdentity(appDataDir: File) {
        WindowsAppIdentity.ensureRegistered(appDataDir)
    }

    override fun initialize(callbacks: DesktopPlatformCallbacks) {
        this.callbacks = callbacks
        setupSystemTray(callbacks)
        startMediaKeyListener()
    }

    private fun setupSystemTray(cb: DesktopPlatformCallbacks) {
        if (!supportsSystemTray) return
        runCatching {
            val tray = SystemTray.getSystemTray()
            // Intentionally pass null PopupMenu: right-click renders our modern dark Compose flyout
            val icon = TrayIcon(renderTrayIconImage(), "Spotishit Desktop", null).apply {
                isImageAutoSize = true
                addActionListener { cb.onShowMainWindow() }
                addMouseListener(object : MouseAdapter() {
                    override fun mouseReleased(e: MouseEvent) {
                        if (e.button == MouseEvent.BUTTON3 || e.isPopupTrigger) {
                            val now = System.currentTimeMillis()
                            val prev = lastPopupTriggerMs.get()
                            if (now - prev >= 180L && lastPopupTriggerMs.compareAndSet(prev, now)) {
                                val pt = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                                    ?: e.locationOnScreen
                                cb.onTrayMenuRequested(pt.x, pt.y)
                            }
                        } else if (e.button == MouseEvent.BUTTON1) {
                            cb.onShowMainWindow()
                        }
                    }
                })
            }
            tray.add(icon)
            trayIcon = icon
            val hook = Thread({
                trayIcon?.let { active ->
                    runCatching { SystemTray.getSystemTray().remove(active) }
                }
                trayIcon = null
            }, "spotishit-tray-cleanup")
            runCatching {
                Runtime.getRuntime().addShutdownHook(hook)
                shutdownHook = hook
            }
        }
    }

    override fun updateNowPlaying(
        track: Track?,
        isPlaying: Boolean,
        artworkFile: File?,
        positionMs: Long,
        durationMs: Long,
        shuffleEnabled: Boolean,
        repeatMode: RepeatMode,
    ) {
        val label = if (track != null) "${track.title} — ${track.displayArtist}" else "Ожидание"
        trayIcon?.toolTip = "Spotishit · $label".take(120)
        smtc.updateNowPlaying(
            track = track,
            isPlaying = isPlaying,
            artworkFile = artworkFile,
            positionMs = positionMs,
            durationMs = durationMs,
            shuffleEnabled = shuffleEnabled,
            repeatMode = repeatMode,
        )
    }

    override fun showNotification(title: String, message: String) {
        runCatching {
            trayIcon?.displayMessage(title, message, TrayIcon.MessageType.NONE)
        }
    }

    override fun showNowPlayingToast(
        track: Track,
        isPlaying: Boolean,
        artworkFile: File?,
        suppressPopup: Boolean,
    ) {
        toastController.showNowPlaying(
            track = track,
            isPlaying = isPlaying,
            artworkFile = artworkFile,
            suppressPopup = suppressPopup,
            onFailureFallback = {
                showNotification(track.title, "${track.displayArtist} · ${track.displayAlbum}")
            },
        )
    }

    override fun clearNowPlayingToast() {
        toastController.clearNowPlaying()
    }

    override fun setGlobalMediaKeysEnabled(enabled: Boolean) {
        mediaKeysEnabled.set(enabled)
    }

    override fun setSmtcEnabled(enabled: Boolean) {
        smtc.setEnabled(enabled)
    }

    override fun isLaunchAtStartupEnabled(): Boolean {
        if (!isWindowsOs()) return false
        return runCatching {
            Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY_PATH, RUN_VALUE_NAME)
        }.getOrDefault(false)
    }

    override fun setLaunchAtStartup(enabled: Boolean): Boolean {
        if (!isWindowsOs()) return false
        return runCatching {
            if (!enabled) {
                if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY_PATH, RUN_VALUE_NAME)) {
                    Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY_PATH, RUN_VALUE_NAME)
                }
                return@runCatching true
            }
            val exePath = resolvePackagedExecutablePath() ?: return@runCatching false
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, RUN_KEY_PATH)
            Advapi32Util.registrySetStringValue(
                WinReg.HKEY_CURRENT_USER,
                RUN_KEY_PATH,
                RUN_VALUE_NAME,
                "\"$exePath\" --minimized",
            )
            true
        }.getOrDefault(false)
    }

    private fun resolvePackagedExecutablePath(): String? {
        val cmd = ProcessHandle.current().info().command().orElse(null) ?: return null
        val file = File(cmd)
        return if (file.isFile && file.name.equals("Spotishit.exe", ignoreCase = true)) {
            file.absolutePath
        } else {
            null
        }
    }

    override fun applyNativeWindowChrome(window: Window, darkMode: Boolean) {
        mainWindow = window
        if (!isWindowsOs()) return
        runCatching {
            val dwm = DwmApi.INSTANCE ?: return
            val hwnd = WinDef.HWND(Native.getComponentPointer(window))
            val enabled = IntByReference(if (darkMode) 1 else 0)
            // Attribute 20 = DWMWA_USE_IMMERSIVE_DARK_MODE (Windows 10 2004+ / Windows 11)
            dwm.DwmSetWindowAttribute(hwnd, 20, enabled.pointer, 4)
            // Attribute 35 = DWMWA_CAPTION_COLOR (Windows 11) — blend title bar into pure black chrome
            val captionColor = IntByReference(if (darkMode) 0x00000000 else 0x00FFFFFF)
            dwm.DwmSetWindowAttribute(hwnd, 35, captionColor.pointer, 4)
            // Bind native Windows 10/11 SMTC media widget to this window handle
            smtc.attach(hwnd)
        }
    }

    override fun pickFolder(title: String): File? =
        if (isWindowsOs()) NativeWindowsFileDialogs.pickFolder(title, mainWindow) else null

    override fun pickFile(title: String, filterDescription: String, extensions: List<String>): File? =
        if (isWindowsOs()) NativeWindowsFileDialogs.pickFile(title, filterDescription, extensions, mainWindow) else null

    override fun saveFile(
        title: String,
        defaultFileName: String,
        filterDescription: String,
        extensions: List<String>,
    ): File? = if (isWindowsOs()) {
        NativeWindowsFileDialogs.saveFile(title, defaultFileName, filterDescription, extensions, mainWindow)
    } else null

    /**
     * Registers global hardware media keys on a dedicated Win32 message-pump thread.
     * Note: Win32 `RegisterHotKey` works cleanly even when minimized to the system tray.
     */
    private fun startMediaKeyListener() {
        if (!isWindowsOs()) return
        if (!hotkeyThreadRunning.compareAndSet(false, true)) return

        hotkeyThread = Thread({
            val user32 = User32.INSTANCE
            hotkeyThreadId = com.sun.jna.platform.win32.Kernel32.INSTANCE.GetCurrentThreadId()
            val registered = mutableListOf<Int>()
            val bindings = listOf(
                HOTKEY_PLAY_PAUSE to VK_MEDIA_PLAY_PAUSE,
                HOTKEY_NEXT to VK_MEDIA_NEXT_TRACK,
                HOTKEY_PREV to VK_MEDIA_PREV_TRACK,
                HOTKEY_STOP to VK_MEDIA_STOP,
            )
            for ((id, vk) in bindings) {
                if (user32.RegisterHotKey(null, id, 0, vk)) {
                    registered += id
                }
            }

            val msg = WinUser.MSG()
            while (hotkeyThreadRunning.get()) {
                val ret = user32.GetMessage(msg, null, 0, 0)
                if (ret <= 0) break
                if (msg.message == WinUser.WM_HOTKEY && mediaKeysEnabled.get()) {
                    val action = when (msg.wParam.toInt()) {
                        HOTKEY_PLAY_PAUSE -> MediaKeyAction.PLAY_PAUSE
                        HOTKEY_NEXT -> MediaKeyAction.NEXT
                        HOTKEY_PREV -> MediaKeyAction.PREVIOUS
                        HOTKEY_STOP -> MediaKeyAction.STOP
                        else -> null
                    }
                    if (action != null) callbacks?.onMediaKey(action)
                }
            }

            for (id in registered) {
                runCatching { user32.UnregisterHotKey(null, id) }
            }
        }, "spotishit-win32-mediakeys").apply {
            isDaemon = true
            start()
        }
    }

    private fun renderTrayIconImage(): Image {
        val size = 32
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0x00, 0x00, 0x00)
        g.fillOval(1, 1, size - 2, size - 2)
        g.color = Color(0x1E, 0xD7, 0x60)
        g.stroke = BasicStroke(2.2f)
        g.drawOval(2, 2, size - 4, size - 4)
        g.fillRoundRect(9, 13, 3, 10, 2, 2)
        g.fillRoundRect(14, 8, 4, 15, 2, 2)
        g.fillRoundRect(20, 11, 3, 12, 2, 2)
        g.dispose()
        return img
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        shutdownHook?.let { hook ->
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
        }
        shutdownHook = null
        runCatching { toastController.close() }
        runCatching { smtc.close() }
        hotkeyThreadRunning.set(false)
        if (hotkeyThreadId != 0 && isWindowsOs()) {
            runCatching {
                User32.INSTANCE.PostThreadMessage(hotkeyThreadId, WinUser.WM_QUIT, WinDef.WPARAM(0), WinDef.LPARAM(0))
            }
        }
        trayIcon?.let { icon ->
            runCatching { SystemTray.getSystemTray().remove(icon) }
        }
        trayIcon = null
    }

    companion object {
        private const val RUN_KEY_PATH = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
        private const val RUN_VALUE_NAME = "Spotishit"
        private const val INTERNET_SETTINGS_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"

        private const val HOTKEY_PLAY_PAUSE = 1001
        private const val HOTKEY_NEXT = 1002
        private const val HOTKEY_PREV = 1003
        private const val HOTKEY_STOP = 1004

        private const val VK_MEDIA_NEXT_TRACK = 0xB0
        private const val VK_MEDIA_PREV_TRACK = 0xB1
        private const val VK_MEDIA_STOP = 0xB2
        private const val VK_MEDIA_PLAY_PAUSE = 0xB3

        fun isWindowsOs(): Boolean =
            System.getProperty("os.name", "").contains("Windows", ignoreCase = true)

        fun prepareProcessIdentityStatic(appDataDir: File) {
            WindowsAppIdentity.ensureRegistered(appDataDir)
        }

        /**
         * Reads the current Windows system proxy configuration from `HKCU\...\Internet Settings`.
         * Returns `Triple(enabled, proxyServer, proxyOverride)` or `null` if unavailable.
         */
        fun readWindowsSystemProxy(): Triple<Boolean, String, String>? {
            if (!isWindowsOs()) return null
            return runCatching {
                val enabled = if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, INTERNET_SETTINGS_KEY, "ProxyEnable")) {
                    Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, INTERNET_SETTINGS_KEY, "ProxyEnable") == 1
                } else false
                val server = if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, INTERNET_SETTINGS_KEY, "ProxyServer")) {
                    Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, INTERNET_SETTINGS_KEY, "ProxyServer").orEmpty()
                } else ""
                val override = if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, INTERNET_SETTINGS_KEY, "ProxyOverride")) {
                    Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, INTERNET_SETTINGS_KEY, "ProxyOverride").orEmpty()
                } else ""
                Triple(enabled, server, override)
            }.getOrNull()
        }

        /**
         * Detects the user's default Windows HTTPS browser ProgId (e.g. `ChromeHTML`, `MSEdgeHTM`,
         * `BraveHTML`, `YandexBrowserHTML`, `OperaStable`, `VivaldiHTM`).
         */
        fun detectDefaultBrowserProgId(): String? {
            if (!isWindowsOs()) return null
            val key = "Software\\Microsoft\\Windows\\Shell\\Associations\\UrlAssociations\\https\\UserChoice"
            return runCatching {
                if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, key, "ProgId")) {
                    Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, key, "ProgId")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                } else null
            }.getOrNull()
        }
    }
}
