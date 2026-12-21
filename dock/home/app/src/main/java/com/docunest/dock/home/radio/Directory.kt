package com.docunest.dock.home.radio

import android.content.Context
import com.docunest.dock.home.HomeLog
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Real stations from radio-browser.info (free, no account), per section, cached on the unit for
 * dead zones (refreshed daily when there's signal):
 *  - Lithuanian: country LT (the first-run default plays Vilnius stations from it)
 *  - Local: stations within ~60 km of the car (directory coordinates), else the car's country
 *  - Global: pop, dance and rock by votes
 */
class Directory(private val context: Context, private val userAgent: String) {
    private val dir = File(context.filesDir, "radio/dir").apply { mkdirs() }
    /** Stream URLs that failed as an upgrade: never picked as "best" again ([Quality.upgradeStreams]). */
    @Volatile var bad: () -> Set<String> = { emptySet() }
    private val servers = listOf("de1.api.radio-browser.info", "fi1.api.radio-browser.info", "at1.api.radio-browser.info", "nl1.api.radio-browser.info")

    fun lithuanian(): List<Station> = cached("lt", DAY) { query("countrycode=LT&hidebroken=true&order=clickcount&reverse=true&limit=300") }

    /** The first-run default: stations from Vilnius (directory state/town), else all of LT. */
    fun vilnius(): List<Station> = lithuanian().filter { (it.state + " " + it.name).lowercase().contains("vilni") }.ifEmpty { lithuanian() }

    fun local(lat: Double?, lon: Double?): List<Station> {
        if (lat == null || lon == null) return cachedOnly("local")
        val key = "local_%.1f_%.1f".format(java.util.Locale.US, lat, lon)
        return cached(key, DAY) {
            val near = query("geo_lat=$lat&geo_long=$lon&geo_distance=60000&has_geo_info=true&hidebroken=true&order=clickcount&reverse=true&limit=150")
            near.ifEmpty {
                val cc = runCatching {
                    @Suppress("DEPRECATION")
                    android.location.Geocoder(context).getFromLocation(lat, lon, 1)?.firstOrNull()?.countryCode
                }.getOrNull()
                if (cc != null) query("countrycode=$cc&hidebroken=true&order=clickcount&reverse=true&limit=150") else emptyList()
            }.also { File(dir, "local.json").writeText(JSONArray(it.map { s -> s.toJson() }).toString()) }
        }
    }

    fun global(): List<Station> = cached("global", DAY) {
        listOf("pop", "dance", "rock").flatMap { query("tag=${URLEncoder.encode(it, "UTF-8")}&hidebroken=true&order=votes&reverse=true&limit=80") }.distinctBy { it.id }
    }

    /** Search by name (Explore of stations; not used while driving). */
    fun byIds(ids: Collection<String>): List<Station> {
        val all = (lithuanian() + cachedOnly("global") + cachedOnly("local")).associateBy { it.id }
        return ids.mapNotNull { all[it] }
    }

    private fun cached(key: String, maxAgeMs: Long, fetch: () -> List<Station>): List<Station> {
        val f = File(dir, "$key.json")
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < maxAgeMs) return best(read(f))
        return best(runCatching { fetch() }.onFailure { HomeLog.add("RADIO", "directory $key: ${it.javaClass.simpleName} ${it.message}") }
            .getOrNull()?.takeIf { it.isNotEmpty() }?.also { list -> f.writeText(JSONArray(list.map { it.toJson() }).toString()) }
            ?: read(f))
    }

    private fun cachedOnly(key: String) = best(read(File(dir, "$key.json")))

    /** Each entry plays the best stream listed for the same station (owner: good quality). */
    private fun best(list: List<Station>) = Quality.upgradeStreams(list, bad())

    private fun read(f: File): List<Station> = runCatching {
        val a = JSONArray(f.readText()); (0 until a.length()).map { Station.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun query(q: String): List<Station> {
        var last: Exception? = null
        for (host in servers) {
            try {
                val c = URL("https://$host/json/stations/search?$q").openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", userAgent)
                c.connectTimeout = 8000
                c.readTimeout = 15000
                val text = try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
                val a = JSONArray(text)
                return (0 until a.length()).mapNotNull { Station.fromDirectory(a.getJSONObject(it)) }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: java.io.IOException("no directory server")
    }

    companion object { const val DAY = 24 * 60 * 60_000L }
}
