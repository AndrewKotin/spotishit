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

import com.music.spotui.desktop.audio.mixer.JavaSoundAudioSink
import com.music.spotui.desktop.domain.model.AppSettings
import com.music.spotui.desktop.domain.model.AudioPipelineConfig
import com.music.spotui.desktop.domain.model.CoverShape
import com.music.spotui.desktop.domain.model.PlayerBackdropStyle
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave3FeaturesTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun settingsDefaultsIncludeWave3CustomizationFields() {
        val defaults = AppSettings()
        assertEquals(CoverShape.ROUNDED, defaults.coverShape)
        assertEquals(PlayerBackdropStyle.ADAPTIVE_MESH, defaults.playerBackdropStyle)
        assertFalse(defaults.offlineMode)
        assertEquals("", defaults.audio.outputDeviceName)
    }

    @Test
    fun legacySettingsJsonDeserializesWithSafeWave3Defaults() {
        val legacyJson = """{"themePreset":"SPOTIFY_DARK","cacheLimitMb":512}"""
        val decoded = json.decodeFromString<AppSettings>(legacyJson)
        assertEquals(CoverShape.ROUNDED, decoded.coverShape)
        assertEquals(PlayerBackdropStyle.ADAPTIVE_MESH, decoded.playerBackdropStyle)
        assertFalse(decoded.offlineMode)
        assertEquals("", decoded.audio.outputDeviceName)
    }

    @Test
    fun wave3SettingsRoundTripSerialization() {
        val original = AppSettings(
            coverShape = CoverShape.VINYL,
            playerBackdropStyle = PlayerBackdropStyle.RADIAL_GLOW,
            offlineMode = true,
            audio = AudioPipelineConfig(outputDeviceName = "Speakers (Realtek)"),
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<AppSettings>(encoded)
        assertEquals(CoverShape.VINYL, decoded.coverShape)
        assertEquals(PlayerBackdropStyle.RADIAL_GLOW, decoded.playerBackdropStyle)
        assertTrue(decoded.offlineMode)
        assertEquals("Speakers (Realtek)", decoded.audio.outputDeviceName)
    }

    @Test
    fun listOutputDevicesNeverThrowsAndExcludesPorts() {
        val devices = JavaSoundAudioSink.listOutputDevices(44_100)
        assertTrue(devices.none { it.startsWith("Port ", ignoreCase = true) })
        assertEquals(devices.distinct().size, devices.size)
    }
}
