package com.docunest.dock.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * "What's here" (SPEC §2): what is around the car right now — museums, factories, castles,
 * military sites, landmarks — each with a short plain explanation, for a curious kid. Source:
 * Wikipedia's free geosearch (no key) with each article's first sentences; the last answer is
 * kept for dead zones. Only the rounded position (~1 km) leaves the car.
 */
object WhatsHere {
    @Volatile private var last: Triple<Double, Double, String>? = null

    fun around(context: Context, lat: Double, lon: Double, ua: String): String {
        last?.let { (la, lo, json) -> if (Trip.distanceM(la, lo, lat, lon) < 700) return json }
        val file = File(context.filesDir, "whatshere.json")
        val json = runCatching { fetch(lat, lon, ua) }.onFailure { HomeLog.add("HERE", "wikipedia: ${it.javaClass.simpleName}") }.getOrNull()
        if (json != null) {
            HomeLog.add("HERE", "${JSONArray(json).length()} places around ${"%.2f,%.2f".format(java.util.Locale.US, lat, lon)}")
            last = Triple(lat, lon, json)
            file.writeText(JSONObject().put("lat", lat).put("lon", lon).put("at", System.currentTimeMillis()).put("items", JSONArray(json)).toString())
            return json
        }
        // Offline: what was found last time, if it was near.
        return runCatching {
            val o = JSONObject(file.readText())
            if (Trip.distanceM(o.getDouble("lat"), o.getDouble("lon"), lat, lon) < 30_000) o.getJSONArray("items").toString() else "[]"
        }.getOrDefault("[]")
    }

    private fun fetch(lat: Double, lon: Double, ua: String): String {
        val c = "%.3f|%.3f".format(java.util.Locale.US, lat, lon)
        val url = "https://en.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&generator=geosearch" +
            "&ggscoord=${java.net.URLEncoder.encode(c, "UTF-8")}&ggsradius=10000&ggslimit=20&colimit=20" +
            "&prop=coordinates%7Cextracts%7Cdescription%7Cpageimages&exintro=1&explaintext=1&exsentences=2&exlimit=20" +
            "&piprop=thumbnail&pithumbsize=360&pilimit=20"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", ua)
        conn.connectTimeout = 8000
        conn.readTimeout = 15000
        val text = try { conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
        val pages = JSONObject(text).optJSONObject("query")?.optJSONArray("pages") ?: return "[]"
        val out = ArrayList<JSONObject>()
        for (i in 0 until pages.length()) {
            val p = pages.getJSONObject(i)
            val co = p.optJSONArray("coordinates")?.optJSONObject(0) ?: continue
            val extract = p.optString("extract").trim()
            if (extract.isEmpty()) continue
            val d = Trip.distanceM(lat, lon, co.getDouble("lat"), co.getDouble("lon"))
            out += JSONObject().put("title", p.optString("title")).put("what", p.optString("description"))
                .put("text", short(extract)).put("img", p.optJSONObject("thumbnail")?.optString("source") ?: "").put("lat", co.getDouble("lat")).put("lon", co.getDouble("lon")).put("m", d.toInt())
        }
        return JSONArray(out.sortedBy { it.getInt("m") }.take(25)).toString()
    }

    /** Glanceable: the first sentence, at most ~220 characters, without the pronunciation in brackets. */
    private fun short(t: String): String {
        val clean = t.replace(Regex("\\s*\\([^)]*\\)"), "").replace(Regex("\\s+"), " ").trim()
        val first = Regex("^(.{40,}?[.!?])\\s").find(clean)?.groupValues?.get(1) ?: clean
        return if (first.length <= 220) first else first.take(217).substringBeforeLast(' ') + "…"
    }
}
