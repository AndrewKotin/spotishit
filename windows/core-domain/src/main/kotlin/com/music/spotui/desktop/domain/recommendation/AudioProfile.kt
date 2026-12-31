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

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sqrt

const val AUDIO_PROFILE_VERSION = "discogs-effnet-1-v1"
const val AUDIO_PROFILE_DIM = 1280

/** Exact class output order of `mtg_jamendo_moodtheme-discogs-effnet-1`. */
val JAMENDO_THEMES: List<String> = listOf(
    "action", "adventure", "advertising", "background", "ballad", "calm", "children",
    "christmas", "commercial", "cool", "corporate", "dark", "deep", "documentary",
    "drama", "dramatic", "dream", "emotional", "energetic", "epic", "fast", "film",
    "fun", "funny", "game", "groovy", "happy", "heavy", "holiday", "hopeful", "inspiring",
    "love", "meditative", "melancholic", "melodic", "motivational", "movie", "nature",
    "party", "positive", "powerful", "relaxing", "retro", "romantic", "sad", "sexy",
    "slow", "soft", "soundscape", "space", "sport", "summer", "trailer", "travel",
    "upbeat", "uplifting",
)

/** Binary classifier heads run over Discogs-EffNet 1280-dim embeddings. */
val ML_LABELS: List<String> = listOf(
    "relaxed", "party", "aggressive", "happy", "sad", "voice", "danceable", "acoustic", "electronic",
)

@Serializable
data class AudioProfileFeatures(
    val duration: Double = 0.0,
    val intro: Double = 0.0,
    val outro: Double = 0.0,
    val lufs: Double = -14.0,
    val spread: Double = 0.0,
    val bpm: Double = 0.0,
    val confidence: Double = 0.0,
    val onsets: Double = 0.0,
    val percival: Double = 0.0,
    val cycles: List<List<Double>> = emptyList(), // [bpm, autocorrelation]
    val ml: Map<String, Double> = emptyMap(),
)

@Serializable
data class AudioProfileEdge(
    val bpm: Double = 0.0,
    val confidence: Double = 0.0,
    val key: String = "",
    val scale: String = "",
    val keyStrength: Double = 0.0,
    val onsets: Double = 0.0,
    val lu: Double = -14.0,
    val spread: Double = 0.0,
    val bands: List<Double> = listOf(0.0, 0.0, 0.0, 0.0),
)

@Serializable
data class AudioProfileEdges(
    val start: AudioProfileEdge = AudioProfileEdge(),
    val end: AudioProfileEdge = AudioProfileEdge(),
)

class TrackAudioProfile(
    val trackId: String,
    val version: String = AUDIO_PROFILE_VERSION,
    val backend: String = "cpu",
    val features: AudioProfileFeatures,
    val themes: FloatArray,
    val edges: AudioProfileEdges,
    val meanVec: ByteArray,
    val startVec: ByteArray,
    val endVec: ByteArray,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun theme(name: String): Double {
        val idx = AudioProfileMath.themeIndex[name] ?: return 0.0
        return if (idx in themes.indices) themes[idx].toDouble() else 0.0
    }
}

/**
 * Pure domain math matching `dok2d/Madok.Media`'s `internal/audioprofile/profile.go`,
 * `internal/catalog/wave_audio.go`, and `internal/catalog/playlist_audio.go`.
 */
object AudioProfileMath {

    const val AUDIO_MISMATCH = -1.5
    private const val W_KEY = 0.4
    private val MOOD_KEYS = arrayOf("relax", "calm", "work", "party", "drive", "sport")

    internal val themeIndex: Map<String, Int> = JAMENDO_THEMES.withIndex().associate { (i, k) -> k to i }

