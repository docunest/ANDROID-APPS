package com.docunest.dock.home.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * What Claude is doing, line by line from its stream (owner, 2026-12-27: "streaming results case by case, not one very long
 * progress"): a place counts as found once MapPal has confirmed saving it, so the list never shows more than Explore has. Pure: tested.
 */
class ClaudeStream {
    private val found = LinkedHashMap<String, JSONObject>()
    private val sent = HashMap<String, JSONArray>()
    @Volatile var activity = "Starting"; private set
    /** Counts every confirmed save, also of a place saved again: Explore fetches when it moves. */
    @Volatile var saves = 0; private set

    @Synchronized fun found(): JSONArray = JSONArray().also { a -> found.values.forEach { a.put(it) } }

    /** One line of the stream; the final result object when this was it. */
    @Synchronized fun line(l: String): JSONObject? {
        val o = runCatching { JSONObject(l) }.getOrNull() ?: return null
        when (o.optString("type")) {
            "result" -> return o
            "system" -> if (o.optString("subtype") == "api_retry") activity = "Weak signal, trying again"
            "assistant" -> each(o) { if (it.optString("type") == "tool_use") tool(it) }
            "user" -> each(o) { if (it.optString("type") == "tool_result") saved(it) }
        }
        return null
    }

    private fun each(o: JSONObject, f: (JSONObject) -> Unit) {
        val c = o.optJSONObject("message")?.optJSONArray("content") ?: return
        for (i in 0 until c.length()) c.optJSONObject(i)?.let(f)
    }

    private fun tool(t: JSONObject) {
        val name = t.optString("name"); val inp = t.optJSONObject("input") ?: JSONObject()
        when {
            name == "WebSearch" -> activity = "Searching: " + inp.optString("query").take(80)
            name == "WebFetch" -> activity = "Reading " + inp.optString("url").substringAfter("://").substringBefore('/').removePrefix("www.")
            name.endsWith("explore_brief") -> activity = "Finding out what's missing around here"
            name.endsWith("explore_push") -> inp.optJSONArray("places")?.let { sent[t.optString("id")] = it; activity = "Saving ${it.length()} place${if (it.length() == 1) "" else "s"} to Explore" }
            name.startsWith("mcp__") -> activity = "Asking MapPal"
        }
    }

    private fun saved(r: JSONObject) {
        val places = sent.remove(r.optString("tool_use_id")) ?: return
        if (r.optBoolean("is_error")) return
        val parts = r.optJSONArray("content")
        val text = if (parts != null) (0 until parts.length()).joinToString("\n") { parts.optJSONObject(it)?.optString("text").orEmpty() } else r.optString("content")
        val o = runCatching { JSONObject(text) }.getOrNull()
        val no = HashSet<Int>()
        o?.optJSONArray("refused")?.let { x -> for (i in 0 until x.length()) x.optJSONObject(i)?.let { no += it.optInt("index", -1) } }
        Regex("REFUSED #(\\d+)").findAll(o?.optString("text") ?: text).forEach { no += it.groupValues[1].toInt() }
        if (o == null && !text.contains("Saved ")) return
        for (i in 0 until places.length()) {
            val p = places.optJSONObject(i) ?: continue
            if (i in no || p.optBoolean("closed_for_good")) continue
            val lat = p.optDouble("lat"); val lng = p.optDouble("lng"); if (lat.isNaN() || lng.isNaN()) continue
            val id = p.optString("osm").ifEmpty { "%s %.3f %.3f".format(java.util.Locale.US, p.optString("name").lowercase(), lat, lng) }
            val out = JSONObject().put("id", id).put("title", p.optString("name")).put("lat", lat).put("lng", lng).put("tab", p.optString("category")).put("kind", p.optString("kind")).put("cc", p.optString("country", "es").lowercase())
            for (k in listOf("summary", "rating", "access_note")) if (!p.isNull(k)) out.put(k, p.get(k))
            if (!p.isNull("opening_hours")) out.put("hours", p.optString("opening_hours"))
            p.optJSONArray("exceptions")?.takeIf { it.length() > 0 }?.let { out.put("exceptions", it) }
            found.remove(id); found[id] = out; saves++
        }
    }
}
