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

package com.music.spotui.desktop.domain.recommendation

import com.music.spotui.desktop.domain.model.Track
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure domain recommendation engine inspired by dok2d/Madok.Media
 * (`taste.go`, `wave.go`, `similarity.go`, `playlist_recommendations.go`, `docs/wave.md`).
 *
 * Keeps all scoring, canonical deduplication, decay, dislike pressure, and stochastic
 * draw logic deterministic and testable without network or UI dependencies.
 */

private const val DAY_MS = 86_400_000L
const val TASTE_WINDOW_MS = 180L * DAY_MS
const val TASTE_DECAY_AFTER_MS = 90L * DAY_MS
const val WAVE_SKIP_MEMORY_MS = 21L * DAY_MS
const val MAX_TASTE_ANCHORS = 200
private const val TOP_DRAW_POOL = 12
private const val DRAW_DECAY = 0.72
private const val RECENT_ARTIST_WINDOW = 5

data class WaveFeedbackEvent(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val year: Int = 0,
    val spotifyTrackId: String? = null,
    val spotifyArtistId: String? = null,
    val sourceContext: String = "other",
    val playedMs: Long = 0L,
    val durationMs: Long = 0L,
    val completed: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class DislikedTrackRecord(
    val trackId: String,
    val canonicalKey: String,
    val artist: String,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class CuratedPlaylistTrack(
    val track: Track,
    val playlistSize: Int,
)

data class TasteAnchor(
    val trackId: String,
    val title: String,
    val artist: String,
    val artistKey: String,
    val year: Int,
    val weight: Double,
    val spotifyTrackId: String? = null,
)

data class TasteProfile(
    val artistAffinity: Map<String, Double> = emptyMap(),
    val knownArtists: Set<String> = emptySet(),
    val decadeAffinity: Map<Int, Double> = emptyMap(),
    val dislikePressure: Map<String, Double> = emptyMap(),
    val skippedTrackIds: Set<String> = emptySet(),
    val skippedCanonicalKeys: Set<String> = emptySet(),
    val dislikedTrackIds: Set<String> = emptySet(),
    val dislikedCanonicalKeys: Set<String> = emptySet(),
    val anchors: List<TasteAnchor> = emptyList(),
)

enum class WaveCandidateSource {
    MOOD,
    EXPLORE,
    SEEDED,
    LIBRARY,
    FAVORITE,
}

enum class WaveCharacterMode {
    DEFAULT,
    FAVORITE,
    DISCOVERY,
    POPULAR,
}

data class WaveCandidate(
    val track: Track,
    val source: WaveCandidateSource = WaveCandidateSource.MOOD,
    val rank: Int = 0,
    val total: Int = 0,
    val moodMatched: Boolean = false,
)

data class WaveSessionState(
    val recentArtistKeys: List<String> = emptyList(),
    val sessionArtistCounts: Map<String, Int> = emptyMap(),
    val seenTrackIds: Set<String> = emptySet(),
    val seenCanonicalKeys: Set<String> = emptySet(),
    val lastArtistKey: String? = null,
    val lastCompletion: Double? = null,
) {
    fun recordShown(track: Track): WaveSessionState {
        val artistKey = RecommendationEngine.normalizeArtistKey(track.displayArtist)
        val canon = RecommendationEngine.canonicalRecordingKey(track.title, track.displayArtist)
        val updatedRecent = (recentArtistKeys + artistKey).takeLast(RECENT_ARTIST_WINDOW)
        val updatedCounts = sessionArtistCounts.toMutableMap().apply {
            this[artistKey] = (this[artistKey] ?: 0) + 1
        }
        return copy(
            recentArtistKeys = updatedRecent,
            sessionArtistCounts = updatedCounts,
            seenTrackIds = seenTrackIds + track.id,
            seenCanonicalKeys = seenCanonicalKeys + canon,
        )
    }

    fun recordFeedback(artist: String, completion: Double): WaveSessionState {
        return copy(
            lastArtistKey = RecommendationEngine.normalizeArtistKey(artist),
            lastCompletion = completion.coerceIn(0.0, 1.0),
        )
    }
}

object RecommendationEngine {

    private val ARTIST_SPLIT_REGEX = Regex("""\s*(?:,|&|/|;|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bwith\b|\bx\b)\s*""", RegexOption.IGNORE_CASE)
    private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}\s]+""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    // Strips edition / remaster / live / radio-edit suffixes so duplicate masters collapse cleanly.
    private val PAREN_EDITION_REGEX = Regex(
        """\s*[\(\[]\s*(?:remaster(?:ed)?|deluxe|expanded|bonus|anniversary|mono|stereo|live|acoustic|demo|vip|radio\s*edit|single\s*version|album\s*version|explicit|clean|edit|extended|instrumental|original\s*mix|club\s*mix|reissue|special\s*edition|\d{4}\s*remaster)[^\)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val DASH_EDITION_REGEX = Regex(
        """\s*[-–—]\s*(?:\d{4}\s*)?(?:remaster(?:ed)?|deluxe(?:\s*edition)?|expanded(?:\s*edition)?|bonus\s*track|anniversary(?:\s*edition)?|radio\s*edit|live(?:\s+at\s+.+|\s+in\s+.+)?|single\s*version|album\s*version|mono|stereo|explicit|clean|reissue|extended\s*mix|original\s*mix|vip\s*mix|special\s*edition)\b.*$""",
        RegexOption.IGNORE_CASE,
    )

    fun normalizeArtistKey(artist: String): String {
        val raw = artist.trim().lowercase()
        if (raw.isEmpty()) return ""
        val primary = raw.split(ARTIST_SPLIT_REGEX, limit = 2).firstOrNull().orEmpty()
        return primary.replace(NON_ALNUM_REGEX, " ").replace(WHITESPACE_REGEX, " ").trim()
            .ifEmpty { raw }
    }

    fun normalizeTitleForCanonical(title: String): String {
        var cleaned = title.trim()
        var prev: String
        do {
            prev = cleaned
            cleaned = cleaned.replace(PAREN_EDITION_REGEX, "").trim()
        } while (cleaned != prev)
        cleaned = cleaned.replace(DASH_EDITION_REGEX, "").trim()
        return cleaned.lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .ifEmpty { title.trim().lowercase() }
    }

    fun canonicalRecordingKey(title: String, artist: String): String {
        val normTitle = normalizeTitleForCanonical(title)
        val normArtist = normalizeArtistKey(artist)
        return "$normArtist|$normTitle"
    }

    fun completionFraction(event: WaveFeedbackEvent): Double {
        if (event.completed) return 1.0
        if (event.durationMs <= 0L) return 0.0
        return (event.playedMs.toDouble() / event.durationMs.toDouble()).coerceIn(0.0, 1.0)
    }

    /**
     * Exact Madok.Media event weight curve:
     * - Completed (or >= 90%): +3.0
     * - Partial listen: +1.0 (outside wave >= 30%, inside wave >= 50%)
     * - Wave skip (< 30% inside "wave"): -1.5
     * - Quick exit outside wave (< 30%): 0.0 (album browsing is not a negative signal)
     */
    fun eventWeight(event: WaveFeedbackEvent): Double {
        val frac = completionFraction(event)
        val isWave = event.sourceContext.equals("wave", ignoreCase = true)
        return when {
            event.completed || frac >= 0.90 -> 3.0
            isWave && frac < 0.30 -> -1.5
            !isWave && frac < 0.30 -> 0.0
            isWave && frac >= 0.50 -> 1.0
            !isWave && frac >= 0.30 -> 1.0
            else -> 0.0
        }
    }

    /**
     * Large playlists contribute less per track so a 500-song dump does not drown favorites.
     */
    fun playlistTrackWeight(playlistSize: Int): Double {
        if (playlistSize <= 10) return 2.0
        return (2.0 * sqrt(10.0 / playlistSize.toDouble())).coerceIn(0.2, 2.0)
    }

    fun normalizeLog(values: Map<String, Double>): Map<String, Double> {
        val positives = values.filterValues { it > 0.0 }
        if (positives.isEmpty()) return emptyMap()
        val logged = positives.mapValues { ln(1.0 + it.value) }
        val maxVal = logged.values.maxOrNull() ?: return emptyMap()
        if (maxVal <= 0.0) return emptyMap()
        return logged.mapValues { it.value / maxVal }
    }

    fun normalizeLogInt(values: Map<Int, Double>): Map<Int, Double> {
        val positives = values.filterValues { it > 0.0 }
        if (positives.isEmpty()) return emptyMap()
        val logged = positives.mapValues { ln(1.0 + it.value) }
        val maxVal = logged.values.maxOrNull() ?: return emptyMap()
        if (maxVal <= 0.0) return emptyMap()
        return logged.mapValues { it.value / maxVal }
    }

    fun buildTasteProfile(
        feedbackEvents: List<WaveFeedbackEvent>,
        likedTracks: List<Track>,
        playlistTracks: List<CuratedPlaylistTrack>,
        dislikedTracks: List<DislikedTrackRecord>,
        nowMs: Long = System.currentTimeMillis(),
    ): TasteProfile {
        val windowStart = nowMs - TASTE_WINDOW_MS
        val decayCutoff = nowMs - TASTE_DECAY_AFTER_MS
        val skipCutoff = nowMs - WAVE_SKIP_MEMORY_MS

        val artistScores = HashMap<String, Double>()
        val decadeScores = HashMap<Int, Double>()
        val trackScores = HashMap<String, Double>()
        val trackMeta = HashMap<String, TasteAnchor>()
        val skippedIds = HashSet<String>()
        val skippedKeys = HashSet<String>()

        fun addAnchorScore(
            trackId: String,
            title: String,
            artist: String,
            year: Int,
            spotifyTrackId: String?,
            delta: Double,
        ) {
            if (delta == 0.0) return
            val artistKey = normalizeArtistKey(artist)
            if (artistKey.isNotEmpty()) {
                artistScores[artistKey] = (artistScores[artistKey] ?: 0.0) + delta
            }
            if (year >= 1900) {
                val decade = (year / 10) * 10
                decadeScores[decade] = (decadeScores[decade] ?: 0.0) + delta
            }
            val next = (trackScores[trackId] ?: 0.0) + delta
            trackScores[trackId] = next
            val prevMeta = trackMeta[trackId]
            trackMeta[trackId] = TasteAnchor(
                trackId = trackId,
                title = title.ifBlank { prevMeta?.title.orEmpty() },
                artist = artist.ifBlank { prevMeta?.artist.orEmpty() },
                artistKey = artistKey.ifEmpty { prevMeta?.artistKey.orEmpty() },
                year = if (year >= 1900) year else prevMeta?.year ?: 0,
                weight = next,
                spotifyTrackId = spotifyTrackId ?: prevMeta?.spotifyTrackId,
            )
        }

        for (ev in feedbackEvents) {
            if (ev.createdAtMs < windowStart) continue
            val isWave = ev.sourceContext.equals("wave", ignoreCase = true)
            val frac = completionFraction(ev)
            if (isWave && !ev.completed && frac < 0.30 && ev.createdAtMs >= skipCutoff) {
                skippedIds.add(ev.trackId)
                skippedKeys.add(canonicalRecordingKey(ev.title, ev.artist))
            }
            val baseWeight = eventWeight(ev)
            if (baseWeight == 0.0) continue
            val decay = if (ev.createdAtMs < decayCutoff) 0.5 else 1.0
            addAnchorScore(
                trackId = ev.trackId,
                title = ev.title,
                artist = ev.artist,
                year = ev.year,
                spotifyTrackId = ev.spotifyTrackId,
                delta = baseWeight * decay,
            )
        }

        for (t in likedTracks) {
            addAnchorScore(
                trackId = t.id,
                title = t.title,
                artist = t.displayArtist,
                year = extractYear(t),
                spotifyTrackId = t.spotifyTrackId,
                delta = 2.0,
            )
        }

        for (cp in playlistTracks) {
            val w = playlistTrackWeight(cp.playlistSize)
            val t = cp.track
            addAnchorScore(
                trackId = t.id,
                title = t.title,
                artist = t.displayArtist,
                year = extractYear(t),
                spotifyTrackId = t.spotifyTrackId,
                delta = w,
            )
        }

        val dislikedIds = HashSet<String>(dislikedTracks.size)
        val dislikedKeys = HashSet<String>(dislikedTracks.size)
        val rawDislikeCounts = HashMap<String, Double>()
        for (d in dislikedTracks) {
            dislikedIds.add(d.trackId)
            dislikedKeys.add(d.canonicalKey)
            val ak = normalizeArtistKey(d.artist)
            if (ak.isNotEmpty()) {
                rawDislikeCounts[ak] = (rawDislikeCounts[ak] ?: 0.0) + 1.0
            }
        }

        val artistAffinity = normalizeLog(artistScores)
        val decadeAffinity = normalizeLogInt(decadeScores)
        val dislikePressure = normalizeLog(rawDislikeCounts)

        val anchors = trackMeta.values
            .filter {
                it.weight > 0.0 &&
                    it.trackId !in dislikedIds &&
                    canonicalRecordingKey(it.title, it.artist) !in dislikedKeys
            }
            .sortedByDescending { it.weight }
            .take(MAX_TASTE_ANCHORS)

        return TasteProfile(
            artistAffinity = artistAffinity,
            knownArtists = artistAffinity.keys,
            decadeAffinity = decadeAffinity,
            dislikePressure = dislikePressure,
            skippedTrackIds = skippedIds,
            skippedCanonicalKeys = skippedKeys,
            dislikedTrackIds = dislikedIds,
            dislikedCanonicalKeys = dislikedKeys,
            anchors = anchors,
        )
    }

    /**
     * Explore ratio adapts to the user's reaction to the previous track:
     * - After a skip (< 40%): explore more (0.50)
     * - After a full listen (>= 85%): stay closer to taste (0.30)
     * - Default: 0.35
     */
    fun exploreShare(hasLast: Boolean, lastCompletion: Double?): Double {
        if (!hasLast || lastCompletion == null) return 0.35
        return when {
            lastCompletion < 0.40 -> 0.50
            lastCompletion >= 0.85 -> 0.30
            else -> 0.35
        }
    }

    fun scoreMoodCandidate(
        candidate: WaveCandidate,
        profile: TasteProfile,
        session: WaveSessionState,
        likedIds: Set<String> = emptySet(),
        character: WaveCharacterMode = WaveCharacterMode.DEFAULT,
        random: Random = Random.Default,
        moodName: String = "",
        audioProfiles: Map<String, TrackAudioProfile> = emptyMap(),
    ): Double {
        val t = candidate.track
        val artistKey = normalizeArtistKey(t.displayArtist)
        val year = extractYear(t)
        val decade = if (year >= 1900) (year / 10) * 10 else 0
        val affinity = profile.artistAffinity[artistKey] ?: 0.0
        val decadeAff = if (decade > 0) profile.decadeAffinity[decade] ?: 0.0 else 0.0
        val isNovel = artistKey !in profile.knownArtists
        val isLiked = t.id in likedIds || t.liked
        val dislikeP = profile.dislikePressure[artistKey] ?: 0.0

        var score = affinity * 3.0 +
            decadeAff * 0.6 +
            (if (isNovel) 0.6 else 0.0) +
            (if (isLiked) 0.35 else 0.0) -
            dislikeP * 1.5

        if (moodName.isNotEmpty()) {
            score += AudioProfileMath.moodScore(audioProfiles[t.id], moodName)
        }

        when (character) {
            WaveCharacterMode.DEFAULT -> Unit
            WaveCharacterMode.FAVORITE -> {
                if (isLiked) score += 1.0
                if (!isNovel) score += 0.5
            }
            WaveCharacterMode.DISCOVERY -> {
                if (isLiked) score -= 1.2
                if (isNovel) score += 0.9
            }
            WaveCharacterMode.POPULAR -> {
                if (candidate.source == WaveCandidateSource.MOOD || candidate.source == WaveCandidateSource.EXPLORE) {
                    score += 0.4
                }
            }
        }

        // Short-term reaction to previous track completion
        val lastCompletion = session.lastCompletion
        if (lastCompletion != null && session.lastArtistKey != null && session.lastArtistKey == artistKey) {
            score += when {
                lastCompletion < 0.40 -> -3.0
                lastCompletion >= 0.85 -> 0.5
                else -> -1.0
            }
        }

        // Recent artist spacing (last 5 tracks)
        if (artistKey in session.recentArtistKeys) {
            score -= 2.0
        }

        // Session fatigue penalty
        val seenCount = session.sessionArtistCounts[artistKey] ?: 0
        if (seenCount > 0) {
            score -= 1.2 * ln(1.0 + seenCount.toDouble())
        }

        // Exploration jitter
        score += random.nextDouble() * 0.5
        return score
    }

    fun pickWaveBatch(
        candidates: List<WaveCandidate>,
        profile: TasteProfile,
        initialSession: WaveSessionState = WaveSessionState(),
        limit: Int = 24,
        excludeIds: Set<String> = emptySet(),
        likedIds: Set<String> = emptySet(),
        character: WaveCharacterMode = WaveCharacterMode.DEFAULT,
        random: Random = Random.Default,
        moodName: String = "",
        audioProfiles: Map<String, TrackAudioProfile> = emptyMap(),
        lastTrackId: String? = null,
    ): Pair<List<Track>, WaveSessionState> {
        if (limit <= 0 || candidates.isEmpty()) return emptyList<Track>() to initialSession

        val remaining = ArrayList<WaveCandidate>(candidates.size)
        val dedupIds = HashSet<String>(excludeIds + initialSession.seenTrackIds + profile.dislikedTrackIds + profile.skippedTrackIds)
        val dedupKeys = HashSet<String>(initialSession.seenCanonicalKeys + profile.dislikedCanonicalKeys + profile.skippedCanonicalKeys)

        for (c in candidates) {
            val t = c.track
            if (t.id in dedupIds) continue
            val canon = canonicalRecordingKey(t.title, t.displayArtist)
            if (!dedupKeys.add(canon)) continue
            dedupIds.add(t.id)
            remaining.add(c)
        }

        // Filter obvious audio mismatches when mood profiles exist (Madok audioMismatch = -1.5).
        if (moodName.isNotEmpty() && audioProfiles.isNotEmpty()) {
            val eligible = remaining.filter {
                val p = audioProfiles[it.track.id]
                p == null || AudioProfileMath.moodScore(p, moodName) >= AudioProfileMath.AUDIO_MISMATCH
            }
            if (eligible.isNotEmpty()) {
                remaining.clear()
                remaining.addAll(eligible)
            }
        }

        var session = initialSession
        var prevTrackId = lastTrackId
        val anchorProfiles = if (audioProfiles.isNotEmpty()) {
            profile.anchors.mapNotNull { audioProfiles[it.trackId] }.take(20)
        } else emptyList()
        val picked = ArrayList<Track>(minOf(limit, remaining.size))

        while (picked.size < limit && remaining.isNotEmpty()) {
            val exploreCandidates = remaining.filter {
                it.source == WaveCandidateSource.EXPLORE ||
                    normalizeArtistKey(it.track.displayArtist) !in profile.knownArtists
            }
            val targetExplore = if (character == WaveCharacterMode.FAVORITE) {
                0.10
            } else if (character == WaveCharacterMode.DISCOVERY) {
                0.70
            } else {
                exploreShare(session.lastArtistKey != null, session.lastCompletion)
            }

            val chooseExplore = exploreCandidates.size >= 4 && random.nextDouble() < targetExplore
            val activePool = if (chooseExplore) exploreCandidates else remaining

            var shortlist = activePool
                .map { it to scoreMoodCandidate(it, profile, session, likedIds, character, random, moodName, audioProfiles) }
                .sortedByDescending { it.second }
                .take(TOP_DRAW_POOL * 4)

            if (audioProfiles.isNotEmpty() && shortlist.isNotEmpty()) {
                val prevProfile = if ((session.lastCompletion ?: 1.0) >= 0.85 || picked.isNotEmpty()) {
                    prevTrackId?.let { audioProfiles[it] }
                } else null
                shortlist = shortlist.map { (cand, baseScore) ->
                    val cp = audioProfiles[cand.track.id]
                    if (cp == null) {
                        cand to baseScore
                    } else {
                        var bonus = 0.0
                        if (anchorProfiles.isNotEmpty()) {
                            var bestCos = 0.0
                            for (ref in anchorProfiles) {
                                val sim = AudioProfileMath.cosine(ref.meanVec, cp.meanVec)
                                if (sim > bestCos) bestCos = sim
                            }
                            bonus += 1.4 * ((bestCos - 0.45) / 0.55).coerceIn(0.0, 1.0)
                        }
                        if (prevProfile != null) {
                            bonus += AudioProfileMath.transitionScore(prevProfile, cp)
                        }
                        cand to (baseScore + bonus)
                    }
                }.sortedByDescending { it.second }
            }

            val ranked = shortlist.take(TOP_DRAW_POOL)
            val chosen = drawDecayed(ranked.map { it.first }, random) ?: break
            picked.add(chosen.track)
            remaining.remove(chosen)
            prevTrackId = chosen.track.id
            session = session.recordShown(chosen.track)
        }

        return picked to session
    }

    /**
     * Ranks a seeded wave (track / artist / album radio).
     * Mirrors Madok.Media's rank factor `2.6 * (1 - rank/K)` plus artist cap, affinity,
     * like bonus, dislike pressure, and optional audio embedding + Camelot key similarity.
     */
    fun rankSeededWave(
        candidates: List<WaveCandidate>,
        seedArtistKeys: Set<String>,
        profile: TasteProfile,
        excludeIds: Set<String> = emptySet(),
        likedIds: Set<String> = emptySet(),
        limit: Int = 30,
        recentArtistKeys: List<String> = emptyList(),
        random: Random = Random.Default,
        seedTrackId: String? = null,
        audioProfiles: Map<String, TrackAudioProfile> = emptyMap(),
    ): List<Track> {
        if (limit <= 0 || candidates.isEmpty()) return emptyList()
        val dedupIds = HashSet<String>(excludeIds + profile.dislikedTrackIds)
        val dedupKeys = HashSet<String>(profile.dislikedCanonicalKeys)
        val remaining = ArrayList<WaveCandidate>(candidates.size)

        for (c in candidates) {
            val t = c.track
            if (t.id in dedupIds) continue
            val canon = canonicalRecordingKey(t.title, t.displayArtist)
            if (!dedupKeys.add(canon)) continue
            dedupIds.add(t.id)
            remaining.add(c)
        }

        val seedAudio = seedTrackId?.let { audioProfiles[it] }
        val recent = ArrayDeque(recentArtistKeys.takeLast(RECENT_ARTIST_WINDOW))
        val sessionCounts = HashMap<String, Int>()
        val picked = ArrayList<Track>(minOf(limit, remaining.size))

        while (picked.size < limit && remaining.isNotEmpty()) {
            val ranked = remaining.map { c ->
                val t = c.track
                val ak = normalizeArtistKey(t.displayArtist)
                val k = maxOf(c.total, 1).toDouble()
                val rankFrac = (c.rank.coerceIn(0, maxOf(c.total - 1, 0))).toDouble() / k
                val rankScore = 2.6 * (1.0 - rankFrac)
                val seedCap = if (ak in seedArtistKeys && ak in recent) -2.0 else 0.0
                val recentPenalty = if (ak in recent) -2.0 else 0.0
                val fatigue = (sessionCounts[ak] ?: 0).let { cnt -> if (cnt > 0) -1.0 * ln(1.0 + cnt.toDouble()) else 0.0 }
                val affinity = (profile.artistAffinity[ak] ?: 0.0) * 0.6
                val likedBonus = if (t.id in likedIds || t.liked) 0.3 else 0.0
                val dislikePenalty = (profile.dislikePressure[ak] ?: 0.0) * -1.5
                var audioBonus = 0.0
                val candAudio = audioProfiles[t.id]
                if (seedAudio != null && candAudio != null) {
                    val sim = AudioProfileMath.cosine(seedAudio.meanVec, candAudio.meanVec)
                    audioBonus += 1.4 * ((sim - 0.45) / 0.55).coerceIn(0.0, 1.0)
                    val le = seedAudio.edges.end
                    val re = candAudio.edges.start
                    if (minOf(le.keyStrength, re.keyStrength) >= 0.4) {
                        audioBonus += 0.4 * AudioProfileMath.keyAffinity(le.key, le.scale, re.key, re.scale)
                    }
                }
                val jitter = random.nextDouble() * 0.35
                c to (rankScore + seedCap + recentPenalty + fatigue + affinity + likedBonus + dislikePenalty + audioBonus + jitter)
            }.sortedByDescending { it.second }.take(TOP_DRAW_POOL)

            val chosen = drawDecayed(ranked.map { it.first }, random) ?: break
            picked.add(chosen.track)
            remaining.remove(chosen)
            val ak = normalizeArtistKey(chosen.track.displayArtist)
            recent.addLast(ak)
            while (recent.size > RECENT_ARTIST_WINDOW) recent.removeFirst()
            sessionCounts[ak] = (sessionCounts[ak] ?: 0) + 1
        }

        return picked
    }

    /**
     * Builds the deterministic daily «Плейлист дня» for [epochDay].
     * Enforces soft caps of 1 track per album and 2 tracks per artist, backfilling if short,
     * and optionally boosts by audio fit + smooths transitions via [AudioProfileMath.orderBySound].
     */
    fun buildPlaylistOfTheDay(
        pool: List<Track>,
        profile: TasteProfile,
        epochDay: Long,
        limit: Int = 30,
        likedIds: Set<String> = emptySet(),
        audioProfiles: Map<String, TrackAudioProfile> = emptyMap(),
    ): List<Track> {
        if (limit <= 0 || pool.isEmpty()) return emptyList()
        val rng = Random(epochDay * 31L + 17L)
        val seenIds = HashSet<String>(profile.dislikedTrackIds + profile.skippedTrackIds)
        val seenKeys = HashSet<String>(profile.dislikedCanonicalKeys + profile.skippedCanonicalKeys)
        val refIds = if (audioProfiles.isNotEmpty()) {
            profile.anchors.map { it.trackId }.filter { it in audioProfiles }.take(20)
        } else emptyList()

        val scored = ArrayList<Pair<Track, Double>>(pool.size)
        for (t in pool) {
            if (t.id in seenIds) continue
            val canon = canonicalRecordingKey(t.title, t.displayArtist)
            if (!seenKeys.add(canon)) continue
            seenIds.add(t.id)
            val ak = normalizeArtistKey(t.displayArtist)
            val year = extractYear(t)
            val decade = if (year >= 1900) (year / 10) * 10 else 0
            val fitBonus = if (refIds.isNotEmpty()) AudioProfileMath.audioFit(t.id, refIds, audioProfiles) ?: 0.0 else 0.0
            val score = (profile.artistAffinity[ak] ?: 0.0) * 2.2 +
                (if (decade > 0) (profile.decadeAffinity[decade] ?: 0.0) * 0.5 else 0.0) +
                (if (t.id in likedIds || t.liked) 0.4 else 0.0) +
                fitBonus * 1.2 -
                (profile.dislikePressure[ak] ?: 0.0) * 1.5 +
                rng.nextDouble() * 1.4
            scored.add(t to score)
        }
        scored.sortByDescending { it.second }

        val picked = ArrayList<Track>(minOf(limit, scored.size))
        val deferred = ArrayList<Track>()
        val albumCounts = HashMap<String, Int>()
        val artistCounts = HashMap<String, Int>()

        for ((track, _) in scored) {
            val ak = normalizeArtistKey(track.displayArtist)
            val albumKey = track.album.trim().lowercase()
            val artistFull = (artistCounts[ak] ?: 0) >= 2
            val albumFull = albumKey.isNotEmpty() && (albumCounts[albumKey] ?: 0) >= 1
            if (artistFull || albumFull) {
                deferred.add(track)
                continue
            }
            picked.add(track)
            artistCounts[ak] = (artistCounts[ak] ?: 0) + 1
            if (albumKey.isNotEmpty()) albumCounts[albumKey] = (albumCounts[albumKey] ?: 0) + 1
            if (picked.size >= limit) break
        }

        if (picked.size < limit) {
            for (track in deferred) {
                picked.add(track)
                if (picked.size >= limit) break
            }
        }
        if (audioProfiles.isNotEmpty() && picked.size >= 3) {
            val byId = picked.associateBy { it.id }
            val orderedIds = picked.map { it.id }.toMutableList()
            AudioProfileMath.orderBySound(orderedIds, audioProfiles)
            return orderedIds.mapNotNull { byId[it] }
        }
        return picked
    }

    /**
     * Recommends tracks similar to a playlist, excluding existing tracks (including remasters
     * and canonical duplicates), excluding dislikes, capping max 2 tracks per artist, and
     * optionally using neural audio profiles + [AudioProfileMath.orderBySound].
     */
    fun recommendForPlaylist(
        playlistTracks: List<Track>,
        candidates: List<Track>,
        profile: TasteProfile,
        limit: Int = 25,
        random: Random = Random.Default,
        audioProfiles: Map<String, TrackAudioProfile> = emptyMap(),
    ): List<Track> {
        if (limit <= 0 || candidates.isEmpty()) return emptyList()
        val plIds = HashSet<String>(playlistTracks.size + profile.dislikedTrackIds.size)
        val plKeys = HashSet<String>(playlistTracks.size + profile.dislikedCanonicalKeys.size)
        plIds.addAll(profile.dislikedTrackIds)
        plKeys.addAll(profile.dislikedCanonicalKeys)

        val plArtists = HashMap<String, Int>()
        val plDecades = HashMap<Int, Int>()
        val plAudioRefs = if (audioProfiles.isNotEmpty()) {
            playlistTracks.mapNotNull { audioProfiles[it.id] }.take(20)
        } else emptyList()
        for (t in playlistTracks) {
            plIds.add(t.id)
            plKeys.add(canonicalRecordingKey(t.title, t.displayArtist))
            val ak = normalizeArtistKey(t.displayArtist)
            if (ak.isNotEmpty()) plArtists[ak] = (plArtists[ak] ?: 0) + 1
            val year = extractYear(t)
            if (year >= 1900) {
                val decade = (year / 10) * 10
                plDecades[decade] = (plDecades[decade] ?: 0) + 1
            }
        }

        val maxPlArtist = plArtists.values.maxOrNull()?.toDouble() ?: 1.0
        val maxPlDecade = plDecades.values.maxOrNull()?.toDouble() ?: 1.0

        val scored = ArrayList<Pair<Track, Double>>(candidates.size)
        for (t in candidates) {
            if (t.id in plIds) continue
            val canon = canonicalRecordingKey(t.title, t.displayArtist)
            if (!plKeys.add(canon)) continue
            plIds.add(t.id)

            val ak = normalizeArtistKey(t.displayArtist)
            val year = extractYear(t)
            val decade = if (year >= 1900) (year / 10) * 10 else 0
            val plArtistScore = (plArtists[ak] ?: 0).toDouble() / maxPlArtist
            val plDecadeScore = if (decade > 0) (plDecades[decade] ?: 0).toDouble() / maxPlDecade else 0.0
            val tasteAff = profile.artistAffinity[ak] ?: 0.0
            val tasteDecade = if (decade > 0) profile.decadeAffinity[decade] ?: 0.0 else 0.0
            val novelBonus = if (ak !in profile.knownArtists) 0.5 else 0.0
            val dislikeP = profile.dislikePressure[ak] ?: 0.0
            var audioBonus = 0.0
            val candAudio = audioProfiles[t.id]
            if (candAudio != null && plAudioRefs.isNotEmpty()) {
                var bestCos = 0.0
                for (ref in plAudioRefs) {
                    val sim = AudioProfileMath.cosine(ref.meanVec, candAudio.meanVec)
                    if (sim > bestCos) bestCos = sim
                }
                audioBonus = 1.6 * ((bestCos - 0.35) / 0.65).coerceIn(0.0, 1.0)
            }

            val score = plArtistScore * 1.8 +
                plDecadeScore * 0.8 +
                tasteAff * 2.0 +
                tasteDecade * 0.5 +
                novelBonus +
                audioBonus -
                dislikeP * 1.5 +
                random.nextDouble() * 0.4
            scored.add(t to score)
        }
        scored.sortByDescending { it.second }

        val out = ArrayList<Track>(minOf(limit, scored.size))
        val artistCounts = HashMap<String, Int>()
        for ((track, _) in scored) {
            val ak = normalizeArtistKey(track.displayArtist)
            val count = artistCounts[ak] ?: 0
            if (count >= 2) continue
            out.add(track)
            artistCounts[ak] = count + 1
            if (out.size >= limit) break
        }
        if (audioProfiles.isNotEmpty() && out.size >= 3) {
            val byId = out.associateBy { it.id }
            val orderedIds = out.map { it.id }.toMutableList()
            AudioProfileMath.orderBySound(orderedIds, audioProfiles)
            return orderedIds.mapNotNull { byId[it] }
        }
        return out
    }

    private fun <T> drawDecayed(pool: List<T>, random: Random): T? {
        if (pool.isEmpty()) return null
        if (pool.size == 1) return pool[0]
        val weights = DoubleArray(pool.size) { idx -> DRAW_DECAY.pow(idx.toDouble()) }
        val total = weights.sum()
        var target = random.nextDouble() * total
        for (i in pool.indices) {
            target -= weights[i]
            if (target <= 0.0) return pool[i]
        }
        return pool.last()
    }

    fun extractYear(track: Track): Int {
        if (track.year >= 1900) return track.year
        val rel = track.releaseDate ?: return 0
        val match = Regex("""^(\d{4})""").find(rel.trim())
        return match?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it >= 1900 } ?: 0
    }
}
