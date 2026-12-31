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

import com.music.spotui.desktop.domain.model.Track
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

data class DriveAccountInfo(
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String = "",
    val usedBytes: Long = 0L,
    val limitBytes: Long = 0L,
)

data class DriveFileEntry(
    val id: String,
    val name: String,
    val sizeBytes: Long = 0L,
    val modifiedTime: String = "",
    val mimeType: String = "",
    val appProperties: Map<String, String> = emptyMap(),
    val description: String = "",
    val parentId: String = "",
)

data class DriveBackupDevice(
    val deviceId: String,
    val model: String,
    val name: String,
    val savedAt: String,
    val listener: String,
    val files: List<DriveFileEntry>,
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }
    val primaryDesktopBackup: DriveFileEntry?
        get() = files.firstOrNull { it.appProperties[GoogleDriveApiClient.KEY_KIND] == "backup" }
            ?: files.firstOrNull { it.name.endsWith(".json", ignoreCase = true) }
}

data class DriveCloudSong(
    val fileId: String,
    val fileName: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val container: String,
    val quality: String,
    val sourceProvider: String,
    val tier: String,
    val rules: String,
    val asset: String,
    val explicit: Boolean,
    val changedAtMs: Long,
) {
    fun toTrack(localFile: File? = null): Track = Track(
        id = trackId.ifBlank { "drive:$fileId" },
        title = title.ifBlank { fileName.substringBeforeLast('.') },
        artist = artist,
        album = album,
        durationMs = durationMs,
        sourceUri = localFile?.absolutePath ?: "drive://$fileId",
        artworkUrl = coverUrl.takeIf { it.isNotBlank() },
        codec = container.uppercase(),
        providerId = sourceProvider.ifBlank { "drive" },
        providerLabel = "Google Диск",
    )
}

data class GoogleDriveState(
    val connected: Boolean = false,
    val busy: Boolean = false,
    val busyMessage: String = "",
    val account: DriveAccountInfo? = null,
    val backups: List<DriveBackupDevice> = emptyList(),
    val cloudSongs: List<DriveCloudSong> = emptyList(),
    val autoSyncEnabled: Boolean = false,
    val keepSongsEnabled: Boolean = true,
    val lastSyncedAtMs: Long = 0L,
    val homeFolderUrl: String = "",
    val error: String? = null,
    val hasOAuthConfig: Boolean = false,
    val uploadProgress: Float = 0f,
    val activeAuthUrl: String = "",
)

class DriveApiException(val reason: Reason, message: String) : IOException(message) {
    enum class Reason {
        SIGNED_OUT,
        FULL,
        GONE,
        BUSY,
        FAILING,
        OTHER,
    }
}

@Serializable
private data class StoredDriveAuth(
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L,
    val clientId: String = "",
    val clientSecret: String = "",
    val deviceId: String = "",
    val autoSyncEnabled: Boolean = false,
    val keepSongsEnabled: Boolean = true,
    val homeFolderId: String = "",
    val lastSyncedAtMs: Long = 0L,
)

/**
 * Pure-JVM Google Drive v3 API client compatible with Spotishit Android's folder layout
 * (`Spotishit/Backups`, `Spotishit/Music/<Artist>/<Album>/...`) and `appProperties` metadata.
 */
