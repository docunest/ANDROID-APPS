package com.docunest.dock.home

import org.json.JSONObject

/**
 * Where each YouTube video or playlist stopped (owner, 2026-12-29: "resume and play from start in bookmarks"). Key: the playlist when it was
 * played as one, else the video. Pure: tested.
 */
class VideoPos(json: String?) {
    private val all = runCatching { JSONObject(json ?: "{}") }.getOrDefault(JSONObject())

    /** True when something changed. [t] of [d] seconds. */
    fun at(id: String, list: String?, t: Int, d: Int, now: Long): Boolean {
        val key = list ?: id
        // Live, or only just started: what was remembered stays.
        if (d <= 0 || t < KEEP_FROM_S) return false
        // Watched to the end: nothing to resume. In a playlist the next video takes its place by itself.
        if (d - t < maxOf(15, d / 33)) { if (list != null || !all.has(key)) return false; all.remove(key); return true }
        all.put(key, JSONObject().put("v", id).put("t", t).put("d", d).put("at", now))
        while (all.length() > MAX) all.remove(all.keys().asSequence().minByOrNull { all.getJSONObject(it).optLong("at") }!!)
        return true
    }
    override fun toString() = all.toString()

    companion object { const val KEEP_FROM_S = 10; const val MAX = 200 }
}
