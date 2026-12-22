package com.docunest.dock.home

import android.content.Context
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/** Which offline files a trip needs. Pure, tested. */
object OfflineRule {
    class Item(val path: String, val bytes: Long, val s: Double, val w: Double, val n: Double, val e: Double) {
        fun has(la: Double, lo: Double) = la in s..n && lo in w..e
        val area get() = (n - s) * (e - w)
    }

    /**
     * For each point the smallest region that has it, unless an installed one does already. Boxes of neighbours
     * overlap, so near a border the second smallest is taken as well.
     */
    fun needed(all: List<Item>, points: List<Pair<Double, Double>>): List<Item> {
        val out = LinkedHashSet<Item>()
        for ((la, lo) in points) out += all.filter { it.has(la, lo) }.sortedBy { it.area }.take(2)
        return out.toList()
    }

    /** What to do about [missing] files: get them, ask first (the iPhone's data), or wait. */
    enum class Act { NONE, GET, ASK, WAIT }
    fun act(missing: Boolean, online: Boolean, starlink: Boolean, agreed: Boolean, refused: Boolean) = when {
        !missing -> Act.NONE
        !online -> Act.WAIT
        starlink || agreed -> Act.GET
        refused -> Act.WAIT
        else -> Act.ASK
    }
}

/**
 * Offline map files, one per region (mapsforge.org, made from OpenStreetMap). On Starlink they come by themselves:
 * first where the car is and where it goes, then the rest of Spain and Portugal. On any other network (the iPhone's
 * data) only after a yes. Downloads resume: the car is switched off in the middle all the time.
 */
class OfflineMaps(private val context: Context) {
    private val base = "https://download.mapsforge.org/maps/v5/europe/"
    val dir = File(context.filesDir, "maps").apply { mkdirs() }
    private val sp = context.getSharedPreferences("offlineMaps", Context.MODE_PRIVATE)
    private val all: List<OfflineRule.Item> by lazy {
        val a = JSONArray(context.assets.open("offline-maps.json").bufferedReader().readText())
        (0 until a.length()).map { a.getJSONArray(it) }.map { OfflineRule.Item(it.getString(0), it.getLong(1), it.getDouble(2), it.getDouble(3), it.getDouble(4), it.getDouble(5)) }
    }
    private fun file(i: OfflineRule.Item) = File(dir, i.path.replace('/', '-'))
    fun installed(): List<File> = dir.listFiles { f -> f.name.endsWith(".map") }.orEmpty().toList()

    @Volatile private var busy = false
    @Volatile private var current: OfflineRule.Item? = null
    @Volatile private var pct = 0
    @Volatile private var error: String? = null
    @Volatile private var agreedUntil = 0L
    @Volatile private var retryAt = 0L
    @Volatile var state = JSONObject(); private set
    /** The set of files changed. */
    @Volatile var onChange: (() -> Unit)? = null
    private var online = false; private var starlink = false

    /** The owner's answer on the iPhone's network: yes = these files now, no = not again for a day. */
    fun answer(yes: Boolean) { if (yes) { agreedUntil = System.currentTimeMillis() + 3 * 3_600_000L; retryAt = 0 } else sp.edit().putLong("refused", System.currentTimeMillis()).apply() }

    /** Every few seconds: [ends] = the car and the destination, [way] = points of the route ahead (Starlink only). */
    fun tick(ends: List<Pair<Double, Double>>, way: List<Pair<Double, Double>>, online: Boolean, ssid: String?) {
        this.online = online; starlink = ssid?.contains("starlink", ignoreCase = true) == true
        val now = System.currentTimeMillis()
        val need = OfflineRule.needed(all, if (starlink) ends + way else ends).filter { !file(it).exists() }
        val rest = if (starlink && need.isEmpty()) all.filter { (it.path.startsWith("spain/") || it.path == "portugal.map") && !file(it).exists() }.sortedBy { it.bytes } else emptyList()
        val act = OfflineRule.act(need.isNotEmpty() || rest.isNotEmpty(), online, starlink, now < agreedUntil, now - sp.getLong("refused", 0) < 24 * 3_600_000L)
        state = JSONObject().put("act", act.name.lowercase()).put("needMb", need.sumOf { it.bytes } / 1_000_000).put("need", JSONArray(need.map { name(it) }))
            .put("have", installed().size).put("now", current?.let { name(it) } ?: JSONObject.NULL).put("pct", pct).put("error", error ?: JSONObject.NULL)
        val next = need.firstOrNull() ?: rest.firstOrNull() ?: return
        if (act != OfflineRule.Act.GET || busy || now < retryAt) return
        busy = true
        Thread {
            try { get(next); error = null } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName; retryAt = System.currentTimeMillis() + 60_000L; HomeLog.add("MAPS", "${next.path}: $error") }
            current = null; pct = 0; busy = false
        }.start()
    }
    private fun name(i: OfflineRule.Item) = i.path.substringAfter('/').removeSuffix(".map").split('-').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

    private fun get(i: OfflineRule.Item) {
        val f = file(i); val part = File(f.path + ".part")
        // The radio's recordings and the system need room too.
        if (StatFs(dir.path).availableBytes < i.bytes - part.length() + 1_500_000_000L) throw IOException("not enough space for ${name(i)} (${i.bytes / 1_000_000} MB)")
        current = i
        val c = URL(base + i.path).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 30_000; c.setRequestProperty("User-Agent", "DockCarHome/${BuildConfig.VERSION_NAME}")
        // Another version of the file since the first part: begin again (If-Range).
        val tag = File(part.path + ".tag"); val from = if (tag.exists()) part.length() else 0L
        if (from > 0) { c.setRequestProperty("Range", "bytes=$from-"); c.setRequestProperty("If-Range", tag.readText()) }
        try {
            val code = c.responseCode
            if (code != 200 && code != 206) { if (code == 416) part.delete(); throw IOException("HTTP $code") }
            val start = if (code == 206) from else 0L
            val total = start + c.contentLengthLong
            c.getHeaderField("Last-Modified")?.let { tag.writeText(it) }
            RandomAccessFile(part, "rw").use { out ->
                out.setLength(start); out.seek(start)
                val buf = ByteArray(1 shl 16); var done = start
                c.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n; pct = (done * 100 / total).toInt()
                        // Off Starlink in the middle: stop at once, the iPhone's data is not for this.
                        if (!starlink && System.currentTimeMillis() > agreedUntil) throw IOException("waits for Starlink")
                    }
                }
                if (done != total) throw IOException("broke off at $pct %")
            }
            val magic = part.inputStream().use { s -> ByteArray(20).also { s.read(it) } }
            if (String(magic) != "mapsforge binary OSM") { part.delete(); throw IOException("damaged file") }
            if (!part.renameTo(f)) throw IOException("can't store ${f.name}")
            tag.delete()
            HomeLog.add("MAPS", "${name(i)} is on the unit (${total / 1_000_000} MB)")
            onChange?.invoke()
        } finally { c.disconnect() }
    }
}
