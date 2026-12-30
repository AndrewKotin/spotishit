/*
 * Spotishit - an open music player framework.
 * Copyright (C) 2026 Spotishit contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spotishit and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spotishit is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 *
 * Provider request shapes, syllable merging, and cleanup rules follow
 * Spotishit Android's LyricsMoreSources.java and LyricsApi.kt.
 */

package com.music.spotui.desktop.lyrics.providers

import com.music.spotui.desktop.domain.model.LyricLine
import com.music.spotui.desktop.domain.model.LyricSyllable
import com.music.spotui.desktop.domain.model.LyricWord
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.LyricsSyncType
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.lyrics.parser.LyricsParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToLong

data class RawSyllable(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

/**
 * Multi-source word-synced & line-synced lyrics fetcher for Spotishit Desktop:
 * - **LyricsPlus** (volunteer mirrors aggregating syllable/word timings + duets)
 * - **BetterLyrics** (cached Apple Music TTML word-synced sheets)
 * - **PaxSenix** (iTunes search -> Apple Music TTML with duets & backing vocals)
 * - **NetEase Cloud Music** (YRC word/syllable timings + optional translations)
 * - **LRCLIB** (parallel exact GET + fuzzy search)
 */
class WordSyncedLyricsProviders(
    private val httpClient: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var lastLyricsPlusMirror: String? = null

    fun fetchLyricsPlus(track: Track): LyricsDocument? {
        if (track.title.isBlank() || track.artist.isBlank() || track.artist == "Unknown Artist") return null
        val params = buildString {
            append("/v2/lyrics/get?title=").append(enc(track.title))
            append("&artist=").append(enc(primaryArtist(track.artist)))
            if (track.durationMs > 0L) append("&duration=").append((track.durationMs / 1000.0).roundToLong())
            if (track.album.isNotBlank()) append("&album=").append(enc(track.album))
            if (!track.isrc.isNullOrBlank()) append("&isrc=").append(enc(track.isrc!!))
        }
        val orderedMirrors = buildList {
            lastLyricsPlusMirror?.let { add(it) }
            for (m in LYRICS_PLUS_MIRRORS) {
                if (m !in this) add(m)
            }
        }
        var tried = 0
        for (mirror in orderedMirrors) {
            if (tried >= 2) break
            tried++
            val body = httpGet(mirror + params) ?: continue
            val parsed = parseLyricsPlus(body, track)
            if (parsed != null) {
                lastLyricsPlusMirror = mirror
                return parsed
            }
        }
        return null
    }

    fun fetchBetterLyrics(track: Track): LyricsDocument? {
        if (track.title.isBlank() || track.artist.isBlank() || track.durationMs <= 0L) return null
        val url = "https://lyrics-api.boidu.dev/getLyrics".toHttpUrl().newBuilder()
            .addQueryParameter("s", track.title)
            .addQueryParameter("a", primaryArtist(track.artist))
            .addQueryParameter("d", (track.durationMs / 1000.0).roundToLong().toString())
            .apply {
                if (track.album.isNotBlank()) addQueryParameter("al", track.album)
            }
            .build()
            .toString()
        val body = httpGet(url) ?: return null
        return parseBetterLyrics(body, track)
    }

    fun fetchPaxSenix(track: Track): LyricsDocument? {
        if (track.title.isBlank() || track.artist.isBlank() || track.durationMs <= 0L) return null
        val term = "${stripBrackets(track.title)} ${stripBrackets(primaryArtist(track.artist))}".trim()
        val searchUrl = "https://itunes.apple.com/search?entity=song&limit=8&country=us&term=${enc(term)}"
        val searchBody = httpGet(searchUrl) ?: return null
        val appleId = matchAppleSongId(searchBody, track) ?: return null
        val lyricsBody = httpGet("https://lyrics.paxsenix.org/apple-music/lyrics?id=$appleId") ?: return null
        return parsePaxSenix(lyricsBody, track)
    }

    fun fetchNetEase(track: Track): LyricsDocument? {
        if (track.title.isBlank() || track.artist.isBlank() || track.durationMs <= 0L) return null
        val term = "${stripBrackets(track.title)} ${stripBrackets(primaryArtist(track.artist))}".trim()
        val searchBody = httpGet("https://music.163.com/api/search/get?type=1&limit=8&s=${enc(term)}") ?: return null
        val songId = matchNetEaseSongId(searchBody, track) ?: return null
        val lyricBody = httpGet("https://music.163.com/api/song/lyric?id=$songId&lv=1&tv=-1&yv=1&ytv=-1") ?: return null
        return parseNetEaseResponse(lyricBody, track)
    }

    suspend fun fetchLrclib(track: Track): LyricsDocument? {
        if (track.title.isBlank() || track.artist.isBlank() || track.artist == "Unknown Artist") return null
        val cleanedTitle = cleanTitle(track.title)
        val primary = primaryArtist(track.artist)
        val durationSec = (track.durationMs / 1000L).coerceAtLeast(0L)

        return coroutineScope {
            val exactJob = async(Dispatchers.IO) {
                val url = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                    .addQueryParameter("track_name", cleanedTitle)
                    .addQueryParameter("artist_name", primary)
                    .apply {
                        if (track.album.isNotBlank()) addQueryParameter("album_name", track.album)
                        if (durationSec > 0L) addQueryParameter("duration", durationSec.toString())
                    }
                    .build()
                    .toString()
                val body = httpGet(url) ?: return@async null
                runCatching {
                    val dto = json.decodeFromString<LrcLibDto>(body)
                    val raw = dto.syncedLyrics?.takeIf { it.isNotBlank() }
                        ?: dto.plainLyrics?.takeIf { it.isNotBlank() }
                        ?: return@async null
                    LyricsParser.parse(raw, track.id, "LRCLIB")
                }.getOrNull()
            }

            val fuzzyJob = async(Dispatchers.IO) {
                val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                    .addQueryParameter("track_name", cleanedTitle)
                    .addQueryParameter("artist_name", primary)
                    .build()
                    .toString()
                val body = httpGet(url) ?: return@async null
                pickBestLrcLibSearch(body, track)
            }

            val exact = exactJob.await()
            if (exact != null && exact.syncType != LyricsSyncType.PLAIN) return@coroutineScope exact
            val fuzzy = fuzzyJob.await()
            if (fuzzy != null && fuzzy.syncType != LyricsSyncType.PLAIN) return@coroutineScope fuzzy
            exact ?: fuzzy
        }
    }

    private fun pickBestLrcLibSearch(body: String, track: Track): LyricsDocument? {
        return runCatching {
            val items = json.decodeFromString<List<LrcLibDto>>(body)
            val durSec = if (track.durationMs > 0L) track.durationMs / 1000.0 else 0.0
            var best: LrcLibDto? = null
            var bestScore = Double.MAX_VALUE
            for (item in items) {
                val hasSynced = !item.syncedLyrics.isNullOrBlank()
                val hasPlain = !item.plainLyrics.isNullOrBlank()
                if (!hasSynced && !hasPlain) continue
                val diff = if (durSec > 0.0 && item.duration != null && item.duration > 0.0) {
                    abs(item.duration - durSec)
                } else 0.0
                val score = diff + (if (hasSynced) 0.0 else 100_000.0)
                if (score < bestScore) {
                    bestScore = score
                    best = item
                }
            }
            val raw = best?.syncedLyrics?.takeIf { it.isNotBlank() }
                ?: best?.plainLyrics?.takeIf { it.isNotBlank() }
                ?: return@runCatching null
            LyricsParser.parse(raw, track.id, "LRCLIB")
        }.getOrNull()
    }

    internal fun parseLyricsPlus(jsonBody: String, track: Track): LyricsDocument? {
        return runCatching {
            val root = json.parseToJsonElement(jsonBody).jsonObject
            val rows = root["lyrics"]?.jsonArray ?: return null
            if (rows.isEmpty()) return null

            val metadata = root["metadata"] as? JsonObject
            if (metadata != null) {
                val mTitle = metadata["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val mArtist = metadata["artist"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (mTitle.isNotEmpty() && !sameTitle(stripVersion(mTitle), stripVersion(track.title))) return null
                if (mArtist.isNotEmpty() && !sameArtist(mArtist, track.artist)) return null
            }

            val agents = metadata?.get("agents") as? JsonObject
            var leadSinger: String? = null
            val lines = mutableListOf<LyricLine>()
            var hasWordSync = false

            for (el in rows) {
                val row = el as? JsonObject ?: continue
                val timeVal = row["time"]?.jsonPrimitive?.longOrNull ?: continue
                val durationVal = (row["duration"]?.jsonPrimitive?.longOrNull ?: 0L).coerceAtLeast(0L)

                val rawSyllables = mutableListOf<RawSyllable>()
                val syllabusArr = row["syllabus"] as? JsonArray
                if (syllabusArr != null) {
                    for (sylEl in syllabusArr) {
                        val sylObj = sylEl as? JsonObject ?: continue
                        val sTime = sylObj["time"]?.jsonPrimitive?.longOrNull ?: continue
                        val sDur = (sylObj["duration"]?.jsonPrimitive?.longOrNull ?: 0L).coerceAtLeast(0L)
                        val sText = sylObj["text"]?.jsonPrimitive?.contentOrNull ?: continue
                        rawSyllables += RawSyllable(text = sText, startMs = sTime, endMs = maxOf(sTime, sTime + sDur))
                    }
                }

                val words = mergeSyllablesIntoWords(rawSyllables)
                val lineText = if (words.isNotEmpty()) {
                    hasWordSync = true
                    words.joinToString(" ") { it.text }
                } else {
                    row["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                }
                if (lineText.isEmpty()) continue

                val startMs = if (words.isNotEmpty()) minOf(timeVal, words.first().startMs) else timeVal
                val endMs = if (words.isNotEmpty()) maxOf(timeVal + durationVal, words.last().endMs) else (timeVal + durationVal)

                val singer = (row["element"] as? JsonObject)?.get("singer")?.jsonPrimitive?.contentOrNull
                var alignEnd = false
                if (!singer.isNullOrBlank() && isPersonAgent(agents, singer)) {
                    if (leadSinger == null) leadSinger = singer
                    alignEnd = singer != leadSinger
                }

                lines += LyricLine(
                    timeMs = startMs,
                    text = lineText,
                    words = words,
                    sungUntilMs = endMs.coerceAtLeast(startMs + 80L),
                    alignEnd = alignEnd,
                )
            }

            if (lines.isEmpty()) return null
            val sorted = lines.sortedBy { it.timeMs }
            val origin = metadata?.get("source")?.jsonPrimitive?.contentOrNull.orEmpty()
            val label = if (origin.isNotBlank()) "LyricsPlus · $origin" else "LyricsPlus"

            LyricsDocument(
                trackId = track.id,
                sourceLabel = label,
                syncType = if (hasWordSync) LyricsSyncType.SYLLABLE else LyricsSyncType.LINE,
                lines = sorted,
            )
        }.getOrNull()
    }

    internal fun parseBetterLyrics(jsonBody: String, track: Track): LyricsDocument? {
        return runCatching {
            val root = json.parseToJsonElement(jsonBody).jsonObject
            val ttml = root["ttml"]?.jsonPrimitive?.contentOrNull?.takeIf { it.contains("<tt", ignoreCase = true) }
                ?: return null
            LyricsParser.parseTtml(ttml, track.id, "BetterLyrics")
        }.getOrNull()
    }

    internal fun parsePaxSenix(jsonBody: String, track: Track): LyricsDocument? {
        return runCatching {
            val root = json.parseToJsonElement(jsonBody).jsonObject
            val ttml = root["ttmlContent"]?.jsonPrimitive?.contentOrNull?.takeIf { it.contains("<tt", ignoreCase = true) }
                ?: return null
            val metaDur = (root["metadata"] as? JsonObject)?.get("duration")?.jsonPrimitive?.longOrNull ?: 0L
            if (metaDur > 0L && track.durationMs > 0L && !sameLength(metaDur, track.durationMs)) return null
            LyricsParser.parseTtml(ttml, track.id, "PaxSenix · Apple Music")
        }.getOrNull()
    }

    internal fun parseNetEaseResponse(jsonBody: String, track: Track): LyricsDocument? {
        return runCatching {
            val root = json.parseToJsonElement(jsonBody).jsonObject
            if (boolField(root, "nolyric") || boolField(root, "uncollected") || boolField(root, "pureMusic")) {
                return null
            }
            val yrcRaw = nestedLyric(root, "yrc")
            val lrcRaw = nestedLyric(root, "lrc")
            val tlyricRaw = nestedLyric(root, "ytlrc").ifBlank { nestedLyric(root, "tlyric") }

            val yrcDoc = if (yrcRaw.isNotBlank()) parseNetEaseYrc(yrcRaw, tlyricRaw, track) else null
            if (yrcDoc != null) return yrcDoc

            if (lrcRaw.isBlank()) return null
            val fallback = LyricsParser.parseLrc(lrcRaw, track.id, "NetEase")
            val cleaned = stripCreditLines(fallback.lines, track.title)
            if (cleaned.isEmpty()) return null
            val translations = parseTranslationLrc(tlyricRaw)
            val merged = attachTranslations(cleaned, translations)
            fallback.copy(lines = merged)
        }.getOrNull()
    }

    internal fun parseNetEaseYrc(yrc: String, tlyric: String, track: Track): LyricsDocument? {
        val rawLines = mutableListOf<LyricLine>()
        var hasWords = false

        for (raw in yrc.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("{")) continue
            val m = YRC_LINE_REGEX.matchEntire(line) ?: continue
            val lineStart = m.groupValues[1].toLongOrNull() ?: continue
            val lineDur = (m.groupValues[2].toLongOrNull() ?: 0L).coerceAtLeast(0L)
            val body = m.groupValues[3]

            val syllables = mutableListOf<RawSyllable>()
            for (wm in YRC_WORD_REGEX.findAll(body)) {
                val piece = wm.groupValues[3]
                if (piece.isEmpty()) continue
                val start = wm.groupValues[1].toLongOrNull() ?: continue
                val dur = (wm.groupValues[2].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                syllables += RawSyllable(text = piece, startMs = start, endMs = maxOf(start, start + dur))
            }

            val words = mergeSyllablesIntoWords(syllables)
            if (words.isEmpty()) continue
            hasWords = true
            rawLines += LyricLine(
                timeMs = minOf(lineStart, words.first().startMs),
                text = words.joinToString(" ") { it.text },
                words = words,
                sungUntilMs = maxOf(lineStart + lineDur, words.last().endMs),
            )
        }

        val cleaned = stripCreditLines(rawLines.sortedBy { it.timeMs }, track.title)
        if (cleaned.isEmpty()) return null
        val withTrans = attachTranslations(cleaned, parseTranslationLrc(tlyric))

        return LyricsDocument(
            trackId = track.id,
            sourceLabel = "NetEase",
            syncType = if (hasWords) LyricsSyncType.SYLLABLE else LyricsSyncType.LINE,
            lines = withTrans,
        )
    }

    private fun matchAppleSongId(searchBody: String, track: Track): Long? {
        return runCatching {
            val results = json.parseToJsonElement(searchBody).jsonObject["results"]?.jsonArray ?: return null
            var bestId: Long? = null
            var bestGap = Long.MAX_VALUE
            for (el in results) {
                val obj = el as? JsonObject ?: continue
                val kind = obj["kind"]?.jsonPrimitive?.contentOrNull ?: "song"
                if (kind != "song") continue
                val len = obj["trackTimeMillis"]?.jsonPrimitive?.longOrNull ?: 0L
                val name = obj["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val artist = obj["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty().replace(" & ", ", ")
                if (!sameLength(len, track.durationMs) || !sameTitle(stripVersion(name), stripVersion(track.title)) || !sameArtist(artist, track.artist)) {
                    continue
                }
                val gap = abs(len - track.durationMs)
                if (gap < bestGap) {
                    bestGap = gap
                    bestId = obj["trackId"]?.jsonPrimitive?.longOrNull
                }
            }
            bestId
        }.getOrNull()
    }

    private fun matchNetEaseSongId(searchBody: String, track: Track): Long? {
        return runCatching {
            val songs = json.parseToJsonElement(searchBody).jsonObject["result"]
                ?.jsonObject?.get("songs")?.jsonArray ?: return null
            var bestId: Long? = null
            var bestGap = Long.MAX_VALUE
            for (el in songs) {
                val obj = el as? JsonObject ?: continue
                val len = obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L
                val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val artistsArr = obj["artists"] as? JsonArray
                val artistNames = artistsArr?.mapNotNull {
                    (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
                }?.joinToString(", ").orEmpty()
                if (!sameLength(len, track.durationMs) || !sameTitle(stripVersion(name), stripVersion(track.title)) || !sameArtist(artistNames, track.artist)) {
                    continue
                }
                val gap = abs(len - track.durationMs)
                if (gap < bestGap) {
                    bestGap = gap
                    bestId = obj["id"]?.jsonPrimitive?.longOrNull
                }
            }
            bestId
        }.getOrNull()
    }

    private fun parseTranslationLrc(raw: String): Map<Long, String> {
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<Long, String>()
        for (line in raw.lines()) {
            val m = TRANS_LRC_REGEX.matchEntire(line.trim()) ?: continue
            val text = m.groupValues[3].trim()
            if (text.isEmpty() || text == "//" || CREDIT_REGEX.containsMatchIn(text)) continue
            val min = m.groupValues[1].toLongOrNull() ?: continue
            val sec = m.groupValues[2].replace(':', '.').toDoubleOrNull() ?: continue
            out[(min * 60_000.0 + sec * 1_000.0).roundToLong()] = text
        }
        return out
    }

    private fun attachTranslations(lines: List<LyricLine>, translations: Map<Long, String>): List<LyricLine> {
        if (translations.isEmpty()) return lines
        return lines.map { line ->
            if (!line.translation.isNullOrBlank()) return@map line
            var best: String? = null
            var bestGap = 180L
            for ((ts, txt) in translations) {
                val gap = abs(ts - line.timeMs)
                if (gap <= bestGap) {
                    bestGap = gap
                    best = txt
                }
            }
            if (best != null) line.copy(translation = best) else line
        }
    }

    private fun isPersonAgent(agents: JsonObject?, id: String): Boolean {
        if (agents == null) return true
        for ((k, v) in agents.entries) {
            val obj = v as? JsonObject ?: continue
            val alias = obj["alias"]?.jsonPrimitive?.contentOrNull
            if (k == id || alias == id) {
                val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                return !type.equals("group", ignoreCase = true)
            }
        }
        return true
    }

    private fun nestedLyric(root: JsonObject, key: String): String =
        (root[key] as? JsonObject)?.get("lyric")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

    private fun boolField(root: JsonObject, key: String): Boolean {
        val prim = root[key] as? JsonPrimitive ?: return false
        return prim.contentOrNull?.toBooleanStrictOrNull() == true
    }

    private fun httpGet(url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body.string().takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    @Serializable
    private data class LrcLibDto(
        val syncedLyrics: String? = null,
        val plainLyrics: String? = null,
        val duration: Double? = null,
    )

    companion object {
        private const val USER_AGENT = "Spotishit-Desktop/1.0 (AGPL-3.0)"
        private const val LENGTH_TOLERANCE_MS = 3_500L

        private val LYRICS_PLUS_MIRRORS = listOf(
            "https://lyricsplus.binimum.org",
            "https://lyricsplus.prjktla.my.id",
            "https://lyricsplus.atomix.one",
            "https://lyricsplus.prjktla.workers.dev",
        )

        private val FEAT_TAG_REGEX = Regex("""\s*[(\[][^)\]]*(feat\.?|ft\.?|with )[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
        private val BRACKET_TAG_REGEX = Regex("""\s*[(\[][^)\]]*(remaster|remastered|live|version|edit|mono|stereo|deluxe|bonus)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
        private val ALL_BRACKETS_REGEX = Regex("""[(（\[][^)）\]]*[)）\]]""")
        private val CREDIT_REGEX = Regex("""^[\p{L}\p{M}\s.'’&/-]{1,24}\s*[:：]""")
        private val INSTRUMENTAL_REGEX = Regex("""纯音乐.*欣赏|此歌曲为没有填词的纯音乐""")
        private val YRC_LINE_REGEX = Regex("""^\[(\d{1,8}),(\d{1,8})](.*)$""")
        private val YRC_WORD_REGEX = Regex("""\((\d{1,8}),(\d{1,8})(?:,-?\d{1,8})?\)([^()]*)""")
        private val TRANS_LRC_REGEX = Regex("""^\[(\d{1,3}):(\d{1,2}(?:[.:]\d{1,3})?)](.*)$""")

        /**
         * Merges consecutive intra-word syllables into complete [LyricWord] objects carrying
         * character-range [LyricSyllable] timings so the UI sweeps smoothly across syllables
         * without inserting artificial spaces inside words.
         */
        fun mergeSyllablesIntoWords(syllables: List<RawSyllable>): List<LyricWord> {
            if (syllables.isEmpty()) return emptyList()
            val words = mutableListOf<LyricWord>()
            val wordText = StringBuilder()
            val wordSyllables = mutableListOf<LyricSyllable>()
            var wordStart = 0L
            var wordEnd = 0L

            fun flush() {
                val raw = wordText.toString()
                val trimmed = raw.trim()
                if (trimmed.isNotEmpty()) {
                    val leadTrim = raw.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                    val maxLen = trimmed.length
                    val adjusted = wordSyllables.mapNotNull { syl ->
                        val sc = (syl.startChar - leadTrim).coerceIn(0, maxLen)
                        val ec = (syl.endChar - leadTrim).coerceIn(sc, maxLen)
                        if (ec > sc) syl.copy(startChar = sc, endChar = ec) else null
                    }
                    words += LyricWord(
                        startMs = wordStart,
                        endMs = maxOf(wordEnd, wordStart + 40L),
                        text = trimmed,
                        syllables = adjusted,
                    )
                }
                wordText.clear()
                wordSyllables.clear()
            }

            for (syl in syllables) {
                val piece = syl.text
                if (piece.isEmpty()) continue
                if (piece.isBlank()) {
                    flush()
                    continue
                }
                val startsWithSpace = piece.first().isWhitespace()
                if (startsWithSpace && wordText.isNotEmpty()) {
                    flush()
                }
                val leadWs = piece.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                val trailWs = piece.indexOfLast { !it.isWhitespace() }
                val core = piece.substring(leadWs, trailWs + 1)
                if (core.isEmpty()) continue

                if (wordText.isEmpty()) {
                    wordStart = syl.startMs
                    wordEnd = syl.endMs
                } else {
                    wordEnd = maxOf(wordEnd, syl.endMs)
                }
                val startChar = wordText.length
                wordText.append(core)
                val endChar = wordText.length
                wordSyllables += LyricSyllable(
                    startMs = syl.startMs,
                    endMs = maxOf(syl.endMs, syl.startMs + 20L),
                    startChar = startChar,
                    endChar = endChar,
                )

                if (piece.last().isWhitespace()) {
                    flush()
                }
            }
            flush()
            return words
        }

        internal fun cleanTitle(title: String): String {
            val base = title.substringBefore(" - ")
            if ('(' !in base && '[' !in base) return base.trim()
            return base.replace(FEAT_TAG_REGEX, "").replace(BRACKET_TAG_REGEX, "").trim()
        }

        internal fun primaryArtist(artist: String): String =
            artist.substringBefore(",").trim().ifBlank { artist.trim() }

        internal fun stripBrackets(value: String): String {
            val stripped = value.replace(ALL_BRACKETS_REGEX, " ").replace(Regex("\\s+"), " ").trim()
            return stripped.ifEmpty { value.trim() }
        }

        internal fun stripVersion(title: String): String {
            val text = stripBrackets(title)
            val dash = text.indexOf(" - ")
            return if (dash > 0) text.substring(0, dash).trim() else text
        }

        internal fun sameLength(aMs: Long, bMs: Long): Boolean {
            if (aMs <= 0L || bMs <= 0L) return true
            return abs(aMs - bMs) <= LENGTH_TOLERANCE_MS
        }

        internal fun sameTitle(a: String, b: String): Boolean {
            val na = normalize(a)
            val nb = normalize(b)
            return na.isNotEmpty() && na == nb
        }

        internal fun sameArtist(a: String, b: String): Boolean {
            val na = normalize(primaryArtist(a))
            val nb = normalize(primaryArtist(b))
            if (na.isEmpty() || nb.isEmpty()) return false
            return na == nb || na.contains(nb) || nb.contains(na)
        }

        internal fun stripCreditLines(lines: List<LyricLine>, title: String): List<LyricLine> {
            if (lines.isEmpty()) return emptyList()
            var head = 0
            val cleanOurTitle = stripBrackets(title)
            while (head < lines.size && head < 12 && isCreditOrTitleLine(lines[head].text, cleanOurTitle)) {
                head++
            }
            var tail = lines.size
            while (tail > head && lines.size - tail < 12 && CREDIT_REGEX.containsMatchIn(lines[tail - 1].text)) {
                tail--
            }
            val kept = lines.subList(head, tail)
            if (kept.isEmpty()) return emptyList()
            val hasSung = kept.any { !INSTRUMENTAL_REGEX.containsMatchIn(it.text) }
            return if (hasSung) kept.toList() else emptyList()
        }

        private fun isCreditOrTitleLine(text: String, cleanOurTitle: String): Boolean {
            if (CREDIT_REGEX.containsMatchIn(text)) return true
            val dash = text.indexOf(" - ")
            if (dash > 0) {
                val left = stripBrackets(text.substring(0, dash))
                val right = stripBrackets(text.substring(dash + 3))
                return sameTitle(left, cleanOurTitle) || sameTitle(right, cleanOurTitle)
            }
            return false
        }

        private fun normalize(value: String): String {
            val nfd = Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
            return nfd.replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), "")
        }

        private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
