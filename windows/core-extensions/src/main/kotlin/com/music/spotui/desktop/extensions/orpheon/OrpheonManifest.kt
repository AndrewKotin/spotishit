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

package com.music.spotui.desktop.extensions.orpheon

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

@Serializable
data class OrpheonAction(
    val name: String,
    val why: String = "",
    val hosts: List<String> = emptyList(),
)

@Serializable
data class OrpheonSettingDef(
    val key: String,
    val type: String = "text",
    val label: String,
    val description: String = "",
    val defaultValue: String = "",
    val options: List<String> = emptyList(),
)

/**
 * Parsed Orpheon `manifest.json` compatible with Spotishit Android's OrpheonManifest.kt.
 */
@Serializable
data class OrpheonManifest(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int = 1,
    val author: String = "",
    val description: String = "",
    val main: String = "main.js",
    val actions: List<OrpheonAction> = emptyList(),
    val settings: List<OrpheonSettingDef> = emptyList(),
    val homepage: String? = null,
    val icon: String? = null,
) {
    fun hasAction(action: String): Boolean = actions.any { it.name == action }

    val networkHosts: List<String>
        get() = actions.firstOrNull { it.name == "network" }?.hosts.orEmpty()

    /**
     * Exact host allowlist verification matching Spotishit Android:
     * `*` permits any HTTPS host; `*.example.com` permits domain + subdomains; exact name permits exact host.
     */
    fun hostAllowed(host: String, exactOnly: Boolean = false): Boolean {
        val normalized = host.lowercase().trim()
        if (normalized.isEmpty()) return false
        return networkHosts.any { raw ->
            val entry = raw.lowercase().trim()
            when {
                entry == "*" -> !exactOnly
                entry.startsWith("*.") -> {
                    if (exactOnly) return@any false
                    val domain = entry.removePrefix("*.")
                    normalized == domain || normalized.endsWith(".$domain")
                }
                else -> normalized == entry
            }
        }
    }

    companion object {
        private val ID_PATTERN = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+$")
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): OrpheonManifest? {
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            val id = root.str("id").trim()
            if (!ID_PATTERN.matches(id)) return null
            val name = root.str("name").trim().ifBlank { id }.take(40)
            val version = root.str("version").trim().ifBlank { "1.0.0" }.take(20)
            val main = root.str("main").trim().ifBlank { "main.js" }
            if (main.contains('/') || main.contains('\\')) return null
            val actions = parseActions(root)
            if (actions.isEmpty()) return null

            return OrpheonManifest(
                id = id,
                name = name,
                version = version,
                versionCode = (root["versionCode"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(1) ?: 1,
                author = root.str("author").trim().take(60),
                description = root.str("description").trim().take(500),
                main = main,
                actions = actions,
                settings = parseSettings(root),
                homepage = root.str("homepage").takeIf { it.isNotBlank() },
                icon = root.str("icon").takeIf { it.isNotBlank() },
            )
        }

        private fun parseActions(root: JsonObject): List<OrpheonAction> {
            val out = mutableListOf<OrpheonAction>()
            (root["actions"] as? JsonArray)?.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val name = obj.str("name").trim()
                if (name.isBlank() || out.any { it.name == name }) return@forEach
                val hosts = (obj["hosts"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()?.takeIf(String::isNotBlank) }
                    .orEmpty()
                out += OrpheonAction(name = name, why = obj.str("why").trim(), hosts = hosts)
            }
            if (out.isNotEmpty()) return out

            // Legacy manifest compatibility (`provides` / `permissions`)
            val legacy = linkedSetOf<String>()
            (root["provides"] as? JsonArray)?.forEach { (it as? JsonPrimitive)?.contentOrNull?.let(legacy::add) }
            (root["permissions"] as? JsonArray)?.forEach { (it as? JsonPrimitive)?.contentOrNull?.let(legacy::add) }
            for (item in legacy) {
                val mapped = when (item.trim()) {
                    "lyrics" -> "lyrics.provide"
                    "audio-source" -> "audio.source"
                    "download-source" -> "download.source"
                    "search" -> "search.provide"
                    "network" -> "network"
                    "storage" -> "storage"
                    "notify" -> "notify"
                    "playback.events", "player.read" -> "playback.events"
                    else -> null
                } ?: continue
                if (out.none { it.name == mapped }) {
                    out += OrpheonAction(mapped, "Declared by legacy manifest")
                }
            }
            return out
        }

        private fun parseSettings(root: JsonObject): List<OrpheonSettingDef> {
            val arr = root["settings"] as? JsonArray ?: return emptyList()
            val out = mutableListOf<OrpheonSettingDef>()
            for (el in arr) {
                val obj = el as? JsonObject ?: continue
                val key = obj.str("key").trim()
                if (key.isBlank() || out.any { it.key == key }) continue
                val options = (obj["options"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty()
                val defVal = (obj["default"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                out += OrpheonSettingDef(
                    key = key,
                    type = obj.str("type").trim().lowercase().ifBlank { "text" },
                    label = obj.str("label").trim().ifBlank { key },
                    description = obj.str("description").trim(),
                    defaultValue = defVal,
                    options = options,
                )
            }
            return out
        }

        private fun JsonObject.str(key: String): String =
            (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }
}

data class InstalledOrpheonExtension(
    val manifest: OrpheonManifest,
    val directory: File,
    val enabled: Boolean,
    val priority: Int,
    val loadError: String? = null,
)