class GoogleDriveApiClient(
    private val tokenProvider: (forceRefresh: Boolean) -> String?,
    private val baseUrl: String = DEFAULT_BASE_URL,
    client: OkHttpClient = defaultClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serviceUrl: HttpUrl = baseUrl.trimEnd('/').toHttpUrl()
    private val http: OkHttpClient = client.newBuilder()
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    fun about(): DriveAccountInfo {
        val url = path("drive/v3/about")
            .addQueryParameter("fields", "user(displayName,emailAddress,photoLink),storageQuota(limit,usage)")
            .build()
        val obj = requestJson { url(url) }
        val user = obj["user"] as? JsonObject
        val quota = obj["storageQuota"] as? JsonObject
        return DriveAccountInfo(
            displayName = user?.str("displayName").orEmpty(),
            email = user?.str("emailAddress").orEmpty(),
            photoUrl = user?.str("photoLink").orEmpty(),
            usedBytes = quota?.str("usage")?.toLongOrNull() ?: 0L,
            limitBytes = quota?.str("limit")?.toLongOrNull() ?: 0L,
        )
    }

    fun find(query: String, hidden: Boolean = false): List<DriveFileEntry> {
        val out = ArrayList<DriveFileEntry>()
        var pageToken = ""
        do {
            val urlBuilder = path("drive/v3/files")
                .addQueryParameter("q", "$query and trashed = false")
                .addQueryParameter("spaces", if (hidden) HIDDEN_SPACE else "drive")
                .addQueryParameter("fields", "nextPageToken,files($FIELDS)")
                .addQueryParameter("pageSize", "1000")
            if (pageToken.isNotEmpty()) urlBuilder.addQueryParameter("pageToken", pageToken)
            val obj = requestJson { url(urlBuilder.build()) }
            val files = obj["files"] as? JsonArray ?: JsonArray(emptyList())
            for (item in files) {
                val fileObj = item as? JsonObject ?: continue
                out.add(parseFileEntry(fileObj))
            }
            pageToken = obj.str("nextPageToken").orEmpty()
        } while (pageToken.isNotEmpty())
        return out
    }

    fun listByKinds(kinds: List<String>, hidden: Boolean = false): List<DriveFileEntry> {
        if (kinds.isEmpty()) return emptyList()
        val query = kinds.joinToString(" or ", "(", ")") { markClause(KEY_KIND, it) }
        return find(query, hidden)
    }

    fun folders(): List<DriveFileEntry> = find("mimeType = '$FOLDER_MIME'", hidden = false)

    fun createFolder(
        name: String,
        kind: String,
        parentId: String? = null,
        colorRgb: String? = null,
    ): DriveFileEntry {
        val payload = buildJsonObject {
            put("name", cleanName(name, "Spotishit"))
            put("mimeType", FOLDER_MIME)
            put("appProperties", buildJsonObject { put(KEY_KIND, trimMark(KEY_KIND, kind)) })
            if (!colorRgb.isNullOrBlank()) put("folderColorRgb", colorRgb)
            if (!parentId.isNullOrBlank()) put("parents", buildJsonArray { add(JsonPrimitive(parentId)) })
        }
        val url = path("drive/v3/files").addQueryParameter("fields", FIELDS).build()
        return parseFileEntry(requestJson { url(url).post(payload.toString().toRequestBody(JSON_MEDIA)) })
    }

    fun ensureHomeFolder(): DriveFileEntry {
        val existing = listByKinds(listOf(KIND_HOME), hidden = false).firstOrNull()
        if (existing != null) return existing
        return createFolder(name = "Spotishit", kind = KIND_HOME, parentId = null, colorRgb = HOME_COLOR_HEX)
    }

    fun ensureSubFolder(
        name: String,
        parentId: String,
        cache: MutableMap<Pair<String, String>, String>,
    ): String {
        val clean = cleanName(name, "Unknown")
        val key = parentId to clean
        cache[key]?.let { return it }
        if (cache.isEmpty()) {
            for (folder in folders()) {
                if (folder.parentId.isNotEmpty()) {
                    cache[folder.parentId to folder.name] = folder.id
                }
            }
            cache[key]?.let { return it }
        }
        val created = createFolder(name = clean, kind = KIND_FOLDER, parentId = parentId)
        cache[key] = created.id
        return created.id
    }

    fun writeMultipart(
        name: String,
        mimeType: String,
        bytes: ByteArray,
        appProperties: Map<String, String>,
        parentId: String,
        description: String = "",
        existingFileId: String? = null,
        existingParentId: String? = null,
    ): DriveFileEntry {
        val urlBuilder = path("upload/drive/v3/files").apply {
            if (!existingFileId.isNullOrBlank()) addPathSegment(existingFileId)
        }
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", FIELDS)

        val meta = buildMetadataJson(
            name = name,
            appProperties = appProperties,
            parentId = if (existingFileId == null) parentId else null,
            description = description,
        )
        if (existingFileId != null && !existingParentId.isNullOrBlank() && existingParentId != parentId && parentId != HIDDEN_SPACE) {
            urlBuilder.addQueryParameter("addParents", parentId)
            urlBuilder.addQueryParameter("removeParents", existingParentId)
        }

        val multipart = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(meta.toString().toRequestBody(JSON_MEDIA))
            .addPart(bytes.toRequestBody(mimeType.toMediaType()))
            .build()

        val method = if (existingFileId == null) "POST" else "PATCH"
        return parseFileEntry(requestJson { url(urlBuilder.build()).method(method, multipart) })
    }

    fun uploadResumable(
        name: String,
        mimeType: String,
        file: File,
        appProperties: Map<String, String>,
        parentId: String,
        description: String = "",
        onProgress: (Float) -> Unit = {},
    ): DriveFileEntry {
        val initUrl = path("upload/drive/v3/files")
            .addQueryParameter("uploadType", "resumable")
            .addQueryParameter("fields", FIELDS)
            .build()
        val meta = buildMetadataJson(
            name = name,
            appProperties = appProperties,
            parentId = parentId,
            description = description,
        )
        val body = StreamingFileRequestBody(file, mimeType.toMediaType(), onProgress)
        val uploadUrl = executeWithRetry({
            url(initUrl)
            header("X-Upload-Content-Type", mimeType)
            header("X-Upload-Content-Length", file.length().toString())
            post(meta.toString().toRequestBody(JSON_MEDIA))
        }) { resp ->
            resp.header("Location")
        } ?: throw DriveApiException(DriveApiException.Reason.OTHER, "Google Диск не вернул адрес загрузки")

        return parseFileEntry(requestJson { url(uploadUrl).put(body) })
    }

    fun readBytes(fileId: String): ByteArray = executeWithRetry({
        url(contentUrl(fileId))
    }) { resp ->
        resp.body?.bytes() ?: ByteArray(0)
    }

    fun downloadToFile(
        fileId: String,
        destFile: File,
        onProgress: (Float) -> Unit = {},
    ): File {
        destFile.parentFile?.mkdirs()
        val tmp = File(destFile.parentFile, "${destFile.name}.part")
        executeWithRetry({
            url(contentUrl(fileId))
        }) { resp ->
            val body = resp.body ?: throw DriveApiException(DriveApiException.Reason.OTHER, "Пустой ответ сервера")
            val total = body.contentLength()
            body.byteStream().use { input ->
                tmp.outputStream().buffered(64 * 1024).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var readTotal = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        readTotal += n
                        if (total > 0L) onProgress((readTotal.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        if (destFile.exists()) destFile.delete()
        if (!tmp.renameTo(destFile)) {
            tmp.copyTo(destFile, overwrite = true)
            tmp.delete()
        }
        onProgress(1f)
        return destFile
    }

    fun delete(fileId: String) {
        try {
            executeWithRetry({
                url(path("drive/v3/files").addPathSegment(fileId).build()).delete()
            }) {}
        } catch (ex: DriveApiException) {
            if (ex.reason != DriveApiException.Reason.GONE) throw ex
        }
    }

    fun contentUrl(fileId: String): HttpUrl =
        path("drive/v3/files").addPathSegment(fileId).addQueryParameter("alt", "media").build()

    private fun path(segments: String): HttpUrl.Builder =
        serviceUrl.newBuilder().addPathSegments(segments)

    private fun buildMetadataJson(
        name: String,
        appProperties: Map<String, String>,
        parentId: String?,
        description: String,
    ): JsonObject = buildJsonObject {
        put("name", name)
        if (description.isNotEmpty()) put("description", description)
        if (!parentId.isNullOrBlank()) put("parents", buildJsonArray { add(JsonPrimitive(parentId)) })
        put("appProperties", buildJsonObject {
            for ((k, v) in appProperties) {
                if (v.isNotEmpty()) put(k, trimMark(k, v))
            }
        })
    }

    private fun parseFileEntry(obj: JsonObject): DriveFileEntry {
        val propsObj = obj["appProperties"] as? JsonObject
        val props = propsObj?.entries?.associate { (k, v) ->
            k to (v.jsonPrimitive.contentOrNull.orEmpty())
        } ?: emptyMap()
        val parents = obj["parents"] as? JsonArray
        val firstParent = parents?.firstOrNull()?.jsonPrimitive?.contentOrNull.orEmpty()
        return DriveFileEntry(
            id = obj.str("id").orEmpty(),
            name = obj.str("name").orEmpty(),
            sizeBytes = obj.str("size")?.toLongOrNull() ?: 0L,
            modifiedTime = obj.str("modifiedTime").orEmpty(),
            mimeType = obj.str("mimeType").orEmpty(),
            appProperties = props,
            description = obj.str("description").orEmpty(),
            parentId = firstParent,
        )
    }

    private fun requestJson(configure: Request.Builder.() -> Unit): JsonObject =
        executeWithRetry(configure) { resp ->
            val raw = resp.body?.string().orEmpty()
            if (raw.isBlank()) JsonObject(emptyMap()) else json.parseToJsonElement(raw).jsonObject
        }

    private fun <T> executeWithRetry(
        configure: Request.Builder.() -> Unit,
        reader: (Response) -> T,
    ): T {
        val pauses = RETRY_PAUSES_MS.iterator()
        var forceRefresh = false
        while (true) {
            val token = tokenProvider(forceRefresh)
                ?: throw DriveApiException(DriveApiException.Reason.SIGNED_OUT, "Сессия Google Диска истекла — войдите заново")
            val request = Request.Builder()
                .apply(configure)
                .header("Authorization", "Bearer $token")
                .build()
            val error = http.newCall(request).execute().use { resp ->
                if (resp.isSuccessful) return reader(resp)
                if (resp.code == 401 && !forceRefresh) {
                    null
                } else {
                    classifyError(resp)
                }
            }
            if (error == null) {
                forceRefresh = true
                continue
            }
            val retryable = error.reason == DriveApiException.Reason.BUSY || error.reason == DriveApiException.Reason.FAILING
            if (retryable && pauses.hasNext()) {
                Thread.sleep(pauses.nextLong())
                continue
            }
            throw error
        }
    }

    private fun classifyError(resp: Response): DriveApiException {
        val body = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
        val apiMessage = runCatching {
            val errObj = json.parseToJsonElement(body).jsonObject["error"] as? JsonObject
            errObj?.str("message")
        }.getOrNull().orEmpty().ifBlank { "HTTP ${resp.code}" }
        val reason = when {
            resp.code == 401 -> DriveApiException.Reason.SIGNED_OUT
            resp.code == 404 -> DriveApiException.Reason.GONE
            resp.code == 429 -> DriveApiException.Reason.BUSY
            resp.code in 500..599 -> DriveApiException.Reason.FAILING
            resp.code == 403 && (body.contains("storageQuotaExceeded", true) || body.contains("quota", true)) ->
                DriveApiException.Reason.FULL
            resp.code == 403 && body.contains("rateLimit", true) -> DriveApiException.Reason.BUSY
            else -> DriveApiException.Reason.OTHER
        }
        return DriveApiException(reason, apiMessage)
    }

    private class StreamingFileRequestBody(
        private val file: File,
        private val mediaType: MediaType,
        private val onProgress: (Float) -> Unit,
    ) : RequestBody() {
        private val length = file.length()
        override fun contentType(): MediaType = mediaType
        override fun contentLength(): Long = length
        override fun writeTo(sink: BufferedSink) {
            file.source().use { src ->
                var sent = 0L
                while (true) {
                    val read = src.read(sink.buffer, 64L * 1024L)
                    if (read < 0L) break
                    sink.emitCompleteSegments()
                    sent += read
                    if (length > 0L) onProgress((sent.toFloat() / length).coerceIn(0f, 1f))
                }
            }
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://www.googleapis.com"
        const val HIDDEN_SPACE = "appDataFolder"
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
        const val HOME_COLOR_HEX = "#e0245e"

        const val KEY_KIND = "kind"
        const val KEY_DEVICE = "device"
        const val KEY_MODEL = "model"
        const val KEY_NAME = "phone"
        const val KEY_LISTENER = "listener"
        const val KEY_TRACK = "track"
        const val KEY_SOURCE = "source"
        const val KEY_TIER = "tier"
        const val KEY_RULES = "rules"
        const val KEY_ASSET = "asset"
        const val KEY_CONTAINER = "container"
        const val KEY_QUALITY = "quality"
        const val KEY_MS = "ms"
        const val KEY_EXPLICIT = "explicit"
        const val KEY_COVER = "cover"
        const val KEY_CHOSEN = "chosen"

        const val KIND_HOME = "home"
        const val KIND_FOLDER = "folder"
        const val KIND_SONG = "song"
        const val KIND_BACKUP = "backup"

        val BACKUP_KINDS_VISIBLE = listOf("appearance", "backup", "extensions", "playlists", "listening")
        val BACKUP_KINDS_HIDDEN = listOf("keys")

        private const val FIELDS = "id,name,size,modifiedTime,mimeType,appProperties,description,parents"
        private const val MARK_MAX_BYTES = 124
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val RETRY_PAUSES_MS = longArrayOf(600L, 1_500L, 3_500L)

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(90, TimeUnit.SECONDS)
                .build()
        }

        private fun markClause(key: String, value: String): String =
            "appProperties has { key='$key' and value='$value' }"

        internal fun cleanName(raw: String, fallback: String): String {
            val cleaned = raw
                .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), " ")
                .trim()
                .take(80)
            return cleaned.ifEmpty { fallback }
        }

        internal fun trimMark(key: String, value: String): String {
            val budget = (MARK_MAX_BYTES - key.toByteArray(StandardCharsets.UTF_8).size).coerceAtLeast(1)
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            if (bytes.size <= budget) return value
            var end = value.length
            while (end > 0 && value.substring(0, end).toByteArray(StandardCharsets.UTF_8).size > budget) {
                end--
            }
            return value.substring(0, end)
        }

        /** Parses a Drive file entry written by either Spotishit Desktop or Android `DriveSongs`. */
        internal fun parseCloudSong(file: DriveFileEntry): DriveCloudSong? {
            val marks = file.appProperties
            val trackId = marks[KEY_TRACK]?.takeIf { it.isNotBlank() } ?: return null
            val lines = file.description.split('\n')
            val ext = marks[KEY_CONTAINER]?.takeIf { it.isNotBlank() }
                ?: file.name.substringAfterLast('.', "m4a").lowercase()
            return DriveCloudSong(
                fileId = file.id,
                fileName = file.name,
                trackId = trackId,
                title = lines.getOrNull(0).orEmpty().ifBlank { file.name.substringBeforeLast('.') },
                artist = lines.getOrNull(1).orEmpty(),
                album = lines.getOrNull(2).orEmpty(),
                coverUrl = marks[KEY_COVER].orEmpty(),
                durationMs = marks[KEY_MS]?.toLongOrNull() ?: 0L,
                sizeBytes = file.sizeBytes,
                container = ext,
                quality = marks[KEY_QUALITY].orEmpty(),
                sourceProvider = marks[KEY_SOURCE].orEmpty(),
                tier = marks[KEY_TIER].orEmpty(),
                rules = marks[KEY_RULES].orEmpty(),
                asset = marks[KEY_ASSET].orEmpty(),
                explicit = marks[KEY_EXPLICIT] == "1",
                changedAtMs = runCatching { Instant.parse(file.modifiedTime).toEpochMilli() }.getOrDefault(0L),
            )
        }

        internal fun mimeTypeForExtension(ext: String): String = when (ext.lowercase().trimStart('.')) {
            "flac" -> "audio/flac"
            "mp3" -> "audio/mpeg"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/wav"
            "webm" -> "audio/webm"
            else -> "audio/mp4"
        }

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull
    }
}

data class OAuthTokenResponse(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
)

/**
 * RFC 8252 Desktop OAuth 2.0 Loopback flow with PKCE (S256) for Google Drive.
 */
class GoogleDriveOAuthHelper(
    private val tokenEndpoint: String = DEFAULT_TOKEN_ENDPOINT,
    private val authEndpoint: String = DEFAULT_AUTH_ENDPOINT,
    private val httpClient: OkHttpClient = defaultHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun authorizeWithLoopback(
        clientId: String,
        clientSecret: String,
        openBrowser: (String) -> Unit,
        timeoutSeconds: Long = 180L,
    ): OAuthTokenResponse {
        val codeVerifier = generateRandomBase64Url(32)
        val codeChallenge = sha256Base64Url(codeVerifier)
        val expectedState = generateRandomBase64Url(16)
        val codeFuture = CompletableFuture<String>()

        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val port = server.address.port
        val redirectUri = "http://127.0.0.1:$port/callback"

        server.createContext("/callback") { exchange ->
            val query = exchange.requestURI.rawQuery.orEmpty()
            val params = parseQueryParams(query)
            val err = params["error"]
            val state = params["state"]
            val code = params["code"]

            val (status, html) = when {
                err != null -> {
                    codeFuture.completeExceptionally(IOException("Вход отменён или отклонён: $err"))
                    400 to htmlPage("Вход отменён", "Можно закрыть эту вкладку и вернуться в Spotishit.")
                }
                state != expectedState || code.isNullOrBlank() -> {
                    codeFuture.completeExceptionally(IOException("Некорректный ответ авторизации (state mismatch)"))
                    400 to htmlPage("Ошибка авторизации", "Не удалось подтвердить запрос. Попробуйте снова в Spotishit.")
                }
                else -> {
                    codeFuture.complete(code)
                    200 to htmlPage("Google Диск подключён!", "Вы можете закрыть эту вкладку и вернуться в Spotishit Desktop.")
                }
            }
            val bytes = html.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()

        try {
            val authUrl = buildString {
                append(authEndpoint)
                append("?response_type=code")
                append("&client_id=").append(enc(clientId))
                append("&redirect_uri=").append(enc(redirectUri))
                append("&scope=").append(enc(SCOPES))
                append("&access_type=offline")
                append("&prompt=consent")
                append("&state=").append(enc(expectedState))
                append("&code_challenge=").append(enc(codeChallenge))
                append("&code_challenge_method=S256")
            }
            openBrowser(authUrl)
            val code = codeFuture.get(timeoutSeconds, TimeUnit.SECONDS)
            return exchangeCode(clientId, clientSecret, code, codeVerifier, redirectUri)
        } finally {
            server.stop(0)
        }
    }

    fun exchangeCode(
        clientId: String,
        clientSecret: String,
        code: String,
        codeVerifier: String,
        redirectUri: String,
    ): OAuthTokenResponse {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("client_id", clientId)
            .add("redirect_uri", redirectUri)
            .add("code_verifier", codeVerifier)
            .apply { if (clientSecret.isNotBlank()) add("client_secret", clientSecret) }
            .build()
        return postTokenRequest(form)
    }

    fun refreshAccessToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
    ): OAuthTokenResponse {
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", clientId)
            .apply { if (clientSecret.isNotBlank()) add("client_secret", clientSecret) }
            .build()
        return postTokenRequest(form, fallbackRefreshToken = refreshToken)
    }

    private fun postTokenRequest(
        form: FormBody,
        fallbackRefreshToken: String = "",
    ): OAuthTokenResponse {
        val req = Request.Builder().url(tokenEndpoint).post(form).build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Ошибка OAuth токена (HTTP ${resp.code}): ${raw.take(240)}")
            }
            val obj = json.parseToJsonElement(raw).jsonObject
            val access = (obj["access_token"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (access.isBlank()) throw IOException("Ответ OAuth не содержит access_token")
            val refresh = (obj["refresh_token"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { fallbackRefreshToken }
            val expiresIn = (obj["expires_in"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 3600L
            return OAuthTokenResponse(access, refresh, expiresIn)
        }
    }

    companion object {
        const val DEFAULT_AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
        const val DEFAULT_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        const val SCOPES = "https://www.googleapis.com/auth/drive.file https://www.googleapis.com/auth/drive.appdata"

        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
        }

        private fun generateRandomBase64Url(numBytes: Int): String {
            val bytes = ByteArray(numBytes)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        private fun sha256Base64Url(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.US_ASCII))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

        private fun parseQueryParams(query: String): Map<String, String> =
            query.split('&')
                .mapNotNull { pair ->
                    val idx = pair.indexOf('=')
                    if (idx <= 0) null
                    else URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8) to
                        URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8)
                }
                .toMap()

        private fun htmlPage(title: String, body: String): String = """
            <!doctype html>
            <html lang="ru">
            <head><meta charset="utf-8"><title>$title</title>
            <style>
              body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;background:#121212;color:#fff;
                   display:flex;align-items:center;justify-content:center;height:100vh;margin:0}
              .card{background:#1e1e1e;border:1px solid #333;border-radius:16px;padding:32px 36px;max-width:420px;text-align:center}
              h1{font-size:20px;margin:0 0 10px;color:#1db954}p{font-size:14px;color:#b3b3b3;margin:0;line-height:1.5}
            </style></head>
            <body><div class="card"><h1>$title</h1><p>$body</p></div></body></html>
        """.trimIndent()
    }
}

/**
 * Coordinates Google Drive authentication, token refresh, backups (`Spotishit/Backups`),
 * and cloud audio cache (`Spotishit/Music/<Artist>/<Album>/...`) for Spotishit Desktop.
 */
class GoogleDriveSyncManager(
    private val authFile: File,
    private val onToast: (String) -> Unit = {},
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val oauth = GoogleDriveOAuthHelper()
    private val folderCache = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, String>()
    private val syncMutex = Mutex()

    @Volatile
    private var auth: StoredDriveAuth = loadAuth()

    private val api = GoogleDriveApiClient(tokenProvider = ::getValidAccessToken)

    private val _state = MutableStateFlow(
        GoogleDriveState(
            connected = auth.accessToken.isNotBlank() || auth.refreshToken.isNotBlank(),
            autoSyncEnabled = auth.autoSyncEnabled,
            keepSongsEnabled = auth.keepSongsEnabled,
            lastSyncedAtMs = auth.lastSyncedAtMs,
            homeFolderUrl = auth.homeFolderId.takeIf { it.isNotBlank() }
                ?.let { "https://drive.google.com/drive/folders/$it" }.orEmpty(),
            hasOAuthConfig = auth.clientId.isNotBlank(),
        ),
    )
    val state: StateFlow<GoogleDriveState> = _state.asStateFlow()

    fun hasSavedSession(): Boolean = synchronized(lock) {
        auth.accessToken.isNotBlank() || auth.refreshToken.isNotBlank()
    }

    fun savedClientId(): String = synchronized(lock) { auth.clientId }
    fun savedClientSecret(): String = synchronized(lock) { auth.clientSecret }
    fun currentDeviceId(): String = synchronized(lock) { ensureDeviceIdLocked() }

    suspend fun connectWithOAuth(
        clientId: String,
        clientSecret: String,
        openBrowser: (String) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanId = clientId.trim()
        val cleanSecret = clientSecret.trim()
        if (cleanId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Укажите OAuth Client ID"))
        }
        setBusy(true, "Ожидание входа в браузере…")
        try {
            val tokens = oauth.authorizeWithLoopback(
                clientId = cleanId,
                clientSecret = cleanSecret,
                openBrowser = { url ->
                    _state.update { it.copy(activeAuthUrl = url) }
                    openBrowser(url)
                },
            )
            synchronized(lock) {
                auth = auth.copy(
                    accessToken = tokens.accessToken,
                    refreshToken = tokens.refreshToken,
                    expiresAtMs = System.currentTimeMillis() + tokens.expiresInSeconds * 1000L,
                    clientId = cleanId,
                    clientSecret = cleanSecret,
                    deviceId = ensureDeviceIdLocked(),
                )
                saveAuthLocked()
            }
            refreshAllInternal()
            onToast("Google Диск подключён")
            Result.success(Unit)
        } catch (t: Throwable) {
            _state.update { it.copy(busy = false, busyMessage = "", activeAuthUrl = "", error = t.message) }
            onToast("Ошибка входа в Google Диск: ${t.message}")
            Result.failure(t)
        }
    }

    suspend fun connectWithAccessToken(accessToken: String): Result<Unit> = withContext(Dispatchers.IO) {
        val clean = accessToken.trim()
        if (clean.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Введите access token"))
        }
        setBusy(true, "Проверка токена Google Диска…")
        try {
            synchronized(lock) {
                auth = auth.copy(
                    accessToken = clean,
                    refreshToken = "",
                    expiresAtMs = System.currentTimeMillis() + 50L * 60L * 1000L,
                    deviceId = ensureDeviceIdLocked(),
                )
                saveAuthLocked()
            }
            refreshAllInternal()
            onToast("Google Диск подключён по токену")
            Result.success(Unit)
        } catch (t: Throwable) {
            synchronized(lock) {
                auth = auth.copy(accessToken = "", refreshToken = "", expiresAtMs = 0L)
                saveAuthLocked()
            }
            _state.update { it.copy(connected = false, busy = false, busyMessage = "", error = t.message) }
            onToast("Не удалось подключиться: ${t.message}")
            Result.failure(t)
        }
    }

    fun disconnect() {
        synchronized(lock) {
            folderCache.clear()
            auth = auth.copy(
                accessToken = "",
                refreshToken = "",
                expiresAtMs = 0L,
                homeFolderId = "",
                lastSyncedAtMs = 0L,
            )
            saveAuthLocked()
        }
        _state.value = GoogleDriveState(
            connected = false,
            hasOAuthConfig = auth.clientId.isNotBlank(),
            autoSyncEnabled = auth.autoSyncEnabled,
            keepSongsEnabled = auth.keepSongsEnabled,
        )
        onToast("Google Диск отключён")
    }

    suspend fun refreshAll(): Result<Unit> = withContext(Dispatchers.IO) {
        if (!hasSavedSession()) return@withContext Result.failure(IllegalStateException("Google Диск не подключён"))
        syncMutex.withLock {
            setBusy(true, "Синхронизация с Google Диском…")
            try {
                refreshAllInternal()
                Result.success(Unit)
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        busy = false,
                        busyMessage = "",
                        error = t.message,
                        connected = if (t is DriveApiException && t.reason == DriveApiException.Reason.SIGNED_OUT) false else it.connected,
                    )
                }
                Result.failure(t)
            }
        }
    }

    suspend fun backupSettingsAndPlaylists(
        desktopSnapshotJson: String,
        listenerMark: String = "",
        silent: Boolean = false,
    ): Result<DriveFileEntry> = withContext(Dispatchers.IO) {
        if (!hasSavedSession()) return@withContext Result.failure(IllegalStateException("Google Диск не подключён"))
        syncMutex.withLock {
            if (!silent) setBusy(true, "Сохранение бэкапа в Google Диск…")
            try {
                val home = api.ensureHomeFolder()
                val backupsFolderId = api.ensureSubFolder("Backups", home.id, folderCache)
                val deviceId = currentDeviceId()
                val pcName = resolveDesktopName()
                val marks = buildMap {
                    put(GoogleDriveApiClient.KEY_KIND, GoogleDriveApiClient.KIND_BACKUP)
                    put(GoogleDriveApiClient.KEY_DEVICE, deviceId)
                    put(GoogleDriveApiClient.KEY_MODEL, "Windows PC")
                    put(GoogleDriveApiClient.KEY_NAME, pcName)
                    if (listenerMark.isNotBlank()) put(GoogleDriveApiClient.KEY_LISTENER, listenerMark)
                }
                val existing = api.listByKinds(listOf(GoogleDriveApiClient.KIND_BACKUP), hidden = false)
                    .firstOrNull { it.appProperties[GoogleDriveApiClient.KEY_DEVICE] == deviceId }
                val fileName = "${GoogleDriveApiClient.cleanName(pcName, "Desktop")} backup.json"
                val saved = api.writeMultipart(
                    name = fileName,
                    mimeType = "application/json",
                    bytes = desktopSnapshotJson.toByteArray(StandardCharsets.UTF_8),
                    appProperties = marks,
                    parentId = backupsFolderId,
                    description = "Spotishit Desktop backup ($pcName)",
                    existingFileId = existing?.id,
                    existingParentId = existing?.parentId,
                )
                synchronized(lock) {
                    auth = auth.copy(homeFolderId = home.id, lastSyncedAtMs = System.currentTimeMillis())
                    saveAuthLocked()
                }
                refreshAllInternal()
                if (!silent) onToast("Бэкап сохранён в Google Диск")
                Result.success(saved)
            } catch (t: Throwable) {
                _state.update { it.copy(busy = false, busyMessage = "", error = t.message) }
                if (!silent) onToast("Ошибка бэкапа: ${t.message}")
                Result.failure(t)
            }
        }
    }

    suspend fun downloadBackupText(fileId: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val bytes = api.readBytes(fileId)
            Result.success(String(bytes, StandardCharsets.UTF_8))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun deleteBackup(device: DriveBackupDevice): Result<Unit> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            setBusy(true, "Удаление бэкапа…")
            try {
                for (file in device.files) {
                    api.delete(file.id)
                }
                refreshAllInternal()
                onToast("Бэкап удалён")
                Result.success(Unit)
            } catch (t: Throwable) {
                _state.update { it.copy(busy = false, busyMessage = "", error = t.message) }
                onToast("Не удалось удалить бэкап: ${t.message}")
                Result.failure(t)
            }
        }
    }

    suspend fun uploadSong(
        track: Track,
        audioFile: File,
        onProgress: (Float) -> Unit = {},
    ): Result<DriveCloudSong> = withContext(Dispatchers.IO) {
        if (!hasSavedSession()) return@withContext Result.failure(IllegalStateException("Google Диск не подключён"))
        if (!audioFile.isFile || audioFile.length() <= 0L) {
            return@withContext Result.failure(IllegalArgumentException("Аудиофайл трека не найден на диске"))
        }
        syncMutex.withLock {
            setBusy(true, "Загрузка «${track.title}» в Google Диск…")
            _state.update { it.copy(uploadProgress = 0f) }
            try {
                val home = api.ensureHomeFolder()
                val musicFolderId = api.ensureSubFolder("Music", home.id, folderCache)
                val artistFolderId = api.ensureSubFolder(track.displayArtist, musicFolderId, folderCache)
                val albumFolderId = api.ensureSubFolder(track.displayAlbum, artistFolderId, folderCache)
                val ext = audioFile.extension.lowercase().ifBlank { "m4a" }
                val numPrefix = if (track.trackNumber > 0) String.format("%02d ", track.trackNumber) else ""
                val fileName = "${GoogleDriveApiClient.cleanName("$numPrefix${track.title}", "track")}.$ext"
                val marks = buildMap {
                    put(GoogleDriveApiClient.KEY_KIND, GoogleDriveApiClient.KIND_SONG)
                    put(GoogleDriveApiClient.KEY_TRACK, track.spotifyTrackId?.takeIf { it.isNotBlank() } ?: track.id)
                    put(GoogleDriveApiClient.KEY_SOURCE, track.providerId?.takeIf { it.isNotBlank() } ?: "desktop")
                    put(GoogleDriveApiClient.KEY_TIER, if (track.lossless) "lossless" else "high")
                    put(GoogleDriveApiClient.KEY_ASSET, "desktop-${UUID.randomUUID().toString().take(8)}")
                    put(GoogleDriveApiClient.KEY_CONTAINER, ext)
                    if (track.qualityBadge.isNotBlank()) put(GoogleDriveApiClient.KEY_QUALITY, track.qualityBadge)
                    if (track.durationMs > 0L) put(GoogleDriveApiClient.KEY_MS, track.durationMs.toString())
                    if (!track.artworkUrl.isNullOrBlank()) put(GoogleDriveApiClient.KEY_COVER, track.artworkUrl!!)
                    put(GoogleDriveApiClient.KEY_CHOSEN, "1")
                }
                val desc = "${track.title}\n${track.displayArtist}\n${track.displayAlbum}"
                val uploaded = api.uploadResumable(
                    name = fileName,
                    mimeType = GoogleDriveApiClient.mimeTypeForExtension(ext),
                    file = audioFile,
                    appProperties = marks,
                    parentId = albumFolderId,
                    description = desc,
                    onProgress = { p ->
                        _state.update { it.copy(uploadProgress = p) }
                        onProgress(p)
                    },
                )
                val song = GoogleDriveApiClient.parseCloudSong(uploaded)
                    ?: throw IOException("Не удалось прочитать метаданные загруженного трека")
                refreshAllInternal()
                onToast("Трек «${track.title}» загружен в Google Диск")
                Result.success(song)
            } catch (t: Throwable) {
                _state.update { it.copy(busy = false, busyMessage = "", uploadProgress = 0f, error = t.message) }
                onToast("Ошибка загрузки трека: ${t.message}")
                Result.failure(t)
            }
        }
    }

    suspend fun downloadCloudSong(
        song: DriveCloudSong,
        cacheDir: File,
        onProgress: (Float) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        val ext = song.container.ifBlank { "m4a" }
        val target = File(cacheDir, "drive-${song.fileId}.$ext")
        if (target.isFile && target.length() > 0L) {
            return@withContext Result.success(target)
        }
        try {
            api.downloadToFile(song.fileId, target, onProgress)
            Result.success(target)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun deleteCloudSong(song: DriveCloudSong): Result<Unit> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            setBusy(true, "Удаление трека из облака…")
            try {
                api.delete(song.fileId)
                refreshAllInternal()
                onToast("Трек удалён из Google Диска")
                Result.success(Unit)
            } catch (t: Throwable) {
                _state.update { it.copy(busy = false, busyMessage = "", error = t.message) }
                onToast("Не удалось удалить трек: ${t.message}")
                Result.failure(t)
            }
        }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        synchronized(lock) {
            auth = auth.copy(autoSyncEnabled = enabled)
            saveAuthLocked()
        }
        _state.update { it.copy(autoSyncEnabled = enabled) }
    }

    fun setKeepSongsEnabled(enabled: Boolean) {
        synchronized(lock) {
            auth = auth.copy(keepSongsEnabled = enabled)
            saveAuthLocked()
        }
        _state.update { it.copy(keepSongsEnabled = enabled) }
    }

    private fun refreshAllInternal() {
        val account = api.about()
        val home = api.ensureHomeFolder()
        val visibleBackups = api.listByKinds(GoogleDriveApiClient.BACKUP_KINDS_VISIBLE, hidden = false)
        val hiddenBackups = runCatching {
            api.listByKinds(GoogleDriveApiClient.BACKUP_KINDS_HIDDEN, hidden = true)
        }.getOrDefault(emptyList())
        val allBackupFiles = (visibleBackups + hiddenBackups).sortedByDescending { it.modifiedTime }
        val grouped = allBackupFiles
            .groupBy { it.appProperties[GoogleDriveApiClient.KEY_DEVICE].orEmpty() }
            .map { (deviceId, files) ->
                fun firstMark(key: String) = files.firstNotNullOfOrNull { it.appProperties[key]?.takeIf(String::isNotBlank) }.orEmpty()
                val model = firstMark(GoogleDriveApiClient.KEY_MODEL)
                DriveBackupDevice(
                    deviceId = deviceId.ifBlank { files.first().id },
                    model = model.ifBlank { "Device" },
                    name = firstMark(GoogleDriveApiClient.KEY_NAME).ifBlank { model.ifBlank { "Spotishit" } },
                    savedAt = files.first().modifiedTime,
                    listener = firstMark(GoogleDriveApiClient.KEY_LISTENER),
                    files = files,
                )
            }
            .sortedByDescending { it.savedAt }

        val cloudSongs = api.listByKinds(listOf(GoogleDriveApiClient.KIND_SONG), hidden = false)
            .mapNotNull(GoogleDriveApiClient::parseCloudSong)
            .sortedByDescending { it.changedAtMs }

        val syncedAt = System.currentTimeMillis()
        synchronized(lock) {
            auth = auth.copy(homeFolderId = home.id, lastSyncedAtMs = syncedAt)
            saveAuthLocked()
        }
        _state.value = GoogleDriveState(
            connected = true,
            busy = false,
            busyMessage = "",
            account = account,
            backups = grouped,
            cloudSongs = cloudSongs,
            autoSyncEnabled = auth.autoSyncEnabled,
            keepSongsEnabled = auth.keepSongsEnabled,
            lastSyncedAtMs = syncedAt,
            homeFolderUrl = "https://drive.google.com/drive/folders/${home.id}",
            error = null,
            hasOAuthConfig = auth.clientId.isNotBlank(),
            uploadProgress = 0f,
        )
    }

    private fun getValidAccessToken(forceRefresh: Boolean): String? {
        val current = synchronized(lock) { auth }
        if (current.accessToken.isBlank() && current.refreshToken.isBlank()) return null
        val expiringSoon = System.currentTimeMillis() >= current.expiresAtMs - 60_000L
        if (!forceRefresh && !expiringSoon && current.accessToken.isNotBlank()) {
            return current.accessToken
        }
        if (current.refreshToken.isBlank() || current.clientId.isBlank()) {
            return if (forceRefresh) null else current.accessToken.takeIf { it.isNotBlank() }
        }
        return runCatching {
            val refreshed = oauth.refreshAccessToken(current.clientId, current.clientSecret, current.refreshToken)
            synchronized(lock) {
                auth = auth.copy(
                    accessToken = refreshed.accessToken,
                    refreshToken = refreshed.refreshToken,
                    expiresAtMs = System.currentTimeMillis() + refreshed.expiresInSeconds * 1000L,
                )
                saveAuthLocked()
            }
            refreshed.accessToken
        }.getOrNull()
    }

    private fun setBusy(busy: Boolean, message: String) {
        _state.update { it.copy(busy = busy, busyMessage = message, error = null) }
    }

    private fun ensureDeviceIdLocked(): String {
        if (auth.deviceId.isNotBlank()) return auth.deviceId
        val id = "win-${UUID.randomUUID().toString().take(12)}"
        auth = auth.copy(deviceId = id)
        return id
    }

    private fun resolveDesktopName(): String {
        val computer = System.getenv("COMPUTERNAME")
            ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
            ?: "Windows PC"
        return computer.trim().take(30).ifBlank { "Windows PC" }
    }

    private fun loadAuth(): StoredDriveAuth {
        if (!authFile.isFile) return StoredDriveAuth()
        return runCatching {
            json.decodeFromString<StoredDriveAuth>(authFile.readText(StandardCharsets.UTF_8))
        }.getOrDefault(StoredDriveAuth())
    }

    private fun saveAuthLocked() {
        authFile.parentFile?.mkdirs()
        val tmp = File(authFile.parentFile, "${authFile.name}.tmp")
        tmp.writeText(json.encodeToString(auth), StandardCharsets.UTF_8)
        if (authFile.exists()) authFile.delete()
        tmp.renameTo(authFile)
    }
}
