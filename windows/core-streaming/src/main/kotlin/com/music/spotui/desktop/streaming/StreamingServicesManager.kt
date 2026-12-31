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

import com.metrolist.innertube.YouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
enum class StreamingServiceId(val displayName: String) {
    YOUTUBE_MUSIC("YouTube Music"),
    SPOTIFY("Spotify"),
    APPLE_MUSIC("Apple Music"),
    TIDAL("Tidal"),
    DEEZER("Deezer"),
    JELLYFIN("Jellyfin"),
    PLEX("Plex"),
    SUBSONIC("Subsonic"),
    SOUNDCLOUD("SoundCloud"),
    YANDEX_MUSIC("Яндекс Музыка"),
}

@Serializable
data class StoredServiceSession(
    val service: StreamingServiceId,
    val accountLabel: String = "",
    val serverUrl: String = "",
    val token: String = "",
    val userId: String = "",
    val cookieHeader: String = "",
    val connectedAtMs: Long = 0L,
)

data class StreamingServicesState(
    val sessions: Map<StreamingServiceId, StoredServiceSession> = emptyMap(),
    val busyService: StreamingServiceId? = null,
    val statusMessage: String = "",
    val activeAuthUrl: String = "",
    val activeAuthCode: String = "",
    val lastError: String? = null,
) {
    fun isConnected(service: StreamingServiceId): Boolean = sessions.containsKey(service)
    fun sessionFor(service: StreamingServiceId): StoredServiceSession? = sessions[service]
}

/**
 * Manages authentication sessions for non-Spotify streaming & self-hosted services:
 * - YouTube Music (browser-captured Google session applied directly to `YouTube.cookie`)
 * - Apple Music, Tidal, Deezer, SoundCloud (browser-captured session tokens)
 * - Jellyfin (username/password -> `AuthenticateByName`)
 * - Subsonic / Navidrome (salted MD5 `ping.view`)
 * - Plex (official PIN-based browser OAuth v2 flow)
 */
