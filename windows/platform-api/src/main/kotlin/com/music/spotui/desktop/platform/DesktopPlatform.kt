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

package com.music.spotui.desktop.platform

import com.music.spotui.desktop.domain.model.RepeatMode
import com.music.spotui.desktop.domain.model.Track
import java.awt.Window
import java.io.Closeable
import java.io.File

enum class MediaKeyAction {
    PLAY_PAUSE,
    PLAY,
    PAUSE,
    NEXT,
    PREVIOUS,
    STOP,
}

interface DesktopPlatformCallbacks {
    fun onMediaKey(action: MediaKeyAction)
    fun onShowMainWindow()
    fun onRequestExit()
    fun onTrayMenuRequested(screenX: Int, screenY: Int) = Unit
    fun onSeekToMs(positionMs: Long) = Unit
    fun onSetShuffle(enabled: Boolean) = Unit
    fun onSetRepeatMode(mode: RepeatMode) = Unit
}

/**
 * OS-agnostic desktop integration contract.
 * Implemented by `platform-windows` today, and designed so future `platform-linux` (MPRIS2/AppIndicator)
 * and `platform-macos` (MPNowPlayingInfoCenter/NSStatusItem) drop in without touching UI or domain code.
 */
interface DesktopPlatform : Closeable {
    val platformName: String
    val supportsSystemTray: Boolean

    fun prepareProcessIdentity(appDataDir: File) = Unit
    fun initialize(callbacks: DesktopPlatformCallbacks)
    fun updateNowPlaying(
        track: Track?,
        isPlaying: Boolean,
        artworkFile: File? = null,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        shuffleEnabled: Boolean = false,
        repeatMode: RepeatMode = RepeatMode.OFF,
    )
    fun showNotification(title: String, message: String)
    fun showNowPlayingToast(
        track: Track,
        isPlaying: Boolean,
        artworkFile: File?,
        suppressPopup: Boolean,
    ) {
        if (!suppressPopup) {
            showNotification(track.title, "${track.displayArtist} · ${track.displayAlbum}")
        }
    }
    fun clearNowPlayingToast() = Unit
    fun setGlobalMediaKeysEnabled(enabled: Boolean)
    fun setSmtcEnabled(enabled: Boolean) = Unit
    fun isLaunchAtStartupEnabled(): Boolean = false
    fun setLaunchAtStartup(enabled: Boolean): Boolean = false
    fun applyNativeWindowChrome(window: Window, darkMode: Boolean)

    fun pickFolder(title: String): File?
    fun pickFile(title: String, filterDescription: String = "All Files", extensions: List<String> = emptyList()): File?
    fun saveFile(title: String, defaultFileName: String = "spotishit-backup.json", filterDescription: String = "JSON Files", extensions: List<String> = listOf("json")): File?
}

/** Safe fallback when running headless or on an OS without a dedicated platform module yet. */
class NoOpDesktopPlatform : DesktopPlatform {
    override val platformName: String = System.getProperty("os.name", "Unknown")
    override val supportsSystemTray: Boolean = false

    override fun initialize(callbacks: DesktopPlatformCallbacks) = Unit
    override fun updateNowPlaying(
        track: Track?,
        isPlaying: Boolean,
        artworkFile: File?,
        positionMs: Long,
        durationMs: Long,
        shuffleEnabled: Boolean,
        repeatMode: RepeatMode,
    ) = Unit
    override fun showNotification(title: String, message: String) = Unit
    override fun setGlobalMediaKeysEnabled(enabled: Boolean) = Unit
    override fun applyNativeWindowChrome(window: Window, darkMode: Boolean) = Unit
    override fun pickFolder(title: String): File? = null
    override fun pickFile(title: String, filterDescription: String, extensions: List<String>): File? = null
    override fun saveFile(title: String, defaultFileName: String, filterDescription: String, extensions: List<String>): File? = null
    override fun close() = Unit
}
