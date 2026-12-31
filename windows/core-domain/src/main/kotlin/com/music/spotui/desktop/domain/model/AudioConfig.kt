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
enum class LoudnessMode(val label: String) {
    OFF("Off"),
    TRACK("Per Track"),
    ALBUM("Per Album"),
}

@Serializable
enum class LoudnessTarget(val targetLufs: Float, val label: String) {
    QUIET(-18f, "Quiet (-18 LUFS)"),
    NORMAL(-14f, "Normal (-14 LUFS)"),
    LOUD(-11f, "Loud (-11 LUFS)"),
}

@Serializable
data class EqualizerConfig(
    val enabled: Boolean = false,
    val bandsDb: List<Float> = List(10) { 0f },
    val bassBoostDb: Float = 0f,
    val preampDb: Float = 0f,
    val presetName: String = "Flat",
) {
    init {
        require(bandsDb.size == 10) { "Equalizer must have exactly 10 bands" }
    }
}

/**
 * Mirrors Spotishit Android's 17-parameter SoundEffect vector so all 24 effect scenes
 * (Slowed + reverb, Nightcore, 8D audio, Lo-fi, Concert hall, etc.) behave identically.
 */
@Serializable
data class SoundEffectConfig(
    val sceneName: String = "Off",
    val reverbMix: Float = 0f,
    val reverbRoom: Float = 0f,
    val compressor: Float = 0f,
    val stereoWidth: Float = 0f,
    val crossfeed: Float = 0f,
    val panSpeedHz: Float = 0f,
    val lowPassHz: Float = 0f,
    val highPassHz: Float = 0f,
    val vocalRemover: Float = 0f,
    val bassBoostDb: Float = 0f,
    val drive: Float = 0f,
    val speed: Float = 0f,
    val semitones: Float = 0f,
    val linkedPitch: Boolean = false,
    val reverbPreDelayMs: Float = 0f,
    val reverbDamping: Float = 0f,
    val reverbWidth: Float = 0f,
) {
    val isActive: Boolean
        get() = reverbMix > 0f || compressor > 0f || stereoWidth != 0f || crossfeed > 0f ||
            panSpeedHz > 0f || lowPassHz >= 200f || highPassHz >= 20f || vocalRemover > 0f ||
            bassBoostDb != 0f || drive > 0f || speed > 0f || semitones != 0f

    fun toFloatArray(): FloatArray = floatArrayOf(
        reverbMix,
        reverbRoom,
        compressor,
        stereoWidth,
        crossfeed,
        panSpeedHz,
        lowPassHz,
        highPassHz,
        vocalRemover,
        bassBoostDb,
        drive,
        speed,
        semitones,
        if (linkedPitch) 1f else 0f,
        reverbPreDelayMs,
        reverbDamping,
        reverbWidth,
    )

    companion object {
        val OFF = SoundEffectConfig()
    }
}

@Serializable
data class AudioPipelineConfig(
    val equalizer: EqualizerConfig = EqualizerConfig(),
    val effect: SoundEffectConfig = SoundEffectConfig.OFF,
    val mono: Boolean = false,
    val balance: Float = 0f, // -1.0 (left) .. 1.0 (right)
    val loudnessMode: LoudnessMode = LoudnessMode.TRACK,
    val loudnessTarget: LoudnessTarget = LoudnessTarget.NORMAL,
    val crossfadeMs: Int = 0, // 0 = pure gapless, up to 12_000 ms
    val djCrossfadeFilter: Boolean = true,
    val automixEnabled: Boolean = false,
    val gaplessEnabled: Boolean = true,
    val masterVolume: Float = 0.85f,
    val outputSampleRateHz: Int = 44_100,
    val outputDeviceName: String = "",
)
