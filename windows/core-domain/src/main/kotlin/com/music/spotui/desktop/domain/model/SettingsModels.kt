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

package com.music.spotui.desktop.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ThemePreset(val displayName: String) {
    SPOTIFY_DARK("Spotify Dark"),
    ZIRO_DARK("Ziro Dark (Spotishit)"),
    AMOLED_BLACK("AMOLED Black"),
    MIDNIGHT_SLATE("Midnight Slate"),
    CRIMSON_STUDIO("Crimson Studio"),
    DAYLIGHT("Daylight Light"),
}

@Serializable
enum class LookStyle(val displayName: String, val cornerScale: Float) {
    CLASSIC("Classic", 1.0f),
    ROUNDED("Rounded", 1.45f),
    LIQUID_GLASS("Liquid Glass", 1.25f),
    COMPACT("Compact", 0.75f),
    SHARP("Sharp", 0.25f),
}

@Serializable
enum class CoverShape(val displayName: String) {
    ROUNDED("Скруглённая"),
    SQUARE("Квадрат"),
    CIRCLE("Круглая"),
    VINYL("Винил"),
}

@Serializable
enum class PlayerBackdropStyle(val displayName: String) {
    ADAPTIVE_MESH("Адаптивная сетка"),
    RADIAL_GLOW("Радиальное свечение"),
    AMBIENT_GRADIENT("Градиент обложки"),
    MINIMAL_DARK("Минимал (тёмный)"),
}

@Serializable
enum class ProxyMode(val displayName: String) {
    SYSTEM("Системный (Windows)"),
    MANUAL("Вручную"),
    DIRECT("Без прокси"),
}

@Serializable
data class LyricsSourceSettings(
    val wordSyncedEnabled: Boolean = true,
    val lyricsPlusEnabled: Boolean = true,
    val betterLyricsEnabled: Boolean = true,
    val paxSenixEnabled: Boolean = true,
    val neteaseEnabled: Boolean = true,
    val lrclibEnabled: Boolean = true,
)

@Serializable
data class AudioSourceSettings(
    val personalServersEnabled: Boolean = true,
    val orpheonEnabled: Boolean = true,
    val youtubeEnabled: Boolean = true,
    val yandexMusicEnabled: Boolean = true,
    val soundcloudEnabled: Boolean = true,
    val audiusEnabled: Boolean = true,
    val internetArchiveEnabled: Boolean = true,
    val ytDlpFallbackEnabled: Boolean = true,
    val parallelDiscoveryEnabled: Boolean = true,
    val preferLosslessSources: Boolean = false,
)

@Serializable
data class AppSettings(
    val themePreset: ThemePreset = ThemePreset.SPOTIFY_DARK,
    val lookStyle: LookStyle = LookStyle.CLASSIC,
    val coverShape: CoverShape = CoverShape.ROUNDED,
    val playerBackdropStyle: PlayerBackdropStyle = PlayerBackdropStyle.ADAPTIVE_MESH,
    val uiSchemaVersion: Int = 2,
    val customAccentHex: String? = null,
    val activeSkinId: String? = null,
    val musicFolders: List<String> = emptyList(),
    val cacheLimitMb: Int = 1024,
    val prefetchNextTrack: Boolean = true,
    val offlineMode: Boolean = false,
    val minimizeToTrayOnClose: Boolean = true,
    val showTrackNotifications: Boolean = true,
    val globalMediaKeysEnabled: Boolean = true,
    val smtcEnabled: Boolean = true,
    val sponsorSkipEnabled: Boolean = true,
    val lanRemoteEnabled: Boolean = false,
    val lanRemotePort: Int = 18472,
    val preferredQuality: AudioQualityTier = AudioQualityTier.LOSSLESS,
    val ffmpegPath: String = "ffmpeg",
    val proxyMode: ProxyMode = ProxyMode.SYSTEM,
    val manualProxyUrl: String = "",
    val lyricsFontScale: Float = 1.0f,
    val lyricsSources: LyricsSourceSettings = LyricsSourceSettings(),
    val audioSources: AudioSourceSettings = AudioSourceSettings(),
    val audio: AudioPipelineConfig = AudioPipelineConfig(),
)
