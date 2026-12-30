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

package com.music.spotui.desktop.lyrics.parser

import com.music.spotui.desktop.domain.model.LyricLine
import com.music.spotui.desktop.domain.model.LyricWord
import com.music.spotui.desktop.domain.model.LyricsDocument
import com.music.spotui.desktop.domain.model.LyricsSyncType
import org.w3c.dom.Element
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * Multi-format lyrics parser supporting:
 * - Word-synced TTML (Apple Music / Spotify TTML with <span> word timings & duet agents)
 * - Enhanced LRC with inline word timestamps: [00:12.00] <00:12.00>Hello <00:12.50>world
 * - Standard line-synced LRC (including multi-tag lines and [offset:ms])
 * - Plain unsynced lyrics
 */
object LyricsParser {

    private const val INSTRUMENTAL_GAP_MS = 5_500L

    private val LINE_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TAG_REGEX = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val OFFSET_TAG_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

    fun parse(raw: String, trackId: String, sourceLabel: String): LyricsDocument? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        if (trimmed.startsWith("<") && trimmed.contains("<tt", ignoreCase = true)) {
            parseTtml(trimmed, trackId, sourceLabel)?.let { return it }
        }
        if (LINE_TAG_REGEX.containsMatchIn(trimmed)) {
            return parseLrc(trimmed, trackId, sourceLabel)
        }
        val plainLines = trimmed.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { LyricLine(timeMs = 0L, text = it) }
        return if (plainLines.isEmpty()) null else LyricsDocument(
            trackId = trackId,
            sourceLabel = sourceLabel,
            syncType = LyricsSyncType.PLAIN,
            lines = plainLines,
        )
    }

    /** Parses LRC and Enhanced Word-Synced LRC. */
    fun parseLrc(raw: String, trackId: String, sourceLabel: String): LyricsDocument {
        var offsetMs = 0L
        var hasWordSync = false
        val parsed = mutableListOf<LyricLine>()

        for (rawLine in raw.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val offsetMatch = OFFSET_TAG_REGEX.find(line)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                continue
            }
            val lineTags = LINE_TAG_REGEX.findAll(line).toList()
            if (lineTags.isEmpty()) continue
            val content = line.substring(lineTags.last().range.last + 1).trim()

            for (tag in lineTags) {
                val timeMs = parseTimeGroups(tag.groupValues[1], tag.groupValues[2], tag.groupValues[3])
                if (WORD_TAG_REGEX.containsMatchIn(content)) {
                    val (cleanText, words) = parseEnhancedWords(content, lineStartMs = timeMs)
                    if (words.isNotEmpty()) hasWordSync = true
                    parsed += LyricLine(
                        timeMs = timeMs,
                        text = cleanText,
                        words = words,
                        sungUntilMs = words.lastOrNull()?.endMs,
                    )
                } else {
                    parsed += LyricLine(timeMs = timeMs, text = content)
                }
            }
        }

        val sorted = parsed.sortedBy { it.timeMs }
        val withEndTimes = fillLineEndTimes(sorted)
        val withGaps = insertInstrumentalGaps(withEndTimes)

        return LyricsDocument(
            trackId = trackId,
            sourceLabel = sourceLabel,
            syncType = if (hasWordSync) LyricsSyncType.SYLLABLE else LyricsSyncType.LINE,
            lines = withGaps,
            offsetMs = offsetMs,
        )
    }

    private fun parseEnhancedWords(content: String, lineStartMs: Long): Pair<String, List<LyricWord>> {
        val matches = WORD_TAG_REGEX.findAll(content).toList()
        if (matches.isEmpty()) return content to emptyList()

        val rawSegments = mutableListOf<Pair<Long, String>>()
        // Handle optional text before the first <mm:ss.xx> tag
        if (matches.first().range.first > 0) {
            val lead = content.substring(0, matches.first().range.first).trim()
            if (lead.isNotEmpty()) rawSegments += lineStartMs to lead
        }
        for (i in matches.indices) {
            val m = matches[i]
            val startMs = parseTimeGroups(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            val segStart = m.range.last + 1
            val segEnd = if (i + 1 < matches.size) matches[i + 1].range.first else content.length
            val text = content.substring(segStart, segEnd)
            if (text.isNotBlank()) rawSegments += startMs to text.trim()
        }

        val words = rawSegments.mapIndexed { idx, (start, text) ->
            val end = rawSegments.getOrNull(idx + 1)?.first?.coerceAtLeast(start + 80L) ?: (start + 600L)
            LyricWord(startMs = start, endMs = end, text = text)
        }
        val cleanText = words.joinToString(" ") { it.text }
        return cleanText to words
    }

    /** Parses word-synced TTML XML documents. */
    fun parseTtml(xml: String, trackId: String, sourceLabel: String): LyricsDocument? {
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
            val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
            val paragraphs = doc.getElementsByTagName("p")
            val lines = mutableListOf<LyricLine>()
            var hasWords = false
            var firstAgent: String? = null

            for (i in 0 until paragraphs.length) {
                val p = paragraphs.item(i) as? Element ?: continue
                val beginMs = parseTtmlTimestamp(p.getAttribute("begin")) ?: continue
                val endMs = parseTtmlTimestamp(p.getAttribute("end"))
                val agent = p.getAttribute("ttm:agent").takeIf { it.isNotBlank() }
                if (firstAgent == null && agent != null) firstAgent = agent
                val alignEnd = agent != null && firstAgent != null && agent != firstAgent

                val spans = p.getElementsByTagName("span")
                val words = mutableListOf<LyricWord>()
                val bgWords = mutableListOf<LyricWord>()

                for (sIdx in 0 until spans.length) {
                    val span = spans.item(sIdx) as? Element ?: continue
                    val role = span.getAttribute("ttm:role")
                    if (role == "x-bg") continue // parent wrapper; children handled below
                    val sBegin = parseTtmlTimestamp(span.getAttribute("begin")) ?: continue
                    val sEnd = parseTtmlTimestamp(span.getAttribute("end")) ?: (sBegin + 350L)
                    val text = span.textContent?.trim().orEmpty()
                    if (text.isEmpty()) continue
                    val isBg = (span.parentNode as? Element)?.getAttribute("ttm:role") == "x-bg"
                    val word = LyricWord(startMs = sBegin, endMs = sEnd.coerceAtLeast(sBegin + 40L), text = text)
                    if (isBg) bgWords += word else words += word
                }

                if (words.isNotEmpty()) hasWords = true
                val fullText = if (words.isNotEmpty()) {
                    words.joinToString(" ") { it.text }
                } else {
                    p.textContent?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
                }
                if (fullText.isEmpty()) continue

                val bgLine = if (bgWords.isNotEmpty()) {
                    LyricLine(
                        timeMs = bgWords.first().startMs,
                        text = bgWords.joinToString(" ") { it.text },
                        words = bgWords,
                        sungUntilMs = bgWords.last().endMs,
                    )
                } else null

                lines += LyricLine(
                    timeMs = beginMs,
                    text = fullText,
                    words = words,
                    sungUntilMs = endMs ?: words.lastOrNull()?.endMs,
                    background = bgLine,
                    alignEnd = alignEnd,
                )
            }
            if (lines.isEmpty()) return null
            val sorted = insertInstrumentalGaps(fillLineEndTimes(lines.sortedBy { it.timeMs }))
            LyricsDocument(
                trackId = trackId,
                sourceLabel = sourceLabel,
                syncType = if (hasWords) LyricsSyncType.SYLLABLE else LyricsSyncType.LINE,
                lines = sorted,
            )
        }.getOrNull()
    }

    private fun parseTimeGroups(minStr: String, secStr: String, fracStr: String): Long {
        val minutes = minStr.toLongOrNull() ?: 0L
        val seconds = secStr.toLongOrNull() ?: 0L
        val ms = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return minutes * 60_000L + seconds * 1_000L + ms
    }

    /** Parses TTML timestamps like "01:23.456", "00:01:23.456", or "83.45s". */
    internal fun parseTtmlTimestamp(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (s.endsWith("ms")) return s.removeSuffix("ms").toDoubleOrNull()?.toLong()
        if (s.endsWith("s")) return (s.removeSuffix("s").toDoubleOrNull()?.times(1000.0))?.toLong()
        val parts = s.split(":")
        return when (parts.size) {
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val sec = parts[1].toDoubleOrNull() ?: return null
                (m * 60_000L) + (sec * 1000.0).toLong()
            }
            3 -> {
                val h = parts[0].toLongOrNull() ?: return null
                val m = parts[1].toLongOrNull() ?: return null
                val sec = parts[2].toDoubleOrNull() ?: return null
                (h * 3_600_000L) + (m * 60_000L) + (sec * 1000.0).toLong()
            }
            else -> s.toDoubleOrNull()?.times(1000.0)?.toLong()
        }
    }

    private fun fillLineEndTimes(lines: List<LyricLine>): List<LyricLine> {
        return lines.mapIndexed { idx, line ->
            if (line.sungUntilMs != null) line
            else {
                val nextStart = lines.getOrNull(idx + 1)?.timeMs
                val computedEnd = nextStart?.coerceAtLeast(line.timeMs + 400L) ?: (line.timeMs + 4_500L)
                line.copy(sungUntilMs = computedEnd)
            }
        }
    }

    private fun insertInstrumentalGaps(lines: List<LyricLine>): List<LyricLine> {
        if (lines.size < 2) return lines
        val out = ArrayList<LyricLine>(lines.size + 4)
        if (lines.first().timeMs >= INSTRUMENTAL_GAP_MS) {
            out += LyricLine(timeMs = 0L, text = "", sungUntilMs = lines.first().timeMs)
        }
        for (i in lines.indices) {
            val cur = lines[i]
            out += cur
            val next = lines.getOrNull(i + 1) ?: continue
            val gap = next.timeMs - cur.endMs
            if (gap >= INSTRUMENTAL_GAP_MS && !cur.isGap && !next.isGap) {
                out += LyricLine(timeMs = cur.endMs, text = "", sungUntilMs = next.timeMs)
            }
        }
        return out
    }
}