    private val PITCH_CLASS: Map<String, Int> = mapOf(
        "c" to 0, "b#" to 0,
        "c#" to 1, "db" to 1,
        "d" to 2,
        "d#" to 3, "eb" to 3,
        "e" to 4, "fb" to 4,
        "f" to 5, "e#" to 5,
        "f#" to 6, "gb" to 6,
        "g" to 7,
        "g#" to 8, "ab" to 8,
        "a" to 9,
        "a#" to 10, "bb" to 10,
        "b" to 11, "cb" to 11,
    )

    /**
     * Signed square-root companding to 8-bit integers (`-127..127`).
     * Spends more precision on small coefficients while canceling scale in cosine similarity.
     */
    fun quantizeVector(v: FloatArray): ByteArray? {
        if (v.size != AUDIO_PROFILE_DIM) return null
        var normSq = 0.0
        for (f in v) {
            if (!f.isFinite()) return null
            normSq += f.toDouble() * f.toDouble()
        }
        if (normSq <= 0.0) return null
        val invNorm = 1.0 / sqrt(normSq)

        var peak = 0.0
        for (f in v) {
            peak = max(peak, abs(f.toDouble() * invNorm))
        }
        if (peak <= 0.0) return null

        val out = ByteArray(AUDIO_PROFILE_DIM)
        for (i in v.indices) {
            val x = v[i].toDouble() * invNorm
            val q = round(127.0 * sqrt(abs(x) / peak))
            val signed = (q * sign(x)).toInt().coerceIn(-127, 127)
            out[i] = signed.toByte()
        }
        return out
    }

    /** Allocation-free cosine similarity directly on packed 8-bit companded vectors. */
    fun cosine(a: ByteArray, b: ByteArray): Double {
        if (a.size != AUDIO_PROFILE_DIM || b.size != AUDIO_PROFILE_DIM) return 0.0
        var ab = 0.0
        var aa = 0.0
        var bb = 0.0
        for (i in 0 until AUDIO_PROFILE_DIM) {
            var x = a[i].toDouble()
            var y = b[i].toDouble()
            x *= abs(x)
            y *= abs(y)
            ab += x * y
            aa += x * x
            bb += y * y
        }
        if (aa == 0.0 || bb == 0.0) return 0.0
        return ab / sqrt(aa * bb)
    }

    /**
     * Camelot-style harmonic compatibility:
     * - 1.00: same key and scale
     * - 0.75: relative major/minor (C major <-> A minor) or same tonic without scale
     * - 0.50: fifth apart in same scale
     * - 0.25: parallel (same tonic, opposite scale)
     * - 0.00: otherwise / unknown
     */
    fun keyAffinity(k1: String, s1: String, k2: String, s2: String): Double {
        val p1 = PITCH_CLASS[k1.trim().lowercase()] ?: return 0.0
        val p2 = PITCH_CLASS[k2.trim().lowercase()] ?: return 0.0
        val sc1 = s1.trim().lowercase()
        val sc2 = s2.trim().lowercase()
        if (sc1.isEmpty() || sc2.isEmpty()) {
            return if (p1 == p2) 0.75 else 0.0
        }
        val m1 = sc1 == "minor"
        val m2 = sc2 == "minor"
        if (m1 == m2) {
            return when {
                p1 == p2 -> 1.0
                (p1 - p2 + 12) % 12 == 7 || (p2 - p1 + 12) % 12 == 7 -> 0.5
                else -> 0.0
            }
        }
        if (p1 == p2) return 0.25
        val maj = if (m1) p2 else p1
        val minor = if (m1) p1 else p2
        return if ((maj + 9) % 12 == minor) 0.75 else 0.0
    }

    /** Detects fast (>= 150 BPM) underlying pulse even when tagged at half-time (~87 BPM). */
    fun fastPulse(features: AudioProfileFeatures): Double {
        var peak = 0.0
        for (cycle in features.cycles) {
            if (cycle.size >= 2 && cycle[0] >= 150.0) {
                peak = max(peak, cycle[1])
            }
        }
        val strength = ((peak - 0.20) / 0.38).coerceIn(0.0, 1.0)
        if (features.percival >= 150.0 || (features.bpm >= 150.0 && features.confidence >= 1.0)) {
            return max(0.65, strength)
        }
        return strength * ((features.onsets - 3.0) / 2.0).coerceIn(0.0, 1.0)
    }

