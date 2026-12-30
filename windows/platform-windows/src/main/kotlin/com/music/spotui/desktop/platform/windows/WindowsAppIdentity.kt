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

import com.sun.jna.Native
import com.sun.jna.WString
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.win32.StdCallLibrary
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.GeneralPath
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO

data class ToastActionIcons(
    val prev: File,
    val play: File,
    val pause: File,
    val next: File,
)

/**
 * Registers Spotishit's explicit Windows AppUserModelID (`Spotishit.Desktop.Player`) in HKCU
 * and assigns it to the current process so Windows 11 Toast notifications and SMTC cards
 * always display the Spotishit brand name and icon cleanly (even in portable mode).
 *
 * Also generates crisp monochrome Fluent-style PNG icons for Toast action buttons so Windows
 * never falls back to blue Unicode emoji squares.
 */
object WindowsAppIdentity {
    const val APP_USER_MODEL_ID = "Spotishit.Desktop.Player"
    private const val REG_KEY = "Software\\Classes\\AppUserModelId\\$APP_USER_MODEL_ID"
    private const val ICON_FILE_NAME = "spotishit-icon.png"
    private const val TOAST_ICONS_DIR_NAME = "toast-icons"

    private val initialized = AtomicBoolean(false)

    @Volatile
    private var cachedAppDataDir: File? = null

    @Volatile
    private var cachedToastIcons: ToastActionIcons? = null

    private interface Shell32AumidApi : StdCallLibrary {
        fun SetCurrentProcessExplicitAppUserModelID(appID: WString): Int

        companion object {
            val INSTANCE: Shell32AumidApi? =
                runCatching { Native.load("shell32", Shell32AumidApi::class.java) }.getOrNull()
        }
    }

    fun ensureRegistered(appDataDir: File) {
        cachedAppDataDir = appDataDir
        if (!WindowsDesktopPlatform.isWindowsOs()) return
        if (!initialized.compareAndSet(false, true)) return

        runCatching {
            appDataDir.mkdirs()
            val iconFile = File(appDataDir, ICON_FILE_NAME)
            if (!iconFile.isFile || iconFile.length() == 0L) {
                renderBrandIconPng(iconFile)
            }
            ensureToastActionIcons(appDataDir)

            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, REG_KEY)
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, REG_KEY, "DisplayName", "Spotishit")
            Advapi32Util.registrySetStringValue(
                WinReg.HKEY_CURRENT_USER,
                REG_KEY,
                "IconUri",
                iconFile.absolutePath,
            )
            Advapi32Util.registrySetStringValue(
                WinReg.HKEY_CURRENT_USER,
                REG_KEY,
                "IconBackgroundColor",
                "FF0A0A0A",
            )
        }.onFailure { err ->
            System.err.println("[AppIdentity] Registry setup failed: ${err.message}")
        }

        runCatching {
            val hr = Shell32AumidApi.INSTANCE?.SetCurrentProcessExplicitAppUserModelID(WString(APP_USER_MODEL_ID)) ?: 0
            if (hr < 0) {
                System.err.println("[AppIdentity] SetCurrentProcessExplicitAppUserModelID HRESULT=0x${hr.toUInt().toString(16)}")
            }
        }.onFailure { err ->
            System.err.println("[AppIdentity] SetCurrentProcessExplicitAppUserModelID failed: ${err.message}")
        }
    }

    fun getToastActionIcons(): ToastActionIcons? {
        cachedToastIcons?.let { return it }
        val dir = cachedAppDataDir ?: run {
            val base = System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home", ".")
            File(base, "SpotishitDesktop")
        }
        return runCatching { ensureToastActionIcons(dir) }.getOrNull()
    }

    fun ensureToastActionIcons(appDataDir: File): ToastActionIcons {
        val dir = File(appDataDir, TOAST_ICONS_DIR_NAME).apply { mkdirs() }
        val prev = File(dir, "prev.png")
        val play = File(dir, "play.png")
        val pause = File(dir, "pause.png")
        val next = File(dir, "next.png")

        if (!prev.isFile || prev.length() == 0L) renderActionIcon(prev) { g -> drawPrevGlyph(g) }
        if (!play.isFile || play.length() == 0L) renderActionIcon(play) { g -> drawPlayGlyph(g) }
        if (!pause.isFile || pause.length() == 0L) renderActionIcon(pause) { g -> drawPauseGlyph(g) }
        if (!next.isFile || next.length() == 0L) renderActionIcon(next) { g -> drawNextGlyph(g) }

        return ToastActionIcons(prev, play, pause, next).also { cachedToastIcons = it }
    }

    private fun renderActionIcon(target: File, drawGlyph: (Graphics2D) -> Unit) {
        val size = 48
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)

        // Subtle dark halo so monochrome white icons stay crisp on both dark & light Windows themes
        g.color = Color(0x00, 0x00, 0x00, 0x38)
        g.translate(0.0, 1.5)
        drawGlyph(g)
        g.translate(0.0, -1.5)

        g.color = Color(0xF5, 0xF5, 0xF5, 0xFF)
        drawGlyph(g)

        g.dispose()
        ImageIO.write(img, "png", target)
    }

    private fun drawPrevGlyph(g: Graphics2D) {
        g.fillRoundRect(11, 12, 5, 24, 4, 4)
        val tri = GeneralPath().apply {
            moveTo(17.5, 24.0)
            lineTo(36.0, 12.0)
            lineTo(36.0, 36.0)
            closePath()
        }
        g.fill(tri)
    }

    private fun drawNextGlyph(g: Graphics2D) {
        val tri = GeneralPath().apply {
            moveTo(12.0, 12.0)
            lineTo(30.5, 24.0)
            lineTo(12.0, 36.0)
            closePath()
        }
        g.fill(tri)
        g.fillRoundRect(32, 12, 5, 24, 4, 4)
    }

    private fun drawPauseGlyph(g: Graphics2D) {
        g.fillRoundRect(13, 12, 7, 24, 4, 4)
        g.fillRoundRect(28, 12, 7, 24, 4, 4)
    }

    private fun drawPlayGlyph(g: Graphics2D) {
        val tri = GeneralPath().apply {
            moveTo(15.0, 11.0)
            lineTo(37.0, 24.0)
            lineTo(15.0, 37.0)
            closePath()
        }
        g.fill(tri)
    }

    private fun renderBrandIconPng(target: File) {
        val size = 128
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0x0A, 0x0A, 0x0A)
        g.fillOval(4, 4, size - 8, size - 8)
        g.color = Color(0x1E, 0xD7, 0x60)
        g.stroke = BasicStroke(8f)
        g.drawOval(8, 8, size - 16, size - 16)
        g.fillRoundRect(34, 52, 16, 38, 12, 12)
        g.fillRoundRect(56, 30, 16, 64, 12, 12)
        g.fillRoundRect(78, 44, 16, 48, 12, 12)
        g.dispose()
        ImageIO.write(img, "png", target)
    }
}
