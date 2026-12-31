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

import com.metrolist.http.HttpRequestBuilder
import com.metrolist.spotify.Spotify
import com.metrolist.spotify.SpotifyAuth
import com.metrolist.spotify.SpotifyHooks
import com.metrolist.spotify.models.SpotifyUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

@Serializable
data class StoredSpotifyAccount(
    val id: String,
    val displayName: String = "",
    val avatarUrl: String? = null,
    val spDc: String,
    val spKey: String = "",
)

@Serializable
data class SpotifySessionData(
    val spDc: String = "",
    val spKey: String = "",
    val deviceId: String = SpotifyClientTokenFetcher.randomHex(16),
    val clientToken: String = "",
    val clientTokenExpiresAtMs: Long = 0L,
    val accounts: List<StoredSpotifyAccount> = emptyList(),
    val activeAccountId: String? = null,
)

data class SpotifyAuthState(
    val isSignedIn: Boolean = false,
    val user: SpotifyUser? = null,
    val hasAnonymousCatalog: Boolean = false,
    val statusMessage: String = "Connecting to Spotify catalog…",
    val isConnecting: Boolean = false,
    val lastError: String? = null,
    val savedAccounts: List<StoredSpotifyAccount> = emptyList(),
)

/**
 * Fetches and caches Spotify `client-token` headers from `clienttoken.spotify.com`
 * for web-player GraphQL and spclient requests.
 */
