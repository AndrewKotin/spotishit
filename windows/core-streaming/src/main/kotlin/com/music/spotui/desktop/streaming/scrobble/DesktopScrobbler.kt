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

package com.music.spotui.desktop.streaming.scrobble

import com.music.spotui.desktop.domain.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.util.UUID

@Serializable
data class ScrobbleConfig(
    val lastFmApiKey: String = "",
    val lastFmSecret: String = "",
    val lastFmUser: String = "",
    val lastFmSessionKey: String = "",
    val lastFmEnabled: Boolean = true,
    val listenBrainzToken: String = "",
    val listenBrainzUser: String = "",
    val listenBrainzEnabled: Boolean = true,
    val nowPlayingEnabled: Boolean = true,
    val totalScrobbled: Int = 0,
)

data class ScrobbleUiState(
    val lastFmConnected: Boolean = false,
    val lastFmUser: String = "",
    val lastFmEnabled: Boolean = true,
    val lastFmApiKey: String = "",
    val lastFmAuthPending: Boolean = false,
    val lastFmStatus: String = "",
    val listenBrainzConnected: Boolean = false,
    val listenBrainzUser: String = "",
    val listenBrainzEnabled: Boolean = true,
    val listenBrainzStatus: String = "",
    val nowPlayingEnabled: Boolean = true,
    val pendingCount: Int = 0,
    val totalScrobbled: Int = 0,
)

/**
 * Coordinates Last.fm & ListenBrainz scrobbling with an offline-first retry queue
 * and always triggers [onQualifiedListen] for local SQLite listening statistics.
 */