    /**
     * Exact Madok.Media `wave_audio.go` mood scoring across 6 signature moods.
     * Absent profiles return 0.0 so partial analysis degrades cleanly.
     */
    fun moodScore(profile: TrackAudioProfile?, moodName: String): Double {
        if (profile == null) return 0.0
        val f = profile.features
        val ml = f.ml
        val relaxed = ml["relaxed"] ?: 0.0
        val aggressive = ml["aggressive"] ?: 0.0
        val party = ml["party"] ?: 0.0
        val dance = ml["danceable"] ?: 0.0
        val voice = ml["voice"] ?: 0.0
        val happy = ml["happy"] ?: 0.0
        val sad = ml["sad"] ?: 0.0
        val acoustic = ml["acoustic"] ?: 0.0
        val energy = (profile.theme("energetic") * 5.0).coerceIn(0.0, 1.0)
        val gentle = (6.0 * (profile.theme("calm") + profile.theme("relaxing") + profile.theme("soft") + profile.theme("meditative"))).coerceIn(0.0, 1.0)
        val busy = ((f.onsets - 3.0) / 2.5).coerceIn(0.0, 1.0)
        val swings = ((f.spread - 5.0) / 7.0).coerceIn(0.0, 1.0)
        val fp = fastPulse(f)

        return when (moodName.lowercase()) {
            "relax" ->
                3.0 * relaxed + gentle - 2.6 * aggressive - 1.5 * party - dance - 0.6 * voice -
                    1.3 * busy - 1.8 * fp - 0.8 * energy - 0.6 * swings
            "calm" ->
                2.8 * relaxed + 0.8 * gentle + 0.6 * acoustic - 2.6 * aggressive -
                    1.3 * party - busy - fp - energy
            "work" -> {
                val rhythm = (1.3 * busy + 1.4 * fp) * (1.0 - 0.6 * relaxed)
                1.9 + 1.8 * relaxed + (12.0 * profile.theme("background")).coerceIn(0.0, 0.8) -
                    1.6 * voice - 3.0 * aggressive - 1.3 * party - 1.6 * swings - rhythm - 0.8 * energy
            }
            "party" ->
                2.0 * party + 1.8 * dance + 0.6 * happy + (10.0 * profile.theme("party")).coerceIn(0.0, 0.8) -
                    1.3 * relaxed - 0.8 * sad - 1.5
            "drive" ->
                2.5 * aggressive + 1.6 * energy + (18.0 * profile.theme("powerful")).coerceIn(0.0, 0.8) +
                    0.6 * busy - 2.0 * relaxed - 1.3
            "sport" ->
                1.4 * dance + 1.5 * energy + aggressive + 0.7 * busy + 0.5 * fp +
                    (10.0 * profile.theme("sport")).coerceIn(0.0, 0.8) - 1.8 * relaxed - 1.6
            else -> 0.0
        }
    }

