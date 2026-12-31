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

package com.music.spotui.desktop.streaming

import com.music.spotui.desktop.domain.model.AudioSourceSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

enum class ProbeStatus {
    OK,
    NOT_CONNECTED,
    DISABLED,
    ERROR,
}

data class AudioSourceProbeResult(
    val id: String,
    val name: String,
    val status: ProbeStatus,
    val latencyMs: Long = 0L,
    val detail: String = "",
)

/**
 * Runs parallel reachability & latency checks for every configured audio source so
 * users can verify proxy/VPN routing and server connections in one click.
 */
class AudioSourceDiagnostics(
    private val personalServerResolver: PersonalServerStreamResolver,
    private val ytDlpResolver: YtDlpFallbackResolver,
    private val httpClient: OkHttpClient = defaultClient,
) {
    suspend fun probeAll(
        settings: AudioSourceSettings,
        sessions: Map<StreamingServiceId, StoredServiceSession>,
    ): List<AudioSourceProbeResult> = coroutineScope {
        val jobs = listOf(
            async { probeJellyfin(settings, sessions[StreamingServiceId.JELLYFIN]) },
            async { probeSubsonic(settings, sessions[StreamingServiceId.SUBSONIC]) },
            async { probePlex(settings, sessions[StreamingServiceId.PLEX]) },
            async { probeSimple("builtin.youtube", "YouTube / YT Music", settings.youtubeEnabled, "https://music.youtube.com/") },
            async { probeYandex(settings, sessions[StreamingServiceId.YANDEX_MUSIC]) },
            async { probeConnectedOnly("builtin.soundcloud", "SoundCloud", settings.soundcloudEnabled, sessions[StreamingServiceId.SOUNDCLOUD], "https://soundcloud.com/") },
            async { probeSimple("builtin.audius", "Audius", settings.audiusEnabled, "https://api.audius.co/v1/tracks/trending?limit=1&app_name=SpotishitDesktop") },
            async { probeSimple("builtin.archive", "Archive.org (CC)", settings.internetArchiveEnabled, "https://archive.org/advancedsearch.php?q=mediatype:audio&rows=1&output=json") },
            async { probeYtDlp(settings) },
        )
        jobs.awaitAll()
    }

    private suspend fun probeJellyfin(
        settings: AudioSourceSettings,
        session: StoredServiceSession?,
    ): AudioSourceProbeResult {
        if (!settings.personalServersEnabled) {
            return AudioSourceProbeResult("server.jellyfin", "Jellyfin", ProbeStatus.DISABLED, detail = "Отключено")
        }
        if (session == null || session.serverUrl.isBlank()) {
            return AudioSourceProbeResult("server.jellyfin", "Jellyfin", ProbeStatus.NOT_CONNECTED, detail = "Не подключён")
        }
        return pingUrl("server.jellyfin", "Jellyfin", "${session.serverUrl.trimEnd('/')}/System/Info/Public")
    }

    private suspend fun probeSubsonic(
        settings: AudioSourceSettings,
        session: StoredServiceSession?,
    ): AudioSourceProbeResult {
        if (!settings.personalServersEnabled) {
            return AudioSourceProbeResult("server.subsonic", "Subsonic", ProbeStatus.DISABLED, detail = "Отключено")
        }
        if (session == null || session.serverUrl.isBlank()) {
            return AudioSourceProbeResult("server.subsonic", "Subsonic", ProbeStatus.NOT_CONNECTED, detail = "Не подключён")
        }
        val parts = session.token.split(':', limit = 2)
        if (parts.size != 2 || session.userId.isBlank()) {
            return AudioSourceProbeResult("server.subsonic", "Subsonic", ProbeStatus.ERROR, detail = "Неверный токен")
        }
        val url = "${session.serverUrl.trimEnd('/')}/rest/ping.view?u=${enc(session.userId)}&t=${enc(parts[0])}&s=${enc(parts[1])}&v=1.16.1&c=spotishit&f=json"
        return pingUrl("server.subsonic", "Subsonic", url)
    }

    private suspend fun probePlex(
        settings: AudioSourceSettings,
        session: StoredServiceSession?,
    ): AudioSourceProbeResult = withContext(Dispatchers.IO) {
        if (!settings.personalServersEnabled) {
            return@withContext AudioSourceProbeResult("server.plex", "Plex", ProbeStatus.DISABLED, detail = "Отключено")
        }
        if (session == null || session.serverUrl.isBlank()) {
            return@withContext AudioSourceProbeResult("server.plex", "Plex", ProbeStatus.NOT_CONNECTED, detail = "Не подключён")
        }
        val started = System.currentTimeMillis()
        val endpoint = withTimeoutOrNull(5_000L) { personalServerResolver.resolvePlexServerEndpoint(session) }
            ?: return@withContext AudioSourceProbeResult(
                id = "server.plex",
                name = "Plex",
                status = ProbeStatus.ERROR,
                latencyMs = System.currentTimeMillis() - started,
                detail = "Сервер не найден",
            )
        pingUrl(
            id = "server.plex",
            name = "Plex",
            url = "${endpoint.baseUrl.trimEnd('/')}/identity",
            headers = mapOf("X-Plex-Token" to endpoint.accessToken),
        )
    }

    private suspend fun probeYandex(
        settings: AudioSourceSettings,
        session: StoredServiceSession?,
    ): AudioSourceProbeResult {
        if (!settings.yandexMusicEnabled) {
            return AudioSourceProbeResult("builtin.yandex", "Яндекс Музыка", ProbeStatus.DISABLED, detail = "Отключено")
        }
        if (session == null || (session.token.isBlank() && session.cookieHeader.isBlank())) {
            return AudioSourceProbeResult("builtin.yandex", "Яндекс Музыка", ProbeStatus.NOT_CONNECTED, detail = "Не подключён")
        }
        val headers = if (session.token.isNotBlank()) {
            mapOf("Authorization" to "OAuth ${session.token.trim()}")
        } else {
            mapOf("Cookie" to session.cookieHeader.trim())
        }
        return pingUrl("builtin.yandex", "Яндекс Музыка", "https://api.music.yandex.net/account/status", headers)
    }

    private suspend fun probeConnectedOnly(
        id: String,
        name: String,
        enabled: Boolean,
        session: StoredServiceSession?,
        url: String,
    ): AudioSourceProbeResult {
        if (!enabled) return AudioSourceProbeResult(id, name, ProbeStatus.DISABLED, detail = "Отключено")
        if (session == null) return AudioSourceProbeResult(id, name, ProbeStatus.NOT_CONNECTED, detail = "Не подключён")
        return pingUrl(id, name, url)
    }

    private suspend fun probeSimple(
        id: String,
        name: String,
        enabled: Boolean,
        url: String,
    ): AudioSourceProbeResult {
        if (!enabled) return AudioSourceProbeResult(id, name, ProbeStatus.DISABLED, detail = "Отключено")
        return pingUrl(id, name, url)
    }

    private suspend fun probeYtDlp(settings: AudioSourceSettings): AudioSourceProbeResult = withContext(Dispatchers.IO) {
        if (!settings.ytDlpFallbackEnabled) {
            return@withContext AudioSourceProbeResult("builtin.ytdlp", "yt-dlp", ProbeStatus.DISABLED, detail = "Отключено")
        }
        val started = System.currentTimeMillis()
        val exe = ytDlpResolver.resolveExecutable()
        if (exe == null) {
            AudioSourceProbeResult("builtin.ytdlp", "yt-dlp", ProbeStatus.NOT_CONNECTED, detail = "Не установлен")
        } else {
            AudioSourceProbeResult(
                id = "builtin.ytdlp",
                name = "yt-dlp",
                status = ProbeStatus.OK,
                latencyMs = System.currentTimeMillis() - started,
                detail = exe.name,
            )
        }
    }

    private suspend fun pingUrl(
        id: String,
        name: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): AudioSourceProbeResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            val result = withTimeoutOrNull(5_000L) {
                val builder = Request.Builder()
                    .url(url)
                    .header("User-Agent", "SpotishitDesktop/1.4")
                    .get()
                headers.forEach { (k, v) -> builder.header(k, v) }
                httpClient.newCall(builder.build()).execute().use { resp ->
                    resp.code
                }
            }
            val elapsed = System.currentTimeMillis() - started
            when {
                result == null -> AudioSourceProbeResult(id, name, ProbeStatus.ERROR, elapsed, "Таймаут")
                result in 200..399 -> AudioSourceProbeResult(id, name, ProbeStatus.OK, elapsed, "HTTP $result")
                else -> AudioSourceProbeResult(id, name, ProbeStatus.ERROR, elapsed, "HTTP $result")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AudioSourceProbeResult(
                id = id,
                name = name,
                status = ProbeStatus.ERROR,
                latencyMs = System.currentTimeMillis() - started,
                detail = (t.message ?: "Ошибка сети").take(36),
            )
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
