package com.docunest.camper.dictaphone

import org.json.JSONArray
import org.json.JSONObject

data class Span(val start: Long, val end: Long) {
    val length get() = end - start
}

/**
 * The retroactive filter. Audio is always spooled to disk; this decides what to keep.
 * Everything before [cursor] has been handled (exported or thrown away). Each speech span keeps
 * [padMs] of audio before and after it; overlapping windows merge into one recording. Audio that
 * is further than [padMs] from any speech is discarded. A long conversation is cut into parts of
 * [partMs], so a power cut never loses more than one part and files stay manageable.
 * Pure logic with absolute times in ms: tested in PlannerTest.
 */
class Planner(var padMs: Long, var cursor: Long, private val partMs: Long = 30 * 60_000L) {
    sealed class Action {
        data class Discard(val until: Long) : Action()
        /** [session]: start of the conversation this part belongs to (same for all its parts). */
        data class Export(val from: Long, val to: Long, val session: Long, val final: Boolean, val speech: List<Span>) : Action()
    }

    val speech = mutableListOf<Span>()
    var session: Long? = null; private set

    /** Adds or extends speech (spans closer than 1 s merge). Speech before the cursor is ignored. */
    fun addSpeech(s: Span) {
        if (s.end <= cursor - padMs) return
        val last = speech.lastOrNull()
        if (last != null && s.start <= last.end + 1000) speech[speech.size - 1] = Span(last.start, maxOf(last.end, s.end))
        else speech.add(s)
    }

    private fun windows(): List<Span> {
        val out = mutableListOf<Span>()
        for (s in speech) {
            val w = Span(s.start - padMs, s.end + padMs)
            val last = out.lastOrNull()
            if (last != null && w.start <= last.end) out[out.size - 1] = Span(last.start, maxOf(last.end, w.end)) else out.add(w)
        }
        return out.filter { it.end > cursor }
    }

    /** What to do now. [speechOpen]: someone is talking right now (the last span is still growing). */
    fun step(now: Long, speechOpen: Boolean = false): List<Action> {
        val out = mutableListOf<Action>()
        while (true) {
            val w = windows().firstOrNull()
            if (w == null) {
                val until = now - padMs
                if (until > cursor && !speechOpen) { out.add(Action.Discard(until)); cursor = until }
                break
            }
            if (w.start > cursor) { out.add(Action.Discard(w.start)); cursor = w.start; continue }
            val s = session ?: cursor.also { session = it }
            if (w.end <= now) {
                out.add(Action.Export(cursor, w.end, s, true, within(cursor, w.end)))
                cursor = w.end; session = null; continue
            }
            if (now - cursor >= partMs) {
                out.add(Action.Export(cursor, cursor + partMs, s, false, within(cursor, cursor + partMs)))
                cursor += partMs; continue
            }
            break
        }
        speech.removeAll { it.end + padMs <= cursor }
        return out
    }

    private fun within(a: Long, b: Long) = speech.filter { it.end > a && it.start < b }.map { Span(maxOf(it.start, a), minOf(it.end, b)) }

    fun json(): JSONObject = JSONObject().put("cursor", cursor).put("session", session ?: JSONObject.NULL)
        .put("speech", JSONArray(speech.map { JSONArray().put(it.start).put(it.end) }))

    fun restore(j: JSONObject) {
        cursor = j.optLong("cursor", cursor)
        session = if (j.isNull("session")) null else j.optLong("session")
        speech.clear()
        val a = j.optJSONArray("speech") ?: JSONArray()
        for (i in 0 until a.length()) a.getJSONArray(i).let { speech.add(Span(it.getLong(0), it.getLong(1))) }
    }
}

/**
 * Speech parts of one recording → clips for the transcriber: 0.5 s lead/tail, gaps under 2 s joined,
 * at most [maxMs] each (cut at the longest pause inside, else hard). Times relative to the recording.
 */
fun clipsFor(speech: List<Span>, from: Long, to: Long, maxMs: Long = 10 * 60_000L): List<Span> {
    val padded = speech.map { Span((it.start - 500).coerceAtLeast(from) - from, (it.end + 500).coerceAtMost(to) - from) }
        .filter { it.length > 0 }.sortedBy { it.start }
    val merged = mutableListOf<Span>()
    for (s in padded) {
        val last = merged.lastOrNull()
        if (last != null && s.start - last.end < 2000) merged[merged.size - 1] = Span(last.start, maxOf(last.end, s.end)) else merged.add(s)
    }
    val out = mutableListOf<Span>()
    for (s in merged) {
        var a = s.start
        while (s.end - a > maxMs) { out.add(Span(a, a + maxMs)); a += maxMs }
        if (s.end - a >= 300) out.add(Span(a, s.end))
    }
    return out
}