    /**
     * Exact Madok.Media `transitionScore`: matches the audible end of [prev] with the
     * audible start of [next] across embeddings, LUFS, silence gap, onset density,
     * 4-band spectrum, half/double-time BPM octaves, and Camelot key compatibility.
     */
    fun transitionScore(
        prev: TrackAudioProfile,
        next: TrackAudioProfile,
        silenceSec: Double = prev.features.outro + next.features.intro,
        gainDeltaDb: Double = 0.0,
    ): Double {
        val left = prev.edges.end
        val right = next.edges.start
        var s = 1.4 * (cosine(prev.endVec, next.startVec) - 0.4)
        val gDelta = if (gainDeltaDb.isFinite()) gainDeltaDb else 0.0
        s -= ((abs(right.lu - left.lu + gDelta) - 3.0) / 9.0).coerceIn(0.0, 1.2)
        s -= ((silenceSec - 1.0) / 5.0).coerceIn(0.0, 0.9)
        s -= ((abs(left.onsets - right.onsets) - 1.0) / 5.0).coerceIn(0.0, 0.6)
        val bandCount = min(left.bands.size, right.bands.size)
        for (i in 0 until bandCount) {
            s -= 0.45 * abs(left.bands[i] - right.bands[i])
        }
        if (min(left.confidence, right.confidence) >= 1.0 && min(left.bpm, right.bpm) > 0.0) {
            val octaves = log2(left.bpm / right.bpm)
            val diff = abs(octaves - round(octaves).coerceIn(-1.0, 1.0))
            s -= ((diff - 0.08) * 2.5).coerceIn(0.0, 0.75)
        }
        if (min(left.keyStrength, right.keyStrength) >= 0.4) {
            s += W_KEY * keyAffinity(left.key, left.scale, right.key, right.scale)
        }
        return s
    }

    /** Exact Madok.Media `listSounds.fit`: similarity to the closest reference track. */
    fun audioFit(
        trackId: String,
        refIds: List<String>,
        profiles: Map<String, TrackAudioProfile>,
    ): Double? {
        val x = profiles[trackId] ?: return null
        val xMoods = DoubleArray(MOOD_KEYS.size) { i -> moodScore(x, MOOD_KEYS[i]).coerceIn(-4.0, 4.0) }
        var best = -1.0
        for (refId in refIds) {
            if (refId == trackId) continue
            val y = profiles[refId] ?: continue
            var diff = 0.0
            for (i in MOOD_KEYS.indices) {
                diff += abs(xMoods[i] - moodScore(y, MOOD_KEYS[i]).coerceIn(-4.0, 4.0))
            }
            val mood = 1.0 - min(1.0, diff / 24.0)
            val sim = ((cosine(x.meanVec, y.meanVec) - 0.35) / 0.65).coerceIn(0.0, 1.0)
            best = max(best, 0.7 * sim + 0.3 * mood)
        }
        return if (best >= 0.0) best else null
    }

    /**
     * Exact Madok.Media `smooth` (`OrderBySound`): windowed swap optimizer maximizing
     * net adjacent transition gain minus `0.045 * distance`. Leaves index 0 and gaps untouched.
     */
    fun orderBySound(
        ids: MutableList<String>,
        profiles: Map<String, TrackAudioProfile>,
    ) {
        if (ids.size < 3 || profiles.isEmpty()) return
        fun trans(a: String, b: String): Double {
            val x = profiles[a] ?: return 0.0
            val y = profiles[b] ?: return 0.0
            return transitionScore(x, y)
        }

        for (i in 1 until ids.size) {
            if (profiles[ids[i - 1]] == null || profiles[ids[i]] == null) continue
            var best = i
            var bestGain = 0.0
            val limit = min(i + 9, ids.size)
            for (j in i + 1 until limit) {
                if (profiles[ids[j]] == null) break
                fun edgeSum(): Double {
                    var sum = trans(ids[i - 1], ids[i])
                    if (i + 1 < ids.size) sum += trans(ids[i], ids[i + 1])
                    if (j > i + 1) sum += trans(ids[j - 1], ids[j])
                    if (j + 1 < ids.size) sum += trans(ids[j], ids[j + 1])
                    return sum
                }
                val before = edgeSum()
                val tmp = ids[i]
                ids[i] = ids[j]
                ids[j] = tmp
                val delta = edgeSum() - before - 0.045 * (j - i).toDouble()
                ids[j] = ids[i]
                ids[i] = tmp
                if (delta > bestGain) {
                    best = j
                    bestGain = delta
                }
            }
            if (best != i) {
                val tmp = ids[i]
                ids[i] = ids[best]
                ids[best] = tmp
            }
        }
    }
}
