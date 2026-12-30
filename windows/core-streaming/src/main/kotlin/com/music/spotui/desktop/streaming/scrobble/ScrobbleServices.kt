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

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Serializable
data class PendingListen(
    val id: String,
    val track: ScrobbleTrack,
    val services: List<String>,
    val attempts: Int = 0,
    val nextAttemptAtMs: Long = 0L,
)

sealed class SendResult {
    data class Done(val accepted: List<String>, val refused: List<String> = emptyList()) : SendResult()
    data class Retry(val reason: String, val waitMs: Long = 0L) : SendResult()
    data class SignedOut(val reason: String) : SendResult()
}

interface ScrobbleService {
    val id: String
    val name: String
    val batchLimit: Int
    fun nowPlaying(track: ScrobbleTrack): SendResult
    fun submit(listens: List<PendingListen>): SendResult
}

internal object ScrobbleHttp {
    val json = Json { ignoreUnknownKeys = true }
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(18, TimeUnit.SECONDS)
            .build()
    }
    const val USER_AGENT = "Spotishit-Desktop/1.0 (AGPL-3.0)"
}

/**
 * Last.fm Web Service API v2.0 client using desktop token authorization + MD5 signing.
 */
class LastFmService(
    private val apiKey: () -> String,
    private val secret: () -> String,
    private val sessionKey: () -> String,
    private val http: OkHttpClient = ScrobbleHttp.client,
    private val endpoint: String = ENDPOINT,
) : ScrobbleService {
    override val id = LASTFM
    override val name = "Last.fm"
    override val batchLimit = 50

    sealed class SessionAnswer {
        data class Session(val user: String, val key: String) : SessionAnswer()
        data object NotYet : SessionAnswer()
        data class Failed(val reason: String) : SessionAnswer()
    }

    fun requestToken(customApiKey: String = apiKey(), customSecret: String = secret()): String? {
        if (customApiKey.isBlank() || customSecret.isBlank()) return null
        val params = signed(mapOf("method" to "auth.getToken", "api_key" to customApiKey), customSecret)
        val obj = runCatching { raw(params, post = false) }.getOrNull() ?: return null
        if (obj.containsKey("error")) return null
        return obj["token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    fun authorizeUrl(token: String, customApiKey: String = apiKey()): String =
        "https://www.last.fm/api/auth/?api_key=${URLEncoder.encode(customApiKey, "UTF-8")}&token=${URLEncoder.encode(token, "UTF-8")}"

    fun requestSession(
        token: String,
        customApiKey: String = apiKey(),
        customSecret: String = secret(),
    ): SessionAnswer {
        val obj = try {
            raw(signed(mapOf("method" to "auth.getSession", "api_key" to customApiKey, "token" to token), customSecret), post = false)
        } catch (_: IOException) {
            return SessionAnswer.NotYet
        }
        val session = obj["session"] as? JsonObject
        if (session != null) {
            val key = session["key"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val user = session["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (key.isNotBlank()) return SessionAnswer.Session(user, key)
        }
        return when (obj["error"]?.jsonPrimitive?.intOrNull ?: 0) {
            14 -> SessionAnswer.NotYet
            0 -> SessionAnswer.Failed("Не удалось прочитать ответ Last.fm")
            else -> SessionAnswer.Failed(obj["message"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Last.fm отклонил вход" })
        }
    }

    override fun nowPlaying(track: ScrobbleTrack): SendResult {
        val key = apiKey()
        val sk = sessionKey()
        if (key.isBlank() || sk.isBlank()) return SendResult.SignedOut("Не подключён к Last.fm")
        val params = linkedMapOf(
            "method" to "track.updateNowPlaying",
            "api_key" to key,
            "sk" to sk,
            "artist" to track.artist,
            "track" to track.title,
        )
        if (track.album.isNotBlank()) params["album"] = track.album
        if (track.durationMs > 0L) params["duration"] = (track.durationMs / 1000L).toString()
        return send(params, emptyList()) { SendResult.Done(emptyList()) }
    }

    override fun submit(listens: List<PendingListen>): SendResult {
        if (listens.isEmpty()) return SendResult.Done(emptyList())
        val key = apiKey()
        val sk = sessionKey()
        if (key.isBlank() || sk.isBlank()) return SendResult.SignedOut("Не подключён к Last.fm")
        val params = linkedMapOf("method" to "track.scrobble", "api_key" to key, "sk" to sk)
        listens.forEachIndexed { i, listen ->
            val t = listen.track
            params["artist[$i]"] = t.artist
            params["track[$i]"] = t.title
            params["timestamp[$i]"] = t.startedAt.toString()
            if (t.album.isNotBlank()) params["album[$i]"] = t.album
            if (t.durationMs > 0L) params["duration[$i]"] = (t.durationMs / 1000L).toString()
        }
        return send(params, listens.map { it.id }) { obj -> scrobbleOutcome(obj, listens) }
    }

    private fun send(params: Map<String, String>, ids: List<String>, onSuccess: (JsonObject) -> SendResult): SendResult {
        val sec = secret()
        if (sec.isBlank() || params["sk"].isNullOrBlank()) return SendResult.SignedOut("Не подключён к Last.fm")
        val obj = try {
            raw(signed(params, sec), post = true)
        } catch (_: IOException) {
            return SendResult.Retry("Нет связи с Last.fm")
        }
        if (!obj.containsKey("error")) return onSuccess(obj)
        val code = obj["error"]?.jsonPrimitive?.intOrNull ?: 0
        val reason = obj["message"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Last.fm error $code" }
        return when (code) {
            4, 9, 14, 15 -> SendResult.SignedOut(reason)
            8, 11, 16 -> SendResult.Retry(reason, 5 * MINUTE)
            29 -> SendResult.Retry(reason, 30 * MINUTE)
            10, 13, 26 -> SendResult.Retry(reason, 6 * 60 * MINUTE)
            6, 7 -> SendResult.Done(emptyList(), refused = ids)
            else -> SendResult.Retry(reason)
        }
    }

    private fun scrobbleOutcome(obj: JsonObject, listens: List<PendingListen>): SendResult {
        val scrobbleEl = (obj["scrobbles"] as? JsonObject)?.get("scrobble")
        val items = when (scrobbleEl) {
            is JsonArray -> scrobbleEl
            is JsonObject -> JsonArray(listOf(scrobbleEl))
            else -> null
        } ?: return SendResult.Done(listens.map { it.id })

        if (items.size != listens.size) return SendResult.Done(listens.map { it.id })
        val accepted = mutableListOf<String>()
        val refused = mutableListOf<String>()
        var dailyLimit = false
        for (i in listens.indices) {
            val code = (items[i] as? JsonObject)
                ?.get("ignoredMessage")?.let { it as? JsonObject }
                ?.get("code")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
            when (code) {
                0 -> accepted += listens[i].id
                5 -> dailyLimit = true
                else -> refused += listens[i].id
            }
        }
        if (dailyLimit && accepted.isEmpty() && refused.isEmpty()) {
            return SendResult.Retry("Достигнут дневной лимит Last.fm", 6 * 60 * MINUTE)
        }
        return SendResult.Done(accepted, refused)
    }

    private fun signed(params: Map<String, String>, secretValue: String): Map<String, String> {
        val out = LinkedHashMap(params)
        out["api_sig"] = signature(params, secretValue)
        out["format"] = "json"
        return out
    }

    private fun raw(params: Map<String, String>, post: Boolean): JsonObject {
        val request = if (post) {
            val form = FormBody.Builder().apply { params.forEach { (k, v) -> add(k, v) } }.build()
            Request.Builder().url(endpoint).post(form)
        } else {
            val qs = params.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
            Request.Builder().url("$endpoint?$qs").get()
        }.header("User-Agent", ScrobbleHttp.USER_AGENT).build()

        http.newCall(request).execute().use { resp ->
            val text = resp.body.string()
            if (resp.code >= 500) throw IOException("HTTP ${resp.code}")
            return runCatching { ScrobbleHttp.json.parseToJsonElement(text).jsonObject }.getOrElse {
                if (resp.isSuccessful) JsonObject(emptyMap()) else throw IOException("HTTP ${resp.code}")
            }
        }
    }

    companion object {
        const val LASTFM = "lastfm"
        const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"
        private const val MINUTE = 60_000L

        fun signature(params: Map<String, String>, secret: String): String {
            val text = buildString {
                params.toSortedMap().forEach { (k, v) ->
                    if (k != "format" && k != "callback") append(k).append(v)
                }
                append(secret)
            }
            return MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * ListenBrainz API client using user token authorization.
 */
class ListenBrainzService(
    private val token: () -> String,
    private val http: OkHttpClient = ScrobbleHttp.client,
    private val root: String = ROOT,
) : ScrobbleService {
    override val id = LISTENBRAINZ
    override val name = "ListenBrainz"
    override val batchLimit = 50

    sealed class TokenAnswer {
        data class Valid(val user: String) : TokenAnswer()
        data class Invalid(val reason: String) : TokenAnswer()
        data class Unreachable(val reason: String) : TokenAnswer()
    }

    fun validate(candidate: String): TokenAnswer {
        val req = Request.Builder()
            .url("$root/1/validate-token")
            .header("Authorization", "Token ${candidate.trim()}")
            .header("User-Agent", ScrobbleHttp.USER_AGENT)
            .get()
            .build()
        return try {
            http.newCall(req).execute().use { resp ->
                val obj = runCatching { ScrobbleHttp.json.parseToJsonElement(resp.body.string()).jsonObject }
                    .getOrDefault(JsonObject(emptyMap()))
                val valid = obj["valid"]?.jsonPrimitive?.booleanOrNull == true
                when {
                    resp.isSuccessful && valid -> TokenAnswer.Valid(obj["user_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    resp.isSuccessful || resp.code == 400 || resp.code == 401 ->
                        TokenAnswer.Invalid(obj["message"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "ListenBrainz отклонил токен" })
                    else -> TokenAnswer.Unreachable("ListenBrainz ответил HTTP ${resp.code}")
                }
            }
        } catch (_: IOException) {
            TokenAnswer.Unreachable("Не удалось подключиться к ListenBrainz")
        }
    }

    override fun nowPlaying(track: ScrobbleTrack): SendResult {
        val body = buildJsonObject {
            put("listen_type", "playing_now")
            put("payload", buildJsonArray {
                add(buildJsonObject { put("track_metadata", trackMetadata(track)) })
            })
        }
        return post(body, emptyList())
    }

    override fun submit(listens: List<PendingListen>): SendResult {
        if (listens.isEmpty()) return SendResult.Done(emptyList())
        val body = buildJsonObject {
            put("listen_type", "import")
            put("payload", buildJsonArray {
                listens.forEach { listen ->
                    add(buildJsonObject {
                        put("listened_at", listen.track.startedAt)
                        put("track_metadata", trackMetadata(listen.track))
                    })
                }
            })
        }
        return post(body, listens.map { it.id })
    }

    private fun trackMetadata(track: ScrobbleTrack): JsonObject = buildJsonObject {
        put("artist_name", track.artist)
        put("track_name", track.title)
        if (track.album.isNotBlank()) put("release_name", track.album)
        putJsonObject("additional_info") {
            put("media_player", "Spotishit Desktop")
            if (track.durationMs > 0L) put("duration_ms", track.durationMs)
            if (track.spotifyId.isNotBlank()) {
                put("spotify_id", "https://open.spotify.com/track/${track.spotifyId}")
            }
        }
    }

    private fun post(body: JsonObject, ids: List<String>): SendResult {
        val value = token()
        if (value.isBlank()) return SendResult.SignedOut("Нет токена ListenBrainz")
        val req = Request.Builder()
            .url("$root/1/submit-listens")
            .header("Authorization", "Token $value")
            .header("User-Agent", ScrobbleHttp.USER_AGENT)
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return try {
            http.newCall(req).execute().use { resp ->
                when {
                    resp.isSuccessful -> SendResult.Done(ids)
                    resp.code == 401 -> SendResult.SignedOut("Неверный токен ListenBrainz")
                    resp.code == 429 -> SendResult.Retry("Лимит запросов ListenBrainz", 5 * 60_000L)
                    resp.code in 400..499 -> SendResult.Done(emptyList(), refused = ids)
                    else -> SendResult.Retry("ListenBrainz HTTP ${resp.code}")
                }
            }
        } catch (_: IOException) {
            SendResult.Retry("Нет связи с ListenBrainz")
        }
    }

    companion object {
        const val LISTENBRAINZ = "listenbrainz"
        const val ROOT = "https://api.listenbrainz.org"
    }
}