class StreamingServicesManager(
    private val storeFile: File,
    private val onToast: (String) -> Unit = {},
    private val plexBaseUrl: String = "https://plex.tv",
    private val tidalAuthBaseUrl: String = "https://auth.tidal.com",
    private val httpClient: OkHttpClient = defaultClient,
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()

    private val stored: MutableMap<StreamingServiceId, StoredServiceSession> = loadSessions().toMutableMap()

    private val _state = MutableStateFlow(StreamingServicesState(sessions = stored.toMap()))
    val state: StateFlow<StreamingServicesState> = _state.asStateFlow()

    init {
        stored[StreamingServiceId.YOUTUBE_MUSIC]?.let { yt ->
            if (yt.cookieHeader.isNotBlank()) {
                YouTube.cookie = yt.cookieHeader
                YouTube.useLoginForBrowse = true
            }
        }
    }

    fun setBusy(
        service: StreamingServiceId?,
        message: String = "",
        authUrl: String = "",
        authCode: String = "",
    ) {
        _state.update {
            it.copy(
                busyService = service,
                statusMessage = message,
                activeAuthUrl = if (service != null) authUrl else "",
                activeAuthCode = if (service != null) authCode else "",
                lastError = if (service != null) null else it.lastError,
            )
        }
    }

    fun setError(message: String?) {
        _state.update {
            it.copy(
                busyService = null,
                statusMessage = "",
                activeAuthUrl = "",
                activeAuthCode = "",
                lastError = message,
            )
        }
    }

    fun connectYouTubeMusic(
        cookieHeader: String,
        accountLabel: String = "YouTube Music",
    ): Result<StoredServiceSession> {
        val clean = cookieHeader.trim()
        val hasAuthCookie = clean.contains("SAPISID=") || clean.contains("__Secure-3PAPISID=")
        if (!hasAuthCookie) {
            return Result.failure(IllegalArgumentException("Не найдена сессия Google/YouTube Music (SAPISID)"))
        }
        val session = StoredServiceSession(
            service = StreamingServiceId.YOUTUBE_MUSIC,
            accountLabel = accountLabel.ifBlank { "YouTube Music" },
            cookieHeader = clean,
            connectedAtMs = System.currentTimeMillis(),
        )
        saveSession(session)
        YouTube.cookie = clean
        YouTube.useLoginForBrowse = true
        onToast("YouTube Music подключён")
        return Result.success(session)
    }

    fun connectWebService(
        service: StreamingServiceId,
        tokenOrCookie: String,
        accountLabel: String = service.displayName,
    ): Result<StoredServiceSession> {
        val clean = tokenOrCookie.trim()
        if (clean.isBlank()) {
            return Result.failure(IllegalArgumentException("Пустой токен сессии для ${service.displayName}"))
        }
        val session = StoredServiceSession(
            service = service,
            accountLabel = accountLabel.ifBlank { service.displayName },
            token = clean,
            cookieHeader = clean,
            connectedAtMs = System.currentTimeMillis(),
        )
        saveSession(session)
        onToast("${service.displayName} подключён")
        return Result.success(session)
    }

    suspend fun connectYandexMusic(
        tokenOrCookie: String,
        apiBaseUrl: String = "https://api.music.yandex.net",
    ): Result<StoredServiceSession> = withContext(Dispatchers.IO) {
        val raw = tokenOrCookie.trim()
        if (raw.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Вставьте OAuth-токен или ссылку авторизации Яндекс Музыки"))
        }
        val tokenFromUrl = Regex("""access_token=([^&\s#]+)""").find(raw)?.groupValues?.get(1)?.trim()
        val isCookie = tokenFromUrl == null && (raw.contains("Session_id=") || raw.contains(";"))
        val oauthToken = when {
            tokenFromUrl != null -> tokenFromUrl
            !isCookie -> raw
            else -> ""
        }
        val cookieHeader = if (isCookie) raw else ""

        setBusy(StreamingServiceId.YANDEX_MUSIC, "Проверка аккаунта Яндекс Музыки…")
        try {
            val reqBuilder = Request.Builder()
                .url("${apiBaseUrl.trimEnd('/')}/account/status")
                .header("Accept", "application/json")
                .header("User-Agent", "SpotishitDesktop/1.4")
                .get()
            if (oauthToken.isNotBlank()) {
                reqBuilder.header("Authorization", "OAuth $oauthToken")
            } else {
                reqBuilder.header("Cookie", cookieHeader)
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = if (resp.code == 401 || resp.code == 403) {
                        "Яндекс Музыка отклонила токен (HTTP ${resp.code})"
                    } else {
                        "Яндекс Музыка вернула HTTP ${resp.code}"
                    }
                    setError(errMsg)
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                val account = (root?.get("result") as? JsonObject)?.get("account") as? JsonObject
                val uid = account?.str("uid").orEmpty()
                val login = account?.str("login")?.ifBlank { null }
                    ?: account?.str("displayName")?.ifBlank { null }
                    ?: "Яндекс Музыка"
                if (oauthToken.isBlank() && uid.isBlank()) {
                    val errMsg = "Не удалось получить профиль Яндекс Музыки по cookie"
                    setError(errMsg)
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val session = StoredServiceSession(
                    service = StreamingServiceId.YANDEX_MUSIC,
                    accountLabel = login,
                    serverUrl = apiBaseUrl.trimEnd('/'),
                    token = oauthToken,
                    userId = uid,
                    cookieHeader = cookieHeader,
                    connectedAtMs = System.currentTimeMillis(),
                )
                saveSession(session)
                onToast("Яндекс Музыка подключена ($login)")
                Result.success(session)
            }
        } catch (ce: CancellationException) {
            setBusy(null, "")
            throw ce
        } catch (t: Throwable) {
            setError(t.message ?: "Ошибка подключения к Яндекс Музыке")
            Result.failure(t)
        }
    }

    suspend fun connectJellyfin(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<StoredServiceSession> = withContext(Dispatchers.IO) {
        val base = normalizeServerUrl(serverUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Укажите корректный адрес сервера Jellyfin"))
        val user = username.trim()
        if (user.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Введите имя пользователя"))
        }
        setBusy(StreamingServiceId.JELLYFIN, "Подключение к Jellyfin…")
        try {
            val payload = buildJsonObject {
                put("Username", user)
                put("Pw", password)
            }.toString()
            val req = Request.Builder()
                .url("$base/Users/AuthenticateByName")
                .header(
                    "Authorization",
                    """MediaBrowser Client="Spotishit", Device="Desktop", DeviceId="spotishit-win", Version="1.4.0"""",
                )
                .header("Accept", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = if (resp.code == 401) "Неверный логин или пароль" else "Jellyfin вернул HTTP ${resp.code}"
                    setError(errMsg)
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val root = json.parseToJsonElement(raw).jsonObject
                val token = root.str("AccessToken").orEmpty()
                if (token.isBlank()) {
                    val errMsg = "Ответ Jellyfin не содержит AccessToken"
                    setError(errMsg)
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val userObj = root["User"] as? JsonObject
                val display = userObj?.str("Name")?.ifBlank { user } ?: user
                val userId = userObj?.str("Id").orEmpty()
                val session = StoredServiceSession(
                    service = StreamingServiceId.JELLYFIN,
                    accountLabel = display,
                    serverUrl = base,
                    token = token,
                    userId = userId,
                    connectedAtMs = System.currentTimeMillis(),
                )
                saveSession(session)
                onToast("Jellyfin подключён ($display)")
                Result.success(session)
            }
        } catch (t: Throwable) {
            setError(t.message ?: "Ошибка подключения к Jellyfin")
            Result.failure(t)
        }
    }

    suspend fun connectJellyfinWithQuickConnect(
        serverUrl: String,
        openBrowser: (String) -> Unit,
        onStatus: (String) -> Unit = {},
        pollIntervalMs: Long = 2_000L,
        maxWaitMs: Long = 180_000L,
    ): Result<StoredServiceSession> = withContext(Dispatchers.IO) {
        val base = normalizeServerUrl(serverUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Укажите корректный адрес сервера Jellyfin"))
        val authHeader = """MediaBrowser Client="Spotishit", Device="Desktop", DeviceId="spotishit-win", Version="1.4.0""""
        setBusy(StreamingServiceId.JELLYFIN, "Получение кода Quick Connect…")
        try {
            val initReq = Request.Builder()
                .url("$base/QuickConnect/Initiate")
                .header("Authorization", authHeader)
                .header("Accept", "application/json")
                .post("".toRequestBody(null))
                .build()
            val (secret, code) = httpClient.newCall(initReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = "Quick Connect недоступен на сервере (HTTP ${resp.code})"
                    setError(errMsg)
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val obj = json.parseToJsonElement(raw).jsonObject
                val sec = obj.str("Secret").orEmpty()
                val c = obj.str("Code").orEmpty()
                if (sec.isBlank() || c.isBlank()) {
                    throw IllegalStateException("Сервер Jellyfin не вернул код Quick Connect")
                }
                sec to c
            }

            val quickUrl = "$base/web/#/quickconnect"
            val msg = "Введите код $code в Jellyfin Quick Connect в браузере…"
            setBusy(StreamingServiceId.JELLYFIN, msg, authUrl = quickUrl, authCode = code)
            onStatus(msg)
            openBrowser(quickUrl)

            val deadline = System.currentTimeMillis() + maxWaitMs
            var authenticated = false
            while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
                delay(pollIntervalMs)
                val pollReq = Request.Builder()
                    .url("$base/QuickConnect/Connect?secret=${enc(secret)}")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                val ok = runCatching {
                    httpClient.newCall(pollReq).execute().use { resp ->
                        if (!resp.isSuccessful) return@use false
                        val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                        (obj["Authenticated"] as? JsonPrimitive)?.booleanOrNull == true
                    }
                }.getOrDefault(false)
                if (ok) {
                    authenticated = true
                    break
                }
            }

            if (!authenticated) {
                val err = "Время ожидания Quick Connect истекло"
                setError(err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            val authBody = buildJsonObject { put("Secret", secret) }.toString()
            val authReq = Request.Builder()
                .url("$base/Users/AuthenticateWithQuickConnect")
                .header("Authorization", authHeader)
                .header("Accept", "application/json")
                .post(authBody.toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(authReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = "Ошибка Quick Connect (HTTP ${resp.code})"
                    setError(err)
                    return@withContext Result.failure(IllegalStateException(err))
                }
                val root = json.parseToJsonElement(raw).jsonObject
                val token = root.str("AccessToken").orEmpty()
                if (token.isBlank()) throw IllegalStateException("Ответ Jellyfin не содержит AccessToken")
                val userObj = root["User"] as? JsonObject
                val display = userObj?.str("Name")?.ifBlank { "Jellyfin" } ?: "Jellyfin"
                val userId = userObj?.str("Id").orEmpty()
                val session = StoredServiceSession(
                    service = StreamingServiceId.JELLYFIN,
                    accountLabel = display,
                    serverUrl = base,
                    token = token,
                    userId = userId,
                    connectedAtMs = System.currentTimeMillis(),
                )
                saveSession(session)
                onToast("Jellyfin подключён ($display)")
                Result.success(session)
            }
        } catch (ce: CancellationException) {
            setBusy(null, "")
            throw ce
        } catch (t: Throwable) {
            setError(t.message ?: "Ошибка Quick Connect")
            Result.failure(t)
        }
    }

    suspend fun connectTidalWithDeviceCode(
        openBrowser: (String) -> Unit,
        onStatus: (String) -> Unit = {},
        pollIntervalMs: Long = 2_000L,
        maxWaitMs: Long = 180_000L,
    ): Result<StoredServiceSession> = withContext(Dispatchers.IO) {
        val base = tidalAuthBaseUrl.trimEnd('/')
        setBusy(StreamingServiceId.TIDAL, "Запрос ссылки входа Tidal…")
        try {
            val initForm = FormBody.Builder()
                .add("client_id", TIDAL_DEVICE_CLIENT_ID)
                .add("scope", "r_usr+w_usr+w_sub")
                .build()
            val initReq = Request.Builder()
                .url("$base/v1/oauth2/device_authorization")
                .post(initForm)
                .build()
            val (deviceCode, userCode, verifyUrl) = httpClient.newCall(initReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Tidal вернул HTTP ${resp.code}")
                }
                val obj = json.parseToJsonElement(raw).jsonObject
                val dc = obj.str("deviceCode").orEmpty()
                val uc = obj.str("userCode").orEmpty()
                val rawUri = obj.str("verificationUriComplete")?.takeIf { it.isNotBlank() }
                    ?: obj.str("verificationUri")?.takeIf { it.isNotBlank() }
                    ?: "https://link.tidal.com/$uc"
                val normalizedUrl = if (rawUri.startsWith("http://", true) || rawUri.startsWith("https://", true)) {
                    rawUri
                } else "https://$rawUri"
                if (dc.isBlank() || uc.isBlank()) throw IllegalStateException("Tidal не вернул код устройства")
                Triple(dc, uc, normalizedUrl)
            }

            val msg = "Подтвердите вход в Tidal в браузере (код: $userCode)…"
            setBusy(StreamingServiceId.TIDAL, msg, authUrl = verifyUrl, authCode = userCode)
            onStatus(msg)
            openBrowser(verifyUrl)

            val deadline = System.currentTimeMillis() + maxWaitMs
            while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
                delay(pollIntervalMs)
                val pollForm = FormBody.Builder()
                    .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                    .add("device_code", deviceCode)
                    .add("client_id", TIDAL_DEVICE_CLIENT_ID)
                    .add("scope", "r_usr+w_usr+w_sub")
                    .build()
                val pollReq = Request.Builder().url("$base/v1/oauth2/token").post(pollForm).build()
                val res = httpClient.newCall(pollReq).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val obj = json.parseToJsonElement(raw).jsonObject
                        val access = obj.str("access_token").orEmpty()
                        if (access.isNotBlank()) {
                            val userObj = obj["user"] as? JsonObject
                            val display = userObj?.str("username")?.takeIf { it.isNotBlank() }
                                ?: userObj?.str("email")?.takeIf { it.isNotBlank() }
                                ?: "Tidal"
                            val uid = userObj?.str("userId").orEmpty()
                            return@use StoredServiceSession(
                                service = StreamingServiceId.TIDAL,
                                accountLabel = display,
                                serverUrl = base,
                                token = access,
                                userId = uid,
                                connectedAtMs = System.currentTimeMillis(),
                            )
                        }
                    } else if (resp.code == 400) {
                        val err = runCatching { json.parseToJsonElement(raw).jsonObject.str("error").orEmpty() }.getOrDefault("")
                        if (err.isNotBlank() && err != "authorization_pending" && err != "slow_down") {
                            throw IllegalStateException("Tidal отклонил вход: $err")
                        }
                    }
                    null
                }
                if (res != null) {
                    saveSession(res)
                    onToast("Tidal подключён (${res.accountLabel})")
                    return@withContext Result.success(res)
                }
            }
            val err = "Время ожидания входа Tidal истекло"
            setError(err)
            Result.failure(IllegalStateException(err))
        } catch (ce: CancellationException) {
            setBusy(null, "")
            throw ce
        } catch (t: Throwable) {
            setError(t.message ?: "Ошибка входа в Tidal")
            Result.failure(t)
        }
    }

    suspend fun connectSubsonic(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<StoredServiceSession> = withContext(Dispatchers.IO) {
        val base = normalizeServerUrl(serverUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Укажите корректный адрес Subsonic/Navidrome"))
        val user = username.trim()
        if (user.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Введите имя пользователя"))
        }
        setBusy(StreamingServiceId.SUBSONIC, "Подключение к Subsonic…")
        try {
            val salt = randomSalt()
            val token = md5Hex(password + salt)
            val pingUrl = "$base/rest/ping.view?u=${enc(user)}&t=$token&s=$salt&v=1.16.1&c=spotishit&f=json"
            val req = Request.Builder().url(pingUrl).header("Accept", "application/json").get().build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = "Subsonic вернул HTTP ${resp.code}"
                    setError(errMsg)
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val root = json.parseToJsonElement(raw).jsonObject
                val sub = root["subsonic-response"] as? JsonObject
                    ?: run {
                        setError("Некорректный ответ Subsonic")
                        return@withContext Result.failure(IllegalStateException("Некорректный ответ Subsonic"))
                    }
                if (sub.str("status") != "ok") {
                    val errObj = sub["error"] as? JsonObject
                    val msg = errObj?.str("message")?.ifBlank { "Ошибка авторизации Subsonic" } ?: "Ошибка авторизации Subsonic"
                    setError(msg)
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val session = StoredServiceSession(
                    service = StreamingServiceId.SUBSONIC,
                    accountLabel = user,
                    serverUrl = base,
                    token = "$token:$salt",
                    userId = user,
                    connectedAtMs = System.currentTimeMillis(),
                )
                saveSession(session)
                onToast("Subsonic подключён ($user)")
                Result.success(session)
            }
        } catch (t: Throwable) {
            setError(t.message ?: "Ошибка подключения к Subsonic")
            Result.failure(t)
        }
    }

    suspend fun connectPlexWithPin(
        openBrowser: (String) -> Unit,
        onStatus: (String) -> Unit = {},
        pollIntervalMs: Long = 2_000L,
        maxWaitMs: Long = 180_000L,
    ): Result<StoredServiceSession> = withContext(Dispatchers.IO) {
        val base = plexBaseUrl.trimEnd('/')
        val clientId = "spotishit-${UUID.randomUUID().toString().take(12)}"
        setBusy(StreamingServiceId.PLEX, "Создание запроса авторизации Plex…")
        try {
            val pinReq = Request.Builder()
                .url("$base/api/v2/pins?strong=true")
                .header("Accept", "application/json")
                .header("X-Plex-Product", "Spotishit")
                .header("X-Plex-Client-Identifier", clientId)
                .post("".toRequestBody(null))
                .build()

            val (pinId, pinCode) = httpClient.newCall(pinReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Plex вернул HTTP ${resp.code}")
                }
                val obj = json.parseToJsonElement(raw).jsonObject
                val id = obj.str("id").orEmpty()
                val code = obj.str("code").orEmpty()
                if (id.isBlank() || code.isBlank()) throw IllegalStateException("Plex не вернул PIN-код")
                id to code
            }

            val authUrl = "https://app.plex.tv/auth#?clientID=${enc(clientId)}&code=${enc(pinCode)}&context%5Bdevice%5D%5Bproduct%5D=Spotishit"
            val msg = "Подтвердите вход в Plex в открывшемся браузере…"
            setBusy(StreamingServiceId.PLEX, msg, authUrl = authUrl, authCode = pinCode)
            onStatus(msg)
            openBrowser(authUrl)

            val deadline = System.currentTimeMillis() + maxWaitMs
            var authToken = ""
            while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
                delay(pollIntervalMs)
                val pollReq = Request.Builder()
                    .url("$base/api/v2/pins/$pinId")
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientId)
                    .get()
                    .build()
                val token = runCatching {
                    httpClient.newCall(pollReq).execute().use { resp ->
                        if (!resp.isSuccessful) return@use ""
                        val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                        obj.str("authToken").orEmpty()
                    }
                }.getOrDefault("")
                if (token.isNotBlank()) {
                    authToken = token
                    break
                }
            }

            if (authToken.isBlank()) {
                val err = "Время ожидания входа Plex истекло"
                setError(err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            val display = runCatching {
                val userReq = Request.Builder()
                    .url("$base/api/v2/user")
                    .header("Accept", "application/json")
                    .header("X-Plex-Token", authToken)
                    .header("X-Plex-Client-Identifier", clientId)
                    .get()
                    .build()
                httpClient.newCall(userReq).execute().use { resp ->
                    if (!resp.isSuccessful) return@use "Plex"
                    val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    obj.str("username")?.ifBlank { null } ?: obj.str("title")?.ifBlank { null } ?: "Plex"
                }
            }.getOrDefault("Plex")

            val session = StoredServiceSession(
                service = StreamingServiceId.PLEX,
                accountLabel = display,
                serverUrl = base,
                token = authToken,
                userId = clientId,
                connectedAtMs = System.currentTimeMillis(),
            )
            saveSession(session)
            onToast("Plex подключён ($display)")
            Result.success(session)
        } catch (ce: CancellationException) {
            setBusy(null, "")
            throw ce
        } catch (t: Throwable) {
            setError(t.message ?: "Ошибка входа в Plex")
            Result.failure(t)
        }
    }

    fun disconnect(service: StreamingServiceId) {
        synchronized(lock) {
            stored.remove(service)
            saveSessionsLocked()
        }
        if (service == StreamingServiceId.YOUTUBE_MUSIC) {
            YouTube.cookie = null
            YouTube.useLoginForBrowse = false
        }
        _state.update {
            it.copy(
                sessions = stored.toMap(),
                busyService = null,
                statusMessage = "",
                activeAuthUrl = "",
                activeAuthCode = "",
                lastError = null,
            )
        }
        onToast("${service.displayName} отключён")
    }

    private fun saveSession(session: StoredServiceSession) {
        synchronized(lock) {
            stored[session.service] = session
            saveSessionsLocked()
        }
        _state.update {
            it.copy(
                sessions = stored.toMap(),
                busyService = null,
                statusMessage = "",
                activeAuthUrl = "",
                activeAuthCode = "",
                lastError = null,
            )
        }
    }

    private fun loadSessions(): Map<StreamingServiceId, StoredServiceSession> {
        if (!storeFile.isFile) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<StreamingServiceId, StoredServiceSession>>(
                storeFile.readText(StandardCharsets.UTF_8),
            )
        }.getOrDefault(emptyMap())
    }

    private fun saveSessionsLocked() {
        storeFile.parentFile?.mkdirs()
        val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
        tmp.writeText(json.encodeToString(stored.toMap()), StandardCharsets.UTF_8)
        if (storeFile.exists()) storeFile.delete()
        tmp.renameTo(storeFile)
    }

    companion object {
        private const val TIDAL_DEVICE_CLIENT_ID = "fX2JxdmntZWK0ixT"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
        }

        internal fun normalizeServerUrl(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                trimmed
            } else {
                "http://$trimmed"
            }
            return runCatching {
                val uri = java.net.URI(withScheme)
                if (uri.host.isNullOrBlank()) null else withScheme.trimEnd('/')
            }.getOrNull()
        }

        internal fun md5Hex(input: String): String =
            MessageDigest.getInstance("MD5")
                .digest(input.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        private fun randomSalt(): String {
            val bytes = ByteArray(6)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
