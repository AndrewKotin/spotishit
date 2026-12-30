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
import com.sun.jna.Native
import com.sun.jna.platform.win32.WinDef
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.awt.Frame
import java.awt.GraphicsEnvironment

class WindowsSmtcTest {

    @Test
    fun `binds to real Windows SMTC and pushes metadata cleanly`() {
        Assume.assumeTrue(
            WindowsDesktopPlatform.isWindowsOs() &&
                !GraphicsEnvironment.isHeadless() &&
                System.getenv("CI").isNullOrBlank(),
        )

        val frame = Frame("SMTC Test").apply {
            setSize(120, 80)
            setLocation(-10_000, -10_000)
            isVisible = true
        }
        val controller = WindowsSmtcController(onMediaAction = {})
        try {
            val hwnd = WinDef.HWND(Native.getComponentPointer(frame))
            controller.attach(hwnd)
            controller.awaitIdle(3_000L)
            assertTrue("SMTC should attach cleanly; lastError=${controller.lastError}", controller.isAttached)

            val track = Track(
                id = "test:1",
                title = "Midnight City",
                artist = "M83",
                album = "Hurry Up, We're Dreaming",
                sourceUri = "file:///test.flac",
                artworkUrl = "https://i.scdn.co/image/ab67616d0000b273294d9081b7684160e9a4c56a",
            )
            controller.updateNowPlaying(
                track = track,
                isPlaying = true,
                positionMs = 45_000L,
                durationMs = 243_000L,
                shuffleEnabled = true,
                repeatMode = RepeatMode.CONTEXT,
            )
            controller.awaitIdle(3_000L)
            controller.updateNowPlaying(
                track = track,
                isPlaying = false,
                positionMs = 46_000L,
                durationMs = 243_000L,
                shuffleEnabled = false,
                repeatMode = RepeatMode.OFF,
            )
            controller.awaitIdle(3_000L)
            assertTrue("SMTC update should not error; lastError=${controller.lastError}", controller.lastError == null)
        } finally {
            controller.close()
            frame.dispose()
        }
    }
}
