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
import com.music.spotui.desktop.domain.model.TrackSourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class ExternalLibrarySnapshot(
    val personalServerTracks: List<Track> = emptyList(),
    val personalServerSources: List<String> = emptyList(),
    val serviceTracks: List<Track> = emptyList(),
    val serviceSources: List<String> = emptyList(),
    val loading: Boolean = false,
    val lastSyncedMs: Long = 0L,
    val error: String? = null,
)

/**
 * Fetches track libraries from connected personal media servers (Jellyfin, Subsonic, Plex)
 * and external streaming accounts (Yandex Music, Deezer, Tidal, Apple Music) in parallel.
 *
 * Non-direct tracks keep `sourceUri = ""` (or `"plex-part:..."` for Plex) so playback
 * routes through [MultiSourceStreamResolver] instead of treating them as raw HTTP URLs.
 */
class ConnectedLibraryService(
    private val personalServerResolver: PersonalServerStreamResolver,
    private val yandexMusicResolver: YandexMusicStreamResolver,
    private val httpClient: OkHttpClient = defaultClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun syncAll(
        sessions: Map<StreamingServiceId, StoredServiceSession>,
    ): ExternalLibrarySnapshot = coroutineScope {
        val personalJobs = buildList {
            sessions[StreamingServiceId.JELLYFIN]?.let { s ->
                add(async { "Jellyfin" to safeFetch { fetchJellyfinLibrary(s) } })
            }
            sessions[StreamingServiceId.SUBSONIC]?.let { s ->
                add(async { "Subsonic" to safeFetch { fetchSubsonicLibrary(s) } })
            }
            sessions[StreamingServiceId.PLEX]?.let { s ->
                add(async { "Plex" to safeFetch { fetchPlexLibrary(s) } })
            }
        }
        val serviceJobs = buildList {
            sessions[StreamingServiceId.YANDEX_MUSIC]?.let { s ->
                add(async { "Яндекс Музыка" to safeFetch { yandexMusicResolver.fetchLikedTracks(s, limit = 150) } })
            }
            sessions[StreamingServiceId.DEEZER]?.let { s ->
                add(async { "Deezer" to safeFetch { fetchDeezerLibrary(s) } })
            }
            sessions[StreamingServiceId.TIDAL]?.let { s ->
                add(async { "Tidal" to safeFetch { fetchTidalLibrary(s) } })
            }
            sessions[StreamingServiceId.APPLE_MUSIC]?.let { s ->
                add(async { "Apple Music" to safeFetch { fetchAppleMusicLibrary(s) } })
            }
        }

        val personalResults = personalJobs.awaitAll()
        val serviceResults = serviceJobs.awaitAll()

        ExternalLibrarySnapshot(
            personalServerTracks = personalResults.flatMap { it.second },
            personalServerSources = personalResults.filter { it.second.isNotEmpty() }.map { it.first },
            serviceTracks = serviceResults.flatMap { it.second },
            serviceSources = serviceResults.filter { it.second.isNotEmpty() }.map { it.first },
            loading = false,
            lastSyncedMs = System.currentTimeMillis(),
        )
    }

    private suspend fun safeFetch(block: suspend () -> List<Track>): List<Track> = try {
        withTimeoutOrNull(12_000L) { block() }.orEmpty()
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        emptyList()
    }

    private suspend fun fetchJellyfinLibrary(session: StoredServiceSession): List<Track> = withContext(Dispatchers.IO) {
        val base = session.serverUrl.trimEnd('/')
        if (base.isBlank() || session.token.isBlank() || session.userId.isBlank()) return@withContext emptyList()
        val authHeader = """MediaBrowser Client="Spotishit", Device="Desktop", DeviceId="spotishit-win", Version="1.4.0", Token="${session.token}""""
        val url = "$base/Users/${enc(session.userId)}/Items" +
            "?IncludeItemTypes=Audio&Recursive=true&Limit=200&SortBy=DateCreated&SortOrder=Descending&Fields=MediaSources"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", authHeader)
            .header("Accept", "application/json")
            .get()
            .build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            resp.body?.string().orEmpty()
        }
        parseJellyfinLibrary(body, base)
    }

    internal fun parseJellyfinLibrary(rawJson: String, base: String): List<Track> {
        val serverBase = base.trimEnd('/')
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val items = root["Items"] as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            if (obj.str("Type") != "Audio") return@mapNotNull null
            val id = obj.str("Id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = obj.str("Name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = (obj["Artists"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.joinToString(", ")
                .orEmpty()
                .ifBlank { obj.str("AlbumArtist").orEmpty() }
                .ifBlank { "Неизвестный исполнитель" }
            val album = obj.str("Album").orEmpty()
            val year = (obj["ProductionYear"] as? JsonPrimitive)?.intOrNull ?: 0
            val durMs = ((obj["RunTimeTicks"] as? JsonPrimitive)?.longOrNull ?: 0L) / 10_000L
            val container = ((obj["MediaSources"] as? JsonArray)?.firstOrNull() as? JsonObject)
                ?.str("Container")?.substringBefore(',')?.uppercase().orEmpty()
            val lossless = container in LOSSLESS_CODECS
            Track(
                id = "jf:$id",
                title = title,
                artist = artist,
                album = album,
                durationMs = durMs,
                year = year,
                sourceType = TrackSourceType.STREAM,
                sourceUri = "",
                artworkUrl = "$serverBase/Items/${enc(id)}/Images/Primary?maxHeight=300",
                codec = container,
                lossless = lossless,
                providerLabel = "Jellyfin",
            )
        }
    }

    private suspend fun fetchSubsonicLibrary(session: StoredServiceSession): List<Track> = withContext(Dispatchers.IO) {
        val base = session.serverUrl.trimEnd('/')
        val parts = session.token.split(':', limit = 2)
        if (base.isBlank() || session.userId.isBlank() || parts.size != 2) return@withContext emptyList()
        val (token, salt) = parts
        val authParams = "u=${enc(session.userId)}&t=${enc(token)}&s=${enc(salt)}&v=1.16.1&c=spotishit&f=json"

        val starredBody = fetchGet("$base/rest/getStarred2.view?$authParams")
        val starred = if (starredBody != null) parseSubsonicLibrary(starredBody, base, authParams) else emptyList()

        val randomBody = fetchGet("$base/rest/getRandomSongs.view?$authParams&size=150")
        val random = if (randomBody != null) parseSubsonicLibrary(randomBody, base, authParams) else emptyList()

        (starred + random).distinctBy { it.id }
    }

    internal fun parseSubsonicLibrary(rawJson: String, base: String, authParams: String): List<Track> {
        val serverBase = base.trimEnd('/')
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val sub = root["subsonic-response"] as? JsonObject ?: return emptyList()
        if (sub.str("status") != "ok") return emptyList()
        val songs = ((sub["starred2"] as? JsonObject)?.get("song") as? JsonArray)
            ?: ((sub["randomSongs"] as? JsonObject)?.get("song") as? JsonArray)
            ?: ((sub["searchResult3"] as? JsonObject)?.get("song") as? JsonArray)
            ?: return emptyList()

        return songs.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = obj.str("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = obj.str("artist").orEmpty().ifBlank { "Неизвестный исполнитель" }
            val album = obj.str("album").orEmpty()
            val year = (obj["year"] as? JsonPrimitive)?.intOrNull ?: 0
            val durMs = ((obj["duration"] as? JsonPrimitive)?.longOrNull ?: 0L) * 1000L
            val suffix = obj.str("suffix")?.uppercase().orEmpty()
            val bitrate = (obj["bitRate"] as? JsonPrimitive)?.intOrNull ?: 0
            val coverId = obj.str("coverArt")
            Track(
                id = "sub:$id",
                title = title,
                artist = artist,
                album = album,
                durationMs = durMs,
                year = year,
                sourceType = TrackSourceType.STREAM,
                sourceUri = "",
                artworkUrl = coverId?.takeIf { it.isNotBlank() }?.let {
                    "$serverBase/rest/getCoverArt.view?$authParams&id=${enc(it)}&size=300"
                },
                codec = suffix,
                bitrateKbps = bitrate,
                lossless = suffix in LOSSLESS_CODECS,
                providerLabel = "Subsonic",
            )
        }
    }

    private suspend fun fetchPlexLibrary(session: StoredServiceSession): List<Track> = withContext(Dispatchers.IO) {
        val endpoint = personalServerResolver.resolvePlexServerEndpoint(session) ?: return@withContext emptyList()
        val base = endpoint.baseUrl.trimEnd('/')
        val token = endpoint.accessToken
        val sectionsBody = fetchGet("$base/library/sections?X-Plex-Token=${enc(token)}") ?: return@withContext emptyList()
        val sectionsRoot = runCatching { json.parseToJsonElement(sectionsBody).jsonObject }.getOrNull()
            ?: return@withContext emptyList()
        val dirs = (sectionsRoot["MediaContainer"] as? JsonObject)?.get("Directory") as? JsonArray
            ?: return@withContext emptyList()
        val musicSectionKey = dirs.mapNotNull { it as? JsonObject }
            .firstOrNull { it.str("type").equals("artist", ignoreCase = true) }
            ?.str("key")
            ?.takeIf { it.isNotBlank() }
            ?: return@withContext emptyList()

        val allBody = fetchGet(
            "$base/library/sections/${enc(musicSectionKey)}/all?type=10&X-Plex-Container-Start=0&X-Plex-Container-Size=200&X-Plex-Token=${enc(token)}",
        ) ?: return@withContext emptyList()
        parsePlexLibrary(allBody, base, token)
    }

    internal fun parsePlexLibrary(rawJson: String, base: String, token: String): List<Track> {
        val serverBase = base.trimEnd('/')
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val metas = (root["MediaContainer"] as? JsonObject)?.get("Metadata") as? JsonArray ?: return emptyList()
        return metas.mapNotNull { el ->
            val meta = el as? JsonObject ?: return@mapNotNull null
            val ratingKey = meta.str("ratingKey")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = meta.str("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = meta.str("originalTitle")?.ifBlank { null }
                ?: meta.str("grandparentTitle").orEmpty().ifBlank { "Неизвестный исполнитель" }
            val album = meta.str("parentTitle").orEmpty()
            val year = (meta["year"] as? JsonPrimitive)?.intOrNull ?: 0
            val durMs = (meta["duration"] as? JsonPrimitive)?.longOrNull ?: 0L
            val media = (meta["Media"] as? JsonArray)?.firstOrNull() as? JsonObject
            val partKey = ((media?.get("Part") as? JsonArray)?.firstOrNull() as? JsonObject)?.str("key")
                ?.takeIf { it.startsWith("/") }
                ?: return@mapNotNull null
            val codec = media?.str("audioCodec")?.uppercase().orEmpty()
            val bitrate = (media?.get("bitrate") as? JsonPrimitive)?.intOrNull ?: 0
            val thumb = meta.str("thumb")?.takeIf { it.startsWith("/") }
            Track(
                id = "plex:$ratingKey",
                title = title,
                artist = artist,
                album = album,
                durationMs = durMs,
                year = year,
                sourceType = TrackSourceType.STREAM,
                sourceUri = "plex-part:$partKey",
                artworkUrl = thumb?.let { "$serverBase$it?X-Plex-Token=${enc(token)}" },
                codec = codec,
                bitrateKbps = bitrate,
                lossless = codec in LOSSLESS_CODECS,
                providerLabel = "Plex",
            )
        }
    }

    private suspend fun fetchDeezerLibrary(session: StoredServiceSession): List<Track> = withContext(Dispatchers.IO) {
        val cookie = session.cookieHeader.ifBlank { session.token }
        val arl = Regex("""arl=([^;\s]+)""").find(cookie)?.groupValues?.get(1) ?: cookie.trim()
        if (arl.length < 20) return@withContext emptyList()

        val userDataReq = Request.Builder()
            .url("https://www.deezer.com/ajax/gw-light.php?method=deezer.getUserData&input=3&api_version=1.0&api_token=")
            .header("Cookie", "arl=$arl")
            .header("Accept", "application/json")
            .get()
            .build()
        val uid = httpClient.newCall(userDataReq).execute().use { resp ->
            if (!resp.isSuccessful) return@use ""
            val root = runCatching { json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject }.getOrNull()
            val userObj = (root?.get("results") as? JsonObject)?.get("USER") as? JsonObject
            userObj?.str("USER_ID").orEmpty()
        }
        if (uid.isBlank() || uid == "0") return@withContext emptyList()
        val tracksBody = fetchGet("https://api.deezer.com/user/${enc(uid)}/tracks?limit=150")
            ?: return@withContext emptyList()
        parseDeezerLibrary(tracksBody)
    }

    internal fun parseDeezerLibrary(rawJson: String): List<Track> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = obj.str("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = (obj["artist"] as? JsonObject)?.str("name").orEmpty().ifBlank { "Неизвестный исполнитель" }
            val albumObj = obj["album"] as? JsonObject
            val album = albumObj?.str("title").orEmpty()
            val cover = albumObj?.str("cover_medium") ?: albumObj?.str("cover_big")
            val durMs = ((obj["duration"] as? JsonPrimitive)?.longOrNull ?: 0L) * 1000L
            Track(
                id = "dz:$id",
                title = title,
                artist = artist,
                album = album,
                durationMs = durMs,
                sourceType = TrackSourceType.STREAM,
                sourceUri = "",
                artworkUrl = cover,
                isrc = obj.str("isrc"),
                providerLabel = "Deezer",
            )
        }
    }

    private suspend fun fetchTidalLibrary(session: StoredServiceSession): List<Track> = withContext(Dispatchers.IO) {
        val token = session.token.trim()
        if (token.isBlank()) return@withContext emptyList()
        val uid = session.userId.ifBlank {
            val req = Request.Builder()
                .url("https://api.tidal.com/v1/sessions")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val root = runCatching { json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject }.getOrNull()
                root?.str("userId").orEmpty()
            }
        }
        if (uid.isBlank()) return@withContext emptyList()
        val req = Request.Builder()
            .url("https://api.tidal.com/v1/users/${enc(uid)}/favorites/tracks?limit=150&countryCode=US")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .get()
            .build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            resp.body?.string().orEmpty()
        }
        parseTidalLibrary(body)
    }

    internal fun parseTidalLibrary(rawJson: String): List<Track> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val items = root["items"] as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val wrapper = el as? JsonObject ?: return@mapNotNull null
            val item = (wrapper["item"] as? JsonObject) ?: wrapper
            val id = item.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = item.str("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = (item["artist"] as? JsonObject)?.str("name")
                ?: (item["artists"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("name") }?.joinToString(", ")
                ?: "Неизвестный исполнитель"
            val albumObj = item["album"] as? JsonObject
            val album = albumObj?.str("title").orEmpty()
            val coverId = albumObj?.str("cover")?.replace('-', '/')
            val durMs = ((item["duration"] as? JsonPrimitive)?.longOrNull ?: 0L) * 1000L
            Track(
                id = "tidal:$id",
                title = title,
                artist = artist,
                album = album,
                durationMs = durMs,
                sourceType = TrackSourceType.STREAM,
                sourceUri = "",
                artworkUrl = coverId?.takeIf { it.isNotBlank() }?.let { "https://resources.tidal.com/images/$it/320x320.jpg" },
                isrc = item.str("isrc"),
                providerLabel = "Tidal",
            )
        }
    }

    private suspend fun fetchAppleMusicLibrary(session: StoredServiceSession): List<Track> = withContext(Dispatchers.IO) {
        val raw = session.cookieHeader.ifBlank { session.token }
        val mut = Regex("""media-user-token=([^;\s]+)""").find(raw)?.groupValues?.get(1) ?: raw.trim()
        if (mut.length < 10) return@withContext emptyList()
        val req = Request.Builder()
            .url("https://amp-api.music.apple.com/v1/me/library/songs?limit=100")
            .header("Music-User-Token", mut)
            .header("Accept", "application/json")
            .get()
            .build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            resp.body?.string().orEmpty()
        }
        parseAppleMusicLibrary(body)
    }

    internal fun parseAppleMusicLibrary(rawJson: String): List<Track> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val attrs = obj["attributes"] as? JsonObject ?: return@mapNotNull null
            val title = attrs.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = attrs.str("artistName").orEmpty().ifBlank { "Неизвестный исполнитель" }
            val album = attrs.str("albumName").orEmpty()
            val durMs = (attrs["durationInMillis"] as? JsonPrimitive)?.longOrNull ?: 0L
            val artUrl = (attrs["artwork"] as? JsonObject)?.str("url")
                ?.replace("{w}", "300")
                ?.replace("{h}", "300")
            Track(
                id = "am:$id",
                title = title,
                artist = artist,
                album = album,
                durationMs = durMs,
                sourceType = TrackSourceType.STREAM,
                sourceUri = "",
                artworkUrl = artUrl,
                providerLabel = "Apple Music",
            )
        }
    }

    private fun fetchGet(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "SpotishitDesktop/1.4")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    companion object {
        private val LOSSLESS_CODECS = setOf("FLAC", "ALAC", "WAV", "AIFF", "APE", "WV", "DSD")
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
