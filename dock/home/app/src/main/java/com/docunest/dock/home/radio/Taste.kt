package com.docunest.dock.home.radio

import org.json.JSONArray
import org.json.JSONObject

/** A station from the free radio-browser.info directory (no account). */
data class Station(
    val id: String,
    val name: String,
    val url: String,
    val countryCode: String,
    val state: String,
    val language: String,
    val tags: List<String>,
    val codec: String,
    val bitrate: Int,
    val votes: Int,
    val clicks: Int,
    val lat: Double?,
    val lon: Double?,
    /** The stream listed for this entry when a better one plays instead ([Quality]); used if the better one fails. */
    val alt: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("url", url).put("cc", countryCode).put("state", state)
        .put("lang", language).put("tags", JSONArray(tags)).put("codec", codec).put("br", bitrate).put("votes", votes).put("clicks", clicks)
        .put("lat", lat ?: JSONObject.NULL).put("lon", lon ?: JSONObject.NULL).put("alt", alt)

    /** One short line for the list: genre · town. */
    fun info(): String = listOf(tags.take(2).joinToString(" · ") { it.replaceFirstChar(Char::uppercase) }, state.ifBlank { countryCode })
        .filter { it.isNotBlank() }.joinToString(" · ")

    companion object {
        fun fromJson(o: JSONObject) = Station(
            o.getString("id"), o.getString("name"), o.getString("url"), o.optString("cc"), o.optString("state"), o.optString("lang"),
            o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(), o.optString("codec"), o.optInt("br"),
            o.optInt("votes"), o.optInt("clicks"), if (o.isNull("lat")) null else o.optDouble("lat"), if (o.isNull("lon")) null else o.optDouble("lon"),
            o.optString("alt"),
        )

        /** radio-browser.info's own JSON. */
        fun fromDirectory(o: JSONObject): Station? {
            val url = o.optString("url_resolved").ifBlank { o.optString("url") }
            if (!url.startsWith("http")) return null
            val name = o.optString("name").trim().ifBlank { return null }
            return Station(
                o.optString("stationuuid"), name, url, o.optString("countrycode").uppercase(), o.optString("state").trim(),
                o.optString("language").lowercase(), o.optString("tags").lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() },
                o.optString("codec").lowercase(), o.optInt("bitrate"), o.optInt("votes"), o.optInt("clickcount"),
                o.optDouble("geo_lat").takeIf { !it.isNaN() && o.has("geo_lat") && !o.isNull("geo_lat") },
                o.optDouble("geo_long").takeIf { !it.isNaN() && o.has("geo_long") && !o.isNull("geo_long") },
            )
        }
    }
}

/**
 * What the owner likes (SPEC §10): pop, dance and rock to start with, then learned from what is
 * kept (3+ min), favourited, repeated, skipped early or blocked — by station and by genre tag.
 * Pure: tested without a device. [Radio] feeds it and saves it.
 */
class Taste {
    /** Learned points per tag and per station id (+ kept/favourite, − skipped). */
    // Changed on the radio's thread, read by the page's once a second: concurrent collections (no crash mid-change).
    val tagScore: MutableMap<String, Double> = java.util.concurrent.ConcurrentHashMap()
    val stationScore: MutableMap<String, Double> = java.util.concurrent.ConcurrentHashMap()
    val favourites: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    val blockedStations: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** Minutes listened per station id: "most played" in the radio's source menu. */
    val listenMin: MutableMap<String, Double> = java.util.concurrent.ConcurrentHashMap()
    /** Whole kinds: "lang:russian", "cc:RU". */
    val blockedKinds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun isBlocked(s: Station): Boolean =
        s.id in blockedStations || "cc:${s.countryCode}" in blockedKinds ||
            s.language.split(',').map { it.trim() }.any { it.isNotEmpty() && "lang:$it" in blockedKinds }

    fun score(s: Station): Double {
        var x = 0.0
        if (s.tags.any { it in START_TAGS }) x += 3.0
        x += s.tags.sumOf { tagScore[it] ?: 0.0 } * 0.5
        x += stationScore[s.id] ?: 0.0
        if (s.id in favourites) x += 10.0
        if (!isMusic(s)) x -= 6.0
        x += kotlin.math.ln(1.0 + s.votes) * 0.3 + kotlin.math.ln(1.0 + s.clicks) * 0.2
        if (s.bitrate in 1..63) x -= 1.0
        return x
    }

