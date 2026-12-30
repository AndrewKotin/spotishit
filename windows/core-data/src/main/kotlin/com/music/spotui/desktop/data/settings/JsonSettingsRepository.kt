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

package com.music.spotui.desktop.data.settings

import com.music.spotui.desktop.domain.model.AppSettings
import com.music.spotui.desktop.domain.model.LookStyle
import com.music.spotui.desktop.domain.model.ThemePreset
import com.music.spotui.desktop.domain.ports.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Atomic JSON-backed settings store supporting instant persistence and backup/restore,
 * echoing Spotishit Android's SettingsBackup & AtomicFiles approach.
 */
class JsonSettingsRepository(
    private val settingsFile: File,
) : SettingsRepository {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    private val _settings = MutableStateFlow(loadInitial())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun loadInitial(): AppSettings {
        if (!settingsFile.isFile) return AppSettings()
        return runCatching {
            val raw = settingsFile.readText(Charsets.UTF_8)
            val decoded = json.decodeFromString<AppSettings>(raw)
            if (!raw.contains("\"uiSchemaVersion\"") && decoded.themePreset == ThemePreset.ZIRO_DARK) {
                val migrated = decoded.copy(
                    themePreset = ThemePreset.SPOTIFY_DARK,
                    lookStyle = LookStyle.CLASSIC,
                    uiSchemaVersion = 2,
                )
                writeAtomic(settingsFile, json.encodeToString(migrated))
                migrated
            } else {
                decoded
            }
        }.getOrDefault(AppSettings())
    }

    override suspend fun update(transform: (AppSettings) -> AppSettings) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val next = transform(_settings.value)
            _settings.value = next
            writeAtomic(settingsFile, json.encodeToString(next))
        }
    }

    override suspend fun exportBackup(targetFile: File) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            writeAtomic(targetFile, json.encodeToString(_settings.value))
        }
    }

    override suspend fun importBackup(sourceFile: File) = withContext(Dispatchers.IO) {
        val loaded = json.decodeFromString<AppSettings>(sourceFile.readText(Charsets.UTF_8))
        synchronized(lock) {
            _settings.value = loaded
            writeAtomic(settingsFile, json.encodeToString(loaded))
        }
    }

    private fun writeAtomic(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }
}
