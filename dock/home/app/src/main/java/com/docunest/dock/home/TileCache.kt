package com.docunest.dock.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * OpenStreetMap tiles for Car home's own maps (trip, Explore, What's here, weather), kept on the
 * unit so the maps work in dead zones. Every tile shown is stored (30 days fresh, served stale when
 * offline, 300 MB cap, oldest out). On unmetered Wi-Fi it also fetches, once per trip, the few tiles
 * the trip map will show for the route and around the destination — tiles that will be looked at,
 * as OSM's tile policy asks; no bulk area downloads.
 */
object TileCache {
    private const val FRESH_MS = 30L * 24 * 3600_000L
    private const val CAP_BYTES = 300L * 1024 * 1024
    private val rx = Regex("^https://tile\\.openstreetmap\\.org/(\\d+)/(\\d+)/(\\d+)\\.png(?:\\?.*)?$")
    @Volatile private var ua = "DockCarHome"
    /** False when Dock's internet check failed. */
    @Volatile var online = true
    @Volatile private var dir: File? = null
    @Volatile private var lastPrune = 0L
    @Volatile private var prefetchedFor = ""

    /**
     * OSM answers a browser-style (WebView) User-Agent with an "Access blocked" picture, as HTTP 200
     * with an `x-blocked` header: tiles are fetched here with a plain app identity, and a blocked
     * answer is never stored.
     */

    fun init(context: Context, @Suppress("UNUSED_PARAMETER") webUserAgent: String) {
        ua = "DockCarHome/${BuildConfig.VERSION_NAME} (+https://github.com/docunest/ANDROID-APPS)"
        dir = File(context.cacheDir.parentFile, "tiles").apply { mkdirs() } // not cacheDir: Android may wipe that
        // Once: everything stored before was fetched with the browser identity (blocked pictures): start clean.
        val sp = context.getSharedPreferences("tiles", Context.MODE_PRIVATE)
        if (!sp.getBoolean("wipedBlocked", false)) {
            dir?.listFiles()?.forEach { it.deleteRecursively() }
            sp.edit().putBoolean("wipedBlocked", true).apply()
        }
    }

    /** For WebViewClient.shouldInterceptRequest: a stored or fetched tile, or null (not an OSM tile). */
    fun intercept(url: String): WebResourceResponse? {
        val m = rx.find(url) ?: return null
        val (z, x, y) = m.destructured
        val f = file(z.toInt(), x.toInt(), y.toInt()) ?: return null
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < FRESH_MS
        // Without internet no waiting for a timeout on every tile: the stored one, else drawn from the offline map.
        val bytes = if (fresh) f.readBytes() else (if (online) fetch(url, f) else null) ?: f.takeIf { it.exists() }?.readBytes()
            ?: OfflineTiles.png(z.toInt(), x.toInt(), y.toInt()) ?: return null
        return WebResourceResponse("image/png", null, ByteArrayInputStream(TilePaint.dark(bytes)))
    }

    private fun file(z: Int, x: Int, y: Int): File? = dir?.let { File(it, "$z/$x/$y.png") }

    private fun fetch(url: String, f: File): ByteArray? = runCatching { fetchOrThrow(url, f) }.getOrNull()

    private fun fetchOrThrow(url: String, f: File): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", ua)
        c.connectTimeout = 6000
        c.readTimeout = 10000
        val blocked = c.getHeaderField("x-blocked")
        val b = try { if (c.responseCode == 200 && blocked == null) c.inputStream.readBytes() else null } finally { c.disconnect() }
        if (blocked != null) { HomeLog.add("TILES", "OSM blocked a tile: $blocked"); return null }
        if (b != null && b.isNotEmpty()) {
            f.parentFile?.mkdirs()
            f.writeBytes(b)
            pruneSometimes()
        }
        return b
    }

    private fun pruneSometimes() {
        val now = System.currentTimeMillis()
        if (now - lastPrune < 10 * 60_000L) return
        lastPrune = now
        Thread {
            val all = dir?.walkTopDown()?.filter { it.isFile }?.toList().orEmpty()
            var total = all.sumOf { it.length() }
            if (total <= CAP_BYTES) return@Thread
            for (f in all.sortedBy { it.lastModified() }) { if (total <= CAP_BYTES * 9 / 10) break; total -= f.length(); f.delete() }
        }.start()
    }

    fun xTile(lon: Double, z: Int) = floor((lon + 180) / 360 * (1 shl z)).toInt()
    fun yTile(lat: Double, z: Int): Int {
        val r = Math.toRadians(lat)
        return floor((1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * (1 shl z)).toInt()
    }

    /** The tiles of a [z]-level view covering lat/lon box + a margin of one tile. Pure: tested. */
    fun tilesFor(s: Double, w: Double, n: Double, e: Double, z: Int): List<Triple<Int, Int, Int>> {
        val x0 = xTile(w, z) - 1; val x1 = xTile(e, z) + 1; val y0 = yTile(n, z) - 1; val y1 = yTile(s, z) + 1
        val out = ArrayList<Triple<Int, Int, Int>>()
        for (x in x0..x1) for (y in y0..y1) if (y >= 0 && y < (1 shl z)) out += Triple(z, ((x % (1 shl z)) + (1 shl z)) % (1 shl z), y)
        return out
    }

    /**
     * Once per destination, on unmetered Wi-Fi only: the route at the zoom that fits it (what the trip
     * map shows) and one closer, plus the destination's surroundings. At most [max] tiles.
     */
    fun prefetchTrip(context: Context, route: List<Pair<Double, Double>>, dest: Pair<Double, Double>, max: Int = 150) {
        val key = "%.3f,%.3f".format(dest.first, dest.second)
        if (key == prefetchedFor || route.size < 2 || !unmetered(context)) return
        prefetchedFor = key
        Thread {
            val s = route.minOf { it.first }; val n = route.maxOf { it.first }; val w = route.minOf { it.second }; val e = route.maxOf { it.second }
            var z = 14
            while (z > 3 && (xTile(e, z) - xTile(w, z) > 6 || yTile(s, z) - yTile(n, z) > 3)) z--
            z = (z - 1).coerceAtLeast(3) // the maps use one level less, twice as large
            val want = LinkedHashSet<Triple<Int, Int, Int>>()
            want += tilesFor(s, w, n, e, z)
            // One level closer, only along the route (not the whole box).
            route.forEach { (la, lo) -> want += Triple(z + 1, xTile(lo, z + 1), yTile(la, z + 1)) }
            for (zz in 11..14) want += tilesFor(dest.first, dest.second, dest.first, dest.second, zz)
            var got = 0
            for ((tz, tx, ty) in want.take(max)) {
                val f = file(tz, tx, ty) ?: break
                if (f.exists() && System.currentTimeMillis() - f.lastModified() < FRESH_MS) continue
                if (fetch("https://tile.openstreetmap.org/$tz/$tx/$ty.png", f) != null) got++
                Thread.sleep(150) // gentle on the tile servers
            }
            HomeLog.add("TILES", "trip map ready offline: $got new tiles (${want.size.coerceAtMost(max)} wanted)")
        }.start()
    }

    private fun unmetered(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return false
        @Suppress("DEPRECATION")
        val ssid = runCatching { (context.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager).connectionInfo.ssid.orEmpty() }.getOrDefault("")
        return !ssid.contains("iPhone", ignoreCase = true)
    }
}