class DesktopScrobbler(
    appDataDir: File,
    private val scope: CoroutineScope,
    private val onQualifiedListen: (Track, Long) -> Unit = { _, _ -> },
    private val onToast: (String) -> Unit = {},
) : Closeable {

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val configFile = File(appDataDir, "scrobble-config.json")
    private val queueFile = File(appDataDir, "scrobble-queue.json")
    private val lock = Any()
    private val flushMutex = Mutex()
    private val session = ScrobbleSession()

    private var config: ScrobbleConfig = loadConfig()
    private var queue: MutableList<PendingListen> = loadQueue()

    private val lastFm = LastFmService(
        apiKey = { config.lastFmApiKey },
        secret = { config.lastFmSecret },
        sessionKey = { config.lastFmSessionKey },
    )
    private val listenBrainz = ListenBrainzService(
        token = { config.listenBrainzToken },
    )

    private var lastFmStatus: String = ""
    private var listenBrainzStatus: String = ""
    private var authPollJob: Job? = null
    private var retryJob: Job? = null

    private val _state = MutableStateFlow(buildUiState())
    val state: StateFlow<ScrobbleUiState> = _state.asStateFlow()

    init {
        if (queue.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                delay(6_000L)
                flushNow()
            }
        }
    }

    fun onPlaybackSample(track: Track, positionMs: Long, durationMs: Long) {
        val key = track.spotifyTrackId?.takeIf { it.isNotBlank() } ?: track.id
        val events = session.onSample(
            key = key,
            describe = { track.toScrobbleTrack(durationMs) },
            positionMs = positionMs,
            durationMs = durationMs,
            nowMs = System.currentTimeMillis(),
        )
        if (events.isEmpty()) return

        for (event in events) {
            when (event) {
                is ScrobbleSession.Event.NowPlaying -> {
                    if (config.nowPlayingEnabled) {
                        val active = activeServices()
                        if (active.isNotEmpty()) {
                            scope.launch(Dispatchers.IO) {
                                active.forEach { svc -> runCatching { svc.nowPlaying(event.track) } }
                            }
                        }
                    }
                }
                is ScrobbleSession.Event.Listen -> {
                    val playedMs = session.accumulatedPlayedMs.coerceAtLeast(1_000L)
                    runCatching { onQualifiedListen(track, playedMs) }
                    val serviceIds = activeServices().map { it.id }
                    if (serviceIds.isNotEmpty()) {
                        enqueueListen(event.track, serviceIds)
                        scope.launch(Dispatchers.IO) { flushNow() }
                    }
                }
            }
        }
    }

    fun onPlaybackStopped() {
        session.onStopped()
    }

    suspend fun connectListenBrainz(rawToken: String): Result<String> = withContext(Dispatchers.IO) {
        val token = rawToken.trim()
        if (token.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Введите токен ListenBrainz"))
        when (val answer = listenBrainz.validate(token)) {
            is ListenBrainzService.TokenAnswer.Valid -> {
                synchronized(lock) {
                    config = config.copy(
                        listenBrainzToken = token,
                        listenBrainzUser = answer.user,
                        listenBrainzEnabled = true,
                    )
                    listenBrainzStatus = ""
                    saveConfigLocked()
                }
                publishState()
                onToast("ListenBrainz подключён: ${answer.user}")
                flushNow()
                Result.success(answer.user)
            }
            is ListenBrainzService.TokenAnswer.Invalid -> Result.failure(IllegalArgumentException(answer.reason))
            is ListenBrainzService.TokenAnswer.Unreachable -> Result.failure(IllegalStateException(answer.reason))
        }
    }

    fun disconnectListenBrainz() {
        synchronized(lock) {
            config = config.copy(listenBrainzToken = "", listenBrainzUser = "")
            listenBrainzStatus = ""
            saveConfigLocked()
        }
        publishState()
    }

    suspend fun startLastFmAuth(apiKey: String, secret: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        val cleanSecret = secret.trim()
        if (cleanKey.isBlank() || cleanSecret.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Укажите API Key и Shared Secret Last.fm"))
        }
        val token = lastFm.requestToken(cleanKey, cleanSecret)
            ?: return@withContext Result.failure(IllegalStateException("Не удалось получить токен авторизации Last.fm. Проверьте API Key и Secret."))

        synchronized(lock) {
            config = config.copy(lastFmApiKey = cleanKey, lastFmSecret = cleanSecret)
            lastFmStatus = "Ожидание подтверждения в браузере…"
            saveConfigLocked()
        }
        startLastFmPoller(token, cleanKey, cleanSecret)
        publishState()
        Result.success(lastFm.authorizeUrl(token, cleanKey))
    }

    fun cancelLastFmAuth() {
        authPollJob?.cancel()
        authPollJob = null
        lastFmStatus = ""
        publishState()
    }

    fun disconnectLastFm() {
        authPollJob?.cancel()
        authPollJob = null
        synchronized(lock) {
            config = config.copy(lastFmSessionKey = "", lastFmUser = "")
            lastFmStatus = ""
            saveConfigLocked()
        }
        publishState()
    }

    fun setLastFmEnabled(enabled: Boolean) {
        synchronized(lock) {
            config = config.copy(lastFmEnabled = enabled)
            saveConfigLocked()
        }
        publishState()
    }

    fun setListenBrainzEnabled(enabled: Boolean) {
        synchronized(lock) {
            config = config.copy(listenBrainzEnabled = enabled)
            saveConfigLocked()
        }
        publishState()
    }

    fun setNowPlayingEnabled(enabled: Boolean) {
        synchronized(lock) {
            config = config.copy(nowPlayingEnabled = enabled)
            saveConfigLocked()
        }
        publishState()
    }

    suspend fun flushNow() = withContext(Dispatchers.IO) {
        flushMutex.withLock {
            val active = activeServices()
            if (active.isEmpty()) return@withLock

            for (svc in active) {
                while (true) {
                    val now = System.currentTimeMillis()
                    val batch = synchronized(lock) {
                        queue.filter { svc.id in it.services && it.nextAttemptAtMs <= now }.take(svc.batchLimit)
                    }
                    if (batch.isEmpty()) break
                    when (val res = runCatching { svc.submit(batch) }.getOrElse { SendResult.Retry(it.message ?: "error") }) {
                        is SendResult.Done -> {
                            synchronized(lock) {
                                val doneIds = (res.accepted + res.refused).toSet()
                                queue.removeAll { it.id in doneIds }
                                if (res.accepted.isNotEmpty()) {
                                    config = config.copy(totalScrobbled = config.totalScrobbled + res.accepted.size)
                                    saveConfigLocked()
                                }
                                saveQueueLocked()
                                if (svc.id == LastFmService.LASTFM) lastFmStatus = ""
                                if (svc.id == ListenBrainzService.LISTENBRAINZ) listenBrainzStatus = ""
                            }
                            if (res.accepted.isEmpty() && res.refused.isEmpty()) break
                        }
                        is SendResult.Retry -> {
                            synchronized(lock) {
                                val retryIds = batch.map { it.id }.toSet()
                                queue = queue.map { item ->
                                    if (item.id in retryIds) {
                                        val nextAttempts = item.attempts + 1
                                        val backoff = if (res.waitMs > 0L) res.waitMs else backoffMs(nextAttempts)
                                        item.copy(attempts = nextAttempts, nextAttemptAtMs = now + backoff)
                                    } else item
                                }.toMutableList()
                                saveQueueLocked()
                                if (svc.id == LastFmService.LASTFM) lastFmStatus = res.reason
                                if (svc.id == ListenBrainzService.LISTENBRAINZ) listenBrainzStatus = res.reason
                            }
                            break
                        }
                        is SendResult.SignedOut -> {
                            synchronized(lock) {
                                if (svc.id == LastFmService.LASTFM) lastFmStatus = "Требуется повторный вход: ${res.reason}"
                                if (svc.id == ListenBrainzService.LISTENBRAINZ) listenBrainzStatus = "Проверьте токен: ${res.reason}"
                            }
                            break
                        }
                    }
                }
            }
            scheduleNextRetry()
            publishState()
        }
    }

    private fun startLastFmPoller(token: String, apiKey: String, secret: String) {
        authPollJob?.cancel()
        authPollJob = scope.launch(Dispatchers.IO) {
            val deadline = System.currentTimeMillis() + 5 * 60_000L
            while (System.currentTimeMillis() < deadline) {
                delay(3_000L)
                when (val ans = lastFm.requestSession(token, apiKey, secret)) {
                    is LastFmService.SessionAnswer.Session -> {
                        synchronized(lock) {
                            config = config.copy(
                                lastFmUser = ans.user,
                                lastFmSessionKey = ans.key,
                                lastFmEnabled = true,
                            )
                            lastFmStatus = ""
                            saveConfigLocked()
                        }
                        authPollJob = null
                        publishState()
                        onToast("Last.fm подключён: ${ans.user}")
                        flushNow()
                        return@launch
                    }
                    LastFmService.SessionAnswer.NotYet -> Unit
                    is LastFmService.SessionAnswer.Failed -> {
                        lastFmStatus = ans.reason
                        authPollJob = null
                        publishState()
                        return@launch
                    }
                }
            }
            lastFmStatus = "Время ожидания входа истекло"
            authPollJob = null
            publishState()
        }
    }

    private fun scheduleNextRetry() {
        retryJob?.cancel()
        val now = System.currentTimeMillis()
        val nextAt = synchronized(lock) {
            queue.minOfOrNull { it.nextAttemptAtMs }
        } ?: return
        val wait = (nextAt - now).coerceIn(5_000L, 6 * 60 * 60_000L)
        retryJob = scope.launch(Dispatchers.IO) {
            delay(wait)
            flushNow()
        }
    }

    private fun enqueueListen(track: ScrobbleTrack, services: List<String>) {
        synchronized(lock) {
            queue += PendingListen(
                id = UUID.randomUUID().toString(),
                track = track,
                services = services,
            )
            saveQueueLocked()
        }
        publishState()
    }

    private fun activeServices(): List<ScrobbleService> = buildList {
        if (config.lastFmEnabled && config.lastFmSessionKey.isNotBlank() && config.lastFmApiKey.isNotBlank()) {
            add(lastFm)
        }
        if (config.listenBrainzEnabled && config.listenBrainzToken.isNotBlank()) {
            add(listenBrainz)
        }
    }

    private fun Track.toScrobbleTrack(durationOverrideMs: Long): ScrobbleTrack? {
        if (title.isBlank()) return null
        val mainArtist = artist.split(",").firstOrNull()?.trim().orEmpty().ifBlank { displayArtist }
        return ScrobbleTrack(
            artist = mainArtist,
            title = title.trim(),
            album = album.trim(),
            durationMs = if (durationOverrideMs > 0L) durationOverrideMs else durationMs,
            spotifyId = spotifyTrackId.orEmpty(),
        )
    }

    private fun backoffMs(attempts: Int): Long {
        val factor = 1L shl (attempts - 1).coerceIn(0, 9)
        return (60_000L * factor).coerceAtMost(6 * 60 * 60_000L)
    }

    private fun buildUiState(): ScrobbleUiState = synchronized(lock) {
        ScrobbleUiState(
            lastFmConnected = config.lastFmSessionKey.isNotBlank(),
            lastFmUser = config.lastFmUser,
            lastFmEnabled = config.lastFmEnabled,
            lastFmApiKey = config.lastFmApiKey,
            lastFmAuthPending = authPollJob?.isActive == true,
            lastFmStatus = lastFmStatus,
            listenBrainzConnected = config.listenBrainzToken.isNotBlank(),
            listenBrainzUser = config.listenBrainzUser,
            listenBrainzEnabled = config.listenBrainzEnabled,
            listenBrainzStatus = listenBrainzStatus,
            nowPlayingEnabled = config.nowPlayingEnabled,
            pendingCount = queue.size,
            totalScrobbled = config.totalScrobbled,
        )
    }

    private fun publishState() {
        _state.value = buildUiState()
    }

    private fun loadConfig(): ScrobbleConfig {
        if (!configFile.isFile) return ScrobbleConfig()
        return runCatching { json.decodeFromString<ScrobbleConfig>(configFile.readText(Charsets.UTF_8)) }
            .getOrDefault(ScrobbleConfig())
    }

    private fun saveConfigLocked() {
        runCatching {
            configFile.parentFile?.mkdirs()
            val tmp = File(configFile.parentFile, "${configFile.name}.tmp")
            tmp.writeText(json.encodeToString(config), Charsets.UTF_8)
            if (configFile.exists()) configFile.delete()
            tmp.renameTo(configFile)
        }
    }

    private fun loadQueue(): MutableList<PendingListen> {
        if (!queueFile.isFile) return mutableListOf()
        return runCatching { json.decodeFromString<List<PendingListen>>(queueFile.readText(Charsets.UTF_8)).toMutableList() }
            .getOrDefault(mutableListOf())
    }

    private fun saveQueueLocked() {
        runCatching {
            queueFile.parentFile?.mkdirs()
            val tmp = File(queueFile.parentFile, "${queueFile.name}.tmp")
            tmp.writeText(json.encodeToString(queue.toList()), Charsets.UTF_8)
            if (queueFile.exists()) queueFile.delete()
            tmp.renameTo(queueFile)
        }
    }

    override fun close() {
        authPollJob?.cancel()
        retryJob?.cancel()
    }
}
