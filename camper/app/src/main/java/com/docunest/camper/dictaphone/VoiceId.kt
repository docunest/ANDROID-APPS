package com.docunest.camper.dictaphone

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

/**
 * "Is this one of us?" — family voice profiles and the rules that sort speech into family and other
 * (TV, radio, neighbours). A profile is the average voice fingerprint (CAM++ embedding, 512 numbers) of
 * ~20 s of one person reading aloud on the Z1. Pure logic; the fingerprints come from [Speakers].
 *
 * Checked on synthetic room audio (reverb + noise): own voice 0.66–0.84, other voices ≤ 0.26.
 * [THRESHOLD] sits well below "own voice", so a tired, far or whispering family member still counts;
 * what is judged "other" is not deleted at once (7 days in maybe/), so a miss can be recovered.
 */
object VoiceId {
    const val THRESHOLD = 0.45
    const val WINDOW_MS = 3000L
    private const val MIN_MS = 1500L
    private const val EVERY_MS = 6000L
    private const val MAX_WINDOWS = 12

    fun normalize(e: FloatArray): FloatArray {
        val n = sqrt(e.sumOf { (it * it).toDouble() }).toFloat()
        return if (n > 0) FloatArray(e.size) { e[it] / n } else e
    }

    fun cosine(a: FloatArray, b: FloatArray): Double {
        var s = 0.0
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    fun mean(list: List<FloatArray>): FloatArray {
        val m = FloatArray(list.first().size)
        for (e in list) for (i in m.indices) m[i] += e[i]
        return normalize(m)
    }

    /** Where to take fingerprints in a clip of [lengthMs]: 3 s windows spread over it (≤ 12). Empty if too short. */
    fun windows(lengthMs: Long): List<Span> {
        if (lengthMs < MIN_MS) return emptyList()
        if (lengthMs <= WINDOW_MS) return listOf(Span(0, lengthMs))
        val n = ((lengthMs + EVERY_MS - 1) / EVERY_MS).toInt().coerceIn(1, MAX_WINDOWS)
        val room = lengthMs - WINDOW_MS
        return (0 until n).map { i -> val a = if (n == 1) room / 2 else room * i / (n - 1); Span(a, a + WINDOW_MS) }
    }

    data class Verdict(val family: Boolean, val voice: String?, val score: Double, val checked: Int)

    /**
     * A clip is family if any of its windows matches a profile (TV and family often talk over each
     * other). No profiles, or a clip too short to judge → family (never lose speech by guessing).
     */
    fun judge(fingerprints: List<FloatArray>, voices: List<Voice>): Verdict {
        if (voices.isEmpty() || fingerprints.isEmpty()) return Verdict(true, null, 0.0, fingerprints.size)
        var best = -1.0; val hits = mutableMapOf<String, Int>()
        for (f in fingerprints) {
            val (name, score) = voices.map { it.name to cosine(f, it.embedding) }.maxBy { it.second }
            if (score > best) best = score
            if (score >= THRESHOLD) hits[name] = (hits[name] ?: 0) + 1
        }
        val voice = hits.maxByOrNull { it.value }?.key
        return Verdict(voice != null, voice, best, fingerprints.size)
    }
}

class Voice(val name: String, val embedding: FloatArray, val seconds: Double, val added: Long) {
    fun json(): JSONObject = JSONObject().put("name", name).put("seconds", seconds).put("added", added)
        .put("embedding", JSONArray(embedding.map { it.toDouble() }))

    companion object {
        fun from(j: JSONObject): Voice {
            val a = j.getJSONArray("embedding")
            return Voice(j.getString("name"), FloatArray(a.length()) { a.getDouble(it).toFloat() }, j.optDouble("seconds"), j.optLong("added"))
        }

        /** Names are the account (docunest §5): trimmed, 1–24 characters, letters/digits/space/-. */
        fun cleanName(s: String): String? = s.trim().replace(Regex("\\s+"), " ")
            .takeIf { it.length in 1..24 && it.all { c -> c.isLetterOrDigit() || c == ' ' || c == '-' } }
    }
}
