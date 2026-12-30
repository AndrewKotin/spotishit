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

import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.platform.DesktopPlatform
import com.music.spotui.desktop.platform.DesktopPlatformCallbacks
import com.music.spotui.desktop.platform.MediaKeyAction
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Windows 10/11 desktop integration using JNA + Win32 APIs:
 * - System Tray with live Now Playing status & quick transport controls
 * - Global hardware media keys (`VK_MEDIA_PLAY_PAUSE`, `NEXT`, `PREV`, `STOP`) via Win32 RegisterHotKey
 * - Native Windows notifications (tray toast)
 * - Native immersive dark title bar via DWM (`DWMWA_USE_IMMERSIVE_DARK_MODE`)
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
    private var nowPlayingItem: MenuItem? = null
    private var playPauseItem: MenuItem? = null

    private val mediaKeysEnabled = AtomicBoolean(true)
    private val hotkeyThreadRunning = AtomicBoolean(false)
    private var hotkeyThread: Thread? = null
    private var hotkeyThreadId: Int = 0
    private val smtc = WindowsSmtcController { action -> callbacks?.onMediaKey(action) }

    override fun initialize(callbacks: DesktopPlatformCallbacks) {
        this.callbacks = callbacks
        setupSystemTray(callbacks)
        startMediaKeyListener()
    }

    private fun setupSystemTray(cb: DesktopPlatformCallbacks) {
        if (!supportsSystemTray) return
        runCatching {
            val tray = SystemTray.getSystemTray()
            val popup = PopupMenu()

            val header = MenuItem("Spotishit · Пауза").apply { isEnabled = false }
            val playPause = MenuItem("Воспроизвести / Пауза").apply {
                addActionListener { cb.onMediaKey(MediaKeyAction.PLAY_PAUSE) }
            }
            val next = MenuItem("Следующий трек").apply {
                addActionListener { cb.onMediaKey(MediaKeyAction.NEXT) }
            }
            val prev = MenuItem("Предыдущий трек").apply {
                addActionListener { cb.onMediaKey(MediaKeyAction.PREVIOUS) }
            }
            val show = MenuItem("Открыть Spotishit").apply {
                addActionListener { cb.onShowMainWindow() }
            }
            val exit = MenuItem("Выход").apply {
                addActionListener { cb.onRequestExit() }
            }

            popup.add(header)
            popup.addSeparator()
            popup.add(playPause)
            popup.add(next)
            popup.add(prev)
            popup.addSeparator()
            popup.add(show)
            popup.add(exit)

            val icon = TrayIcon(renderTrayIconImage(), "Spotishit Desktop", popup).apply {
                isImageAutoSize = true
                addActionListener { cb.onShowMainWindow() }
                addMouseListener(object : MouseAdapter() {
                    override fun mouseClicked(e: MouseEvent) {
                        if (e.button == MouseEvent.BUTTON1 && e.clickCount >= 1) {
                            cb.onShowMainWindow()
                        }
                    }
                })
            }
            tray.add(icon)
            trayIcon = icon
            nowPlayingItem = header
            playPauseItem = playPause
        }
    }

    override fun updateNowPlaying(track: Track?, isPlaying: Boolean) {
        val status = if (isPlaying) "Играет" else "Пауза"
        val label = if (track != null) "${track.title} — ${track.displayArtist}" else "Ожидание"
        trayIcon?.toolTip = "Spotishit · $label".take(120)
        nowPlayingItem?.label = if (track != null) "$status: ${track.title}".take(60) else "Spotishit · Пауза"
        playPauseItem?.label = if (isPlaying) "Пауза" else "Воспроизвести"
        smtc.updateNowPlaying(track, isPlaying)
    }

    override fun showNotification(title: String, message: String) {
        runCatching {
            trayIcon?.displayMessage(title, message, TrayIcon.MessageType.NONE)
        }
    }

    override fun setGlobalMediaKeysEnabled(enabled: Boolean) {
        mediaKeysEnabled.set(enabled)
    }

    override fun setSmtcEnabled(enabled: Boolean) {
        smtc.setEnabled(enabled)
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
        // Pure black disc with Spotify Green (#1ED760) ring & equalizer bars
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
    }
}