    /** Listened [ms] then moved on: kept (≥ 3 min) is a like, changed early is a "not this kind". */
    fun heard(s: Station, ms: Long, skipped: Boolean) {
        when {
            ms >= KEEP_MS -> { bump(s, 1.0) }
            skipped && ms < KEEP_MS -> { bump(s, -0.5) }
        }
    }

    fun listened(s: Station, ms: Long) {
        if (ms <= 0 || ms > 12 * 3_600_000L) return
        listenMin[s.id] = (listenMin[s.id] ?: 0.0) + ms / 60_000.0
    }

    /** The most listened of [list], most first (only stations heard for a minute or more). */
    fun mostPlayed(list: List<Station>, n: Int): List<Station> =
        list.filter { (listenMin[it.id] ?: 0.0) >= 1.0 }.distinctBy { it.id }.sortedByDescending { listenMin[it.id] ?: 0.0 }.take(n)

    fun favourite(s: Station, on: Boolean) {
        if (on) { favourites += s.id; bump(s, 2.0) } else favourites -= s.id
    }

    fun block(s: Station) {
        blockedStations += s.id
        favourites -= s.id
        bump(s, -2.0)
    }

    private fun bump(s: Station, by: Double) {
        stationScore[s.id] = (stationScore[s.id] ?: 0.0) + by
        s.tags.forEach { tagScore[it] = (tagScore[it] ?: 0.0) + by / maxOf(1, s.tags.size) }
    }

    fun rank(list: List<Station>): List<Station> = list.filterNot(::isBlocked).distinctBy { it.id }.sortedByDescending(::score)

    fun toJson(): JSONObject = JSONObject()
        .put("tags", JSONObject(tagScore as Map<*, *>)).put("stations", JSONObject(stationScore as Map<*, *>))
        .put("favs", JSONArray(favourites.toList())).put("blocked", JSONArray(blockedStations.toList())).put("kinds", JSONArray(blockedKinds.toList()))
        .put("listen", JSONObject(listenMin as Map<*, *>))

    companion object {
        const val KEEP_MS = 3 * 60_000L
        /** Owner's taste before anything is learned. */
        val START_TAGS = setOf("pop", "dance", "rock", "hits", "top 40", "top40", "pop rock", "dance pop", "eurodance", "edm", "classic rock")
        /** Talk ages fast: not kept, not suggested first. */
        private val TALK = setOf("news", "talk", "sport", "sports", "information", "politics", "religion", "christian", "catholic", "traffic", "public radio", "comedy")

        fun isMusic(s: Station) = s.tags.none { it in TALK }

        fun fromJson(o: JSONObject?): Taste = Taste().apply {
            if (o == null) return@apply
            o.optJSONObject("tags")?.let { t -> t.keys().forEach { tagScore[it] = t.optDouble(it) } }
            o.optJSONObject("stations")?.let { t -> t.keys().forEach { stationScore[it] = t.optDouble(it) } }
            o.optJSONArray("favs")?.let { a -> (0 until a.length()).forEach { favourites += a.getString(it) } }
            o.optJSONArray("blocked")?.let { a -> (0 until a.length()).forEach { blockedStations += a.getString(it) } }
            o.optJSONArray("kinds")?.let { a -> (0 until a.length()).forEach { blockedKinds += a.getString(it) } }
            o.optJSONObject("listen")?.let { t -> t.keys().forEach { listenMin[it] = t.optDouble(it) } }
        }
    }
}

/** The offline library's rules (SPEC §11). Pure, tested. */
object LibraryRule {
    data class Rec(val file: String, val bytes: Long, val at: Long)

    /** A song is kept when it played 3+ minutes and the station plays music. */
    fun keep(listenedMs: Long, music: Boolean) = music && listenedMs >= Taste.KEEP_MS

    /** Over [capBytes]: the oldest go first, so the most recent recordings win. */
    fun evict(recs: List<Rec>, capBytes: Long): List<Rec> {
        var total = recs.sumOf { it.bytes }
        val out = ArrayList<Rec>()
        for (r in recs.sortedBy { it.at }) {
            if (total <= capBytes) break
            out += r
            total -= r.bytes
        }
        return out
    }

    /** "Artist - Title" from ICY's StreamTitle='…'; null when the station sends none. */
    fun streamTitle(meta: String): String? =
        Regex("StreamTitle='(.*?)';", RegexOption.DOT_MATCHES_ALL).find(meta)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it != "-" }
}