class SpotifyClientTokenFetcher(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun fetch(deviceId: String): Pair<String, Long>? {
        return runCatching {
            val payload = buildJsonObject {
                putJsonObject("client_data") {
                    put("client_version", "1.2.80.0.spotishit")
                    put("client_id", DEFAULT_WEB_CLIENT_ID)
                    putJsonObject("js_sdk_data") {
                        put("device_brand", "unknown")
                        put("device_model", "desktop")
                        put("os", "windows")
                        put("os_version", System.getProperty("os.version", "10.0"))
                        put("device_id", deviceId)
                        put("device_type", "computer")
                    }
                }
            }.toString()

            val req = Request.Builder()
                .url(CLIENT_TOKEN_URL)
                .header("Accept", "application/json")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body.string()
                val root = json.parseToJsonElement(body).jsonObject
                val granted = root["granted_token"]?.jsonObject ?: return null
                val token = granted["token"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it.length <= 4096 }
                    ?: return null
                val refreshSec = granted["refresh_after_seconds"]?.jsonPrimitive?.longOrNull
                    ?.coerceIn(3_600L, 1_209_600L) ?: 86_400L
                token to (System.currentTimeMillis() + refreshSec * 1000L)
            }
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_WEB_CLIENT_ID = "d8a5ed958d274c2e8ee717e6a4b0971d"
        private const val CLIENT_TOKEN_URL = "https://clienttoken.spotify.com/v1/clienttoken"
        private val RANDOM = SecureRandom()

        fun randomHex(byteCount: Int): String {
            val bytes = ByteArray(byteCount)
            RANDOM.nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Manages Spotify authentication on Spotishit Desktop:
 * - Anonymous web-player catalog token for instant Search / Albums / Artists / Tracks without login
 * - Account session via `sp_dc` (+ optional `sp_key`) cookie for Home feed, Playlists, Liked Songs,
 *   Library sync, Radio, and Spotify native synced lyrics
 * - Persists session atomically in `<appDataDir>/spotify-session.json`
 */
class SpotifySessionManager(
    private val sessionFile: File,
    private val clientTokenFetcher: SpotifyClientTokenFetcher = SpotifyClientTokenFetcher(),
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val tokenMutex = Mutex()
    private val publicTokenMutex = Mutex()
    private val fileLock = Any()

    @Volatile
    private var session: SpotifySessionData = loadSession()

    @Volatile
    private var accountTokenExpiresAtMs: Long = 0L

    @Volatile
    private var publicTokenExpiresAtMs: Long = 0L

    @Volatile
    private var lastClientTokenAttemptMs: Long = 0L

    private val _authState = MutableStateFlow(SpotifyAuthState())
    val authState: StateFlow<SpotifyAuthState> = _authState.asStateFlow()

    val isSignedIn: Boolean get() = _authState.value.isSignedIn && !Spotify.accessToken.isNullOrBlank()

    init {
        installHooks()
    }

    private fun installHooks() {
        Spotify.hooks = object : SpotifyHooks {
            override fun configureCatalogRequest(request: HttpRequestBuilder) {
                val ct = session.clientToken
                if (ct.isNotBlank() && session.clientTokenExpiresAtMs > System.currentTimeMillis()) {
                    request.header("client-token", ct)
                }
            }
        }
        Spotify.logger = { level, msg ->
            if (level == "E" || level == "W") {
                System.err.println("[Spotify/$level] $msg")
            }
        }
    }

    /** Boots the Spotify session: ensures anonymous catalog token and restores saved account cookie. */
    suspend fun initialize() {
        _authState.value = _authState.value.copy(
            isConnecting = true,
            statusMessage = "Connecting to Spotify…",
            lastError = null,
        )

        ensureClientToken()
        val anonOk = ensureCatalogToken(forceRefresh = false)

        if (session.spDc.isNotBlank()) {
            val accResult = refreshAccountTokenAndProfile()
            accResult.onSuccess { user ->
                val updated = upsertAccountLocked(user, session.spDc, session.spKey)
                _authState.value = SpotifyAuthState(
                    isSignedIn = true,
                    user = user,
                    hasAnonymousCatalog = anonOk,
                    statusMessage = "Connected as ${user.displayName?.ifBlank { null } ?: user.id}",
                    isConnecting = false,
                    savedAccounts = updated.accounts,
                )
            }.onFailure { err ->
                _authState.value = SpotifyAuthState(
                    isSignedIn = false,
                    user = null,
                    hasAnonymousCatalog = anonOk,
                    statusMessage = if (anonOk) "Guest catalog ready (saved session expired)" else "Spotify offline",
                    isConnecting = false,
                    lastError = err.message ?: "Saved Spotify session could not be restored",
                    savedAccounts = session.accounts,
                )
            }
        } else {
            _authState.value = SpotifyAuthState(
                isSignedIn = false,
                user = null,
                hasAnonymousCatalog = anonOk,
                statusMessage = if (anonOk) "Guest catalog connected (sign in for your library)" else "Unable to reach Spotify",
                isConnecting = false,
                lastError = if (anonOk) null else "Could not acquire Spotify anonymous token",
                savedAccounts = session.accounts,
            )
        }
    }

    /** Signs in using either a raw `sp_dc` cookie value or a full browser `Cookie:` header string. */
    suspend fun signInWithCookie(rawInput: String): Result<SpotifyUser> {
        val (spDc, spKey) = parseCookieInput(rawInput)
        if (spDc.isBlank()) {
            val err = IllegalArgumentException("Could not find a valid sp_dc cookie in the pasted text.")
            _authState.value = _authState.value.copy(lastError = err.message, isConnecting = false)
            return Result.failure(err)
        }

        _authState.value = _authState.value.copy(isConnecting = true, statusMessage = "Verifying Spotify cookie…", lastError = null)

        val tokenRes = SpotifyAuth.fetchAccessToken(spDc, spKey)
        if (tokenRes.isFailure) {
            val ex = tokenRes.exceptionOrNull() ?: IllegalStateException("Token request failed")
            _authState.value = _authState.value.copy(
                isConnecting = false,
                statusMessage = "Sign-in failed",
                lastError = friendlyAuthError(ex),
            )
            return Result.failure(Exception(friendlyAuthError(ex), ex))
        }

        val token = tokenRes.getOrThrow()
        ensureClientToken()
        Spotify.accessToken = token.accessToken
        accountTokenExpiresAtMs = clampExpiry(token.accessTokenExpirationTimestampMs)

        val meRes = Spotify.me()
        if (meRes.isFailure) {
            Spotify.accessToken = null
            accountTokenExpiresAtMs = 0L
            val ex = meRes.exceptionOrNull() ?: IllegalStateException("Could not load Spotify profile")
            _authState.value = _authState.value.copy(
                isConnecting = false,
                isSignedIn = false,
                statusMessage = "Profile lookup failed",
                lastError = ex.message ?: "Failed to read profile from Spotify",
            )
            return Result.failure(ex)
        }

        val user = meRes.getOrThrow()
        val updated = upsertAccountLocked(user, spDc, spKey)

        _authState.value = _authState.value.copy(
            isSignedIn = true,
            user = user,
            isConnecting = false,
            statusMessage = "Connected as ${user.displayName?.ifBlank { null } ?: user.id}",
            lastError = null,
            savedAccounts = updated.accounts,
        )
        return Result.success(user)
    }

    /** Switches instantly to another previously connected Spotify account without re-logging in. */
    suspend fun switchAccount(accountId: String): Result<SpotifyUser> {
        val target = session.accounts.firstOrNull { it.id == accountId }
            ?: return Result.failure(IllegalArgumentException("Аккаунт не найден"))
        val cookie = if (target.spKey.isNotBlank()) "sp_dc=${target.spDc}; sp_key=${target.spKey}" else target.spDc
        return signInWithCookie(cookie)
    }

    /** Removes a saved account from the multi-account pool. */
    suspend fun removeAccount(accountId: String) {
        val wasActive = session.activeAccountId == accountId || _authState.value.user?.id == accountId
        val nextAccounts = synchronized(fileLock) {
            val filtered = session.accounts.filterNot { it.id == accountId }
            session = session.copy(
                accounts = filtered,
                activeAccountId = if (wasActive) filtered.firstOrNull()?.id else session.activeAccountId,
            )
            saveSession(session)
            filtered
        }
        if (wasActive) {
            val next = nextAccounts.firstOrNull()
            if (next != null) {
                switchAccount(next.id)
            } else {
                signOut()
            }
        } else {
            _authState.value = _authState.value.copy(savedAccounts = nextAccounts)
        }
    }

    private fun upsertAccountLocked(user: SpotifyUser, spDc: String, spKey: String): SpotifySessionData = synchronized(fileLock) {
        val avatar = user.images.maxByOrNull { (it.width ?: 0) * (it.height ?: 0) }?.url
        val entry = StoredSpotifyAccount(
            id = user.id,
            displayName = user.displayName?.ifBlank { user.id } ?: user.id,
            avatarUrl = avatar,
            spDc = spDc,
            spKey = spKey,
        )
        val merged = (listOf(entry) + session.accounts.filterNot { it.id == user.id }).take(6)
        session = session.copy(spDc = spDc, spKey = spKey, accounts = merged, activeAccountId = user.id)
        saveSession(session)
        session
    }

    /** Clears the active Spotify account session while keeping anonymous catalog search active. */
    suspend fun signOut() {
        Spotify.accessToken = null
        accountTokenExpiresAtMs = 0L
        val remaining = synchronized(fileLock) {
            session = session.copy(spDc = "", spKey = "", activeAccountId = null)
            saveSession(session)
            session.accounts
        }
        val anonOk = ensureCatalogToken(forceRefresh = false)
        _authState.value = SpotifyAuthState(
            isSignedIn = false,
            user = null,
            hasAnonymousCatalog = anonOk,
            statusMessage = if (anonOk) "Signed out · Guest catalog active" else "Signed out",
            savedAccounts = remaining,
        )
    }

    /** Ensures a valid account token is loaded (returns false if not signed in or refresh fails). */
    suspend fun ensureAccountToken(forceRefresh: Boolean = false): Boolean = tokenMutex.withLock {
        val now = System.currentTimeMillis()
        if (!forceRefresh && !Spotify.accessToken.isNullOrBlank() && now < accountTokenExpiresAtMs - EXPIRY_MARGIN_MS) {
            return@withLock true
        }
        val spDc = session.spDc
        if (spDc.isBlank()) return@withLock false

        ensureClientToken()
        val res = SpotifyAuth.fetchAccessToken(spDc, session.spKey)
        res.fold(
            onSuccess = { tok ->
                Spotify.accessToken = tok.accessToken
                accountTokenExpiresAtMs = clampExpiry(tok.accessTokenExpirationTimestampMs)
                true
            },
            onFailure = { err ->
                if (err is Spotify.SpotifyException && err.statusCode == 401) {
                    Spotify.accessToken = null
                    accountTokenExpiresAtMs = 0L
                    _authState.value = _authState.value.copy(
                        isSignedIn = false,
                        lastError = "Spotify session expired. Please reconnect.",
                        statusMessage = "Session expired",
                    )
                }
                false
            },
        )
    }

    /** Ensures either an account token or an anonymous web-player catalog token is ready. */
    suspend fun ensureCatalogToken(forceRefresh: Boolean = false): Boolean {
        if (!forceRefresh && !Spotify.accessToken.isNullOrBlank() && System.currentTimeMillis() < accountTokenExpiresAtMs - EXPIRY_MARGIN_MS) {
            return true
        }
        if (session.spDc.isNotBlank() && ensureAccountToken(forceRefresh = forceRefresh)) {
            return true
        }
        return publicTokenMutex.withLock {
            val now = System.currentTimeMillis()
            if (!forceRefresh && !Spotify.publicAccessToken.isNullOrBlank() && now < publicTokenExpiresAtMs - EXPIRY_MARGIN_MS) {
                return@withLock true
            }
            ensureClientToken()
            val res = SpotifyAuth.fetchAnonymousToken()
            res.fold(
                onSuccess = { tok ->
                    Spotify.publicAccessToken = tok.accessToken
                    publicTokenExpiresAtMs = clampExpiry(tok.accessTokenExpirationTimestampMs)
                    if (!_authState.value.isSignedIn) {
                        _authState.value = _authState.value.copy(hasAnonymousCatalog = true, lastError = null)
                    }
                    true
                },
                onFailure = { err ->
                    System.err.println("[SpotifySession] Anonymous token failed: ${err.message}")
                    false
                },
            )
        }
    }

    private suspend fun refreshAccountTokenAndProfile(): Result<SpotifyUser> {
        val ok = ensureAccountToken(forceRefresh = true)
        if (!ok) return Result.failure(IllegalStateException("Saved sp_dc cookie was rejected or expired."))
        return Spotify.me()
    }

    private suspend fun ensureClientToken() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (session.clientToken.isNotBlank() && session.clientTokenExpiresAtMs > now + EXPIRY_MARGIN_MS) return@withContext
        if (now - lastClientTokenAttemptMs < 60_000L) return@withContext
        lastClientTokenAttemptMs = now
        val fetched = clientTokenFetcher.fetch(session.deviceId) ?: return@withContext
        synchronized(fileLock) {
            session = session.copy(clientToken = fetched.first, clientTokenExpiresAtMs = fetched.second)
            saveSession(session)
        }
    }

    private fun clampExpiry(reportedMs: Long): Long {
        val now = System.currentTimeMillis()
        val delta = (reportedMs - now).coerceIn(90_000L, 60L * 60L * 1000L)
        return now + delta
    }

    private fun friendlyAuthError(err: Throwable): String {
        val msg = err.message.orEmpty()
        return when {
            err is Spotify.SpotifyException && err.statusCode == 401 ->
                "Invalid or expired sp_dc cookie. Please copy a fresh sp_dc from open.spotify.com."
            msg.contains("anonymous", ignoreCase = true) ->
                "Spotify returned an anonymous session — make sure you are signed in at open.spotify.com and copy the full sp_dc value."
            msg.contains("TOTP", ignoreCase = true) ->
                "Failed to fetch Spotify web-player TOTP configuration. Check your internet connection."
            else -> msg.ifBlank { "Unable to connect to Spotify." }
        }
    }

    private fun loadSession(): SpotifySessionData {
        if (!sessionFile.isFile) return SpotifySessionData()
        return runCatching {
            json.decodeFromString<SpotifySessionData>(sessionFile.readText(Charsets.UTF_8))
        }.getOrDefault(SpotifySessionData())
    }

    private fun saveSession(data: SpotifySessionData) {
        runCatching {
            sessionFile.parentFile?.mkdirs()
            val tmp = File(sessionFile.parentFile, "${sessionFile.name}.tmp")
            tmp.writeText(json.encodeToString(data), Charsets.UTF_8)
            if (sessionFile.exists()) sessionFile.delete()
            tmp.renameTo(sessionFile)
        }
    }

    companion object {
        private const val EXPIRY_MARGIN_MS = 60_000L
        private val SP_DC_REGEX = Regex("""(?:^|[;\s"'`])sp_dc=([^;\s"'`\\]+)""")
        private val SP_KEY_REGEX = Regex("""(?:^|[;\s"'`])sp_key=([^;\s"'`\\]+)""")
        private val NETSCAPE_SP_DC_REGEX = Regex("""\tsp_dc\t([^\s\r\n]+)""")
        private val NETSCAPE_SP_KEY_REGEX = Regex("""\tsp_key\t([^\s\r\n]+)""")
        private val JSON_COOKIE_REGEX = Regex(""""name"\s*:\s*"(sp_dc|sp_key)"[^{}]*?"value"\s*:\s*"([^"]+)"""", RegexOption.DOT_MATCHES_ALL)
        private val JSON_COOKIE_REV_REGEX = Regex(""""value"\s*:\s*"([^"]+)"[^{}]*?"name"\s*:\s*"(sp_dc|sp_key)"""", RegexOption.DOT_MATCHES_ALL)

        /**
         * Parses any common Spotify cookie format into `(spDc, spKey)`:
         * 1. Browser extension JSON cookie export (`[{"name":"sp_dc","value":"..."}]`)
         * 2. Netscape `cookies.txt` (tab-delimited rows)
         * 3. `curl` / `fetch` / PowerShell snippet / `Cookie:` header / text containing `sp_dc=...`
         * 4. Raw single `sp_dc` token value
         */
        fun parseCookieInput(rawInput: String): Pair<String, String> {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return "" to ""

            // 1. JSON cookie export (Cookie-Editor, EditThisCookie, etc.)
            if (trimmed.contains("\"sp_dc\"") && trimmed.contains("\"value\"")) {
                var dc = ""
                var key = ""
                for (m in JSON_COOKIE_REGEX.findAll(trimmed)) {
                    if (m.groupValues[1] == "sp_dc" && dc.isEmpty()) dc = m.groupValues[2].trim()
                    if (m.groupValues[1] == "sp_key" && key.isEmpty()) key = m.groupValues[2].trim()
                }
                if (dc.isEmpty()) {
                    for (m in JSON_COOKIE_REV_REGEX.findAll(trimmed)) {
                        if (m.groupValues[2] == "sp_dc" && dc.isEmpty()) dc = m.groupValues[1].trim()
                        if (m.groupValues[2] == "sp_key" && key.isEmpty()) key = m.groupValues[1].trim()
                    }
                }
                if (dc.isNotEmpty()) return dc to key
            }

            // 2. Netscape cookies.txt
            if (trimmed.contains('\t')) {
                val dcMatch = NETSCAPE_SP_DC_REGEX.find(trimmed)
                if (dcMatch != null) {
                    val dc = dcMatch.groupValues[1].trim()
                    val key = NETSCAPE_SP_KEY_REGEX.find(trimmed)?.groupValues?.get(1)?.trim().orEmpty()
                    if (dc.isNotEmpty()) return dc to key
                }
            }

            // 3. cURL, fetch, Cookie: header, or any text containing sp_dc=...
            val unescaped = trimmed.replace("\\\"", "\"")
            val spDcMatch = SP_DC_REGEX.find(unescaped)
            if (spDcMatch != null) {
                val dc = spDcMatch.groupValues[1].trim().trim('"').trim('\'')
                val key = SP_KEY_REGEX.find(unescaped)?.groupValues?.get(1)?.trim()?.trim('"')?.trim('\'').orEmpty()
                if (dc.isNotEmpty()) return dc to key
            }

            // 4. Raw single sp_dc token
            val cleaned = trimmed.removePrefix("Cookie:").removePrefix("cookie:").trim().trim('"').trim('\'')
            return if (!cleaned.contains(';') && !cleaned.contains(' ') && !cleaned.contains('\n') && !cleaned.contains('\r') && cleaned.length >= 20) {
                cleaned to ""
            } else {
                "" to ""
            }
        }
    }
}
