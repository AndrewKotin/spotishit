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

package com.music.spotui.desktop.state

import java.io.File

/**
 * Interactive 1-click Spotify login helper delegating to [BrowserSessionLoginHelper].
 * Kept as a thin facade so existing callers and unit tests stay unchanged.
 */
object SpotifyBrowserLoginHelper {

    fun findSupportedBrowser(): File? = BrowserSessionLoginHelper.findSupportedBrowser()

    fun isSupportedBrowserAvailable(): Boolean = BrowserSessionLoginHelper.isSupportedBrowserAvailable()

    suspend fun launchAndCaptureCookie(
        appDataDir: File,
        onStatus: (String) -> Unit,
    ): Result<String> = BrowserSessionLoginHelper.launchAndCaptureSession(
        profile = BrowserLoginProfile.SPOTIFY,
        appDataDir = appDataDir,
        onStatus = onStatus,
    )

    internal fun parseSpDcFromCdpResponse(rawJson: String): String? =
        BrowserSessionLoginHelper.parseSessionFromCdpResponse(BrowserLoginProfile.SPOTIFY, rawJson)
}
