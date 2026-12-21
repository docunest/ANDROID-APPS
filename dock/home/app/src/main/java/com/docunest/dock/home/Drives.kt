package com.docunest.dock.home

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every drive, kept for good (owner, 2026-12-20: "always draw my past drives"). The travel map draws
 * them: bright green since this start of the head unit, dark green earlier today, light green every
 * other day and the imported FindPenguins trips; blue is what's left of the route (the page).
 *
 *  - Today: one CSV per local day (`t,lat,lon`), a point every 30 m or more (no GPS leaps).
 *  - Older days and imports: one file of encoded polylines each (`<key>.poly`), segments split by
 *    spaces. Older CSVs are turned into these at start.
 *  - Backed up to MapPal (`/api/dock/drives`, one row per day, newest wins) and pulled back after a
 *    reinstall; imports ("fp:<trip>") arrive the same way.
 */
object Drives {
    data class P(val t: Long, val lat: Double, val lon: Double)

    private lateinit var dir: File
    private val today = ArrayList<P>()
    private var day = ""
    private val past = LinkedHashMap<String, String>() // key → encoded segments
    private val meta = JSONObject() // key → {at: local change, up: uploaded change}
    @Volatile var pastVer = 0
        private set
    @Volatile var todayVer = 0
        private set
    private var todayChangedAt = 0L
    private var todayDirty = false
    val bootAt: Long get() = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    @Synchronized
    fun init(context: Context, seed: List<Trip.Fix>) {
        if (::dir.isInitialized) return
        dir = File(context.filesDir, "drives").apply { mkdirs() }
        runCatching { File(dir, "meta.json").takeIf { it.exists() }?.readText()?.let { JSONObject(it) } }.getOrNull()?.let { m -> m.keys().forEach { meta.put(it, m.get(it)) } }
        day = dayOf(System.currentTimeMillis())
        val fresh = dir.listFiles().orEmpty().none { it.name.endsWith(".csv") || it.name.endsWith(".poly") }
        // First run: the current trip Car home already has becomes the first recorded drive.
        if (fresh) seed.forEach { f -> appendCsv(P(f.t, f.lat, f.lon)) }
        // Older days → polylines (and queued for the backup).
        dir.listFiles().orEmpty().filter { it.name.endsWith(".csv") && it.name.removeSuffix(".csv") != day }.forEach { f ->
            val key = f.name.removeSuffix(".csv")
            val pts = readCsv(f)
            if (pts.isNotEmpty()) {
                writePoly(key, DriveRules.encode(DriveRules.segments(pts)), pts.last().t)
            }
            f.delete()
        }
        dir.listFiles().orEmpty().filter { it.name.endsWith(".poly") }.forEach { f -> past[keyOf(f.name.removeSuffix(".poly"))] = f.readText() }
        today.clear(); today.addAll(readCsv(File(dir, "$day.csv")))
        saveMeta()
        pastVer++; todayVer++
        HomeLog.add("DRIVES", "${past.size} days/trips kept, today ${today.size} points")
    }

    /** A real GPS fix (not Dock's parked mock), accuracy already checked by the caller. */
    @Synchronized
    fun record(t: Long, lat: Double, lon: Double) {
        if (!::dir.isInitialized) return
        val d = dayOf(t)
        if (d != day) { // midnight: yesterday becomes a past day
            if (today.isNotEmpty()) { writePoly(day, DriveRules.encode(DriveRules.segments(today)), today.last().t); File(dir, "$day.csv").delete(); pastVer++ }
            today.clear(); day = d
        }
        val last = today.lastOrNull()
        if (last != null) {
            val m = Trip.distanceM(last.lat, last.lon, lat, lon)
            if (m < MIN_STEP_M || t <= last.t) return
            if (m / ((t - last.t) / 1000.0) > Trip.MAX_SPEED_MS && t - last.t < 10 * 60_000L) return // a GPS leap
        }
        val p = P(t, lat, lon)
        today += p
        appendCsv(p)
        todayDirty = true
    }

    /** Once a second (the page's update): today's version moves at most every 20 s, so the page refetches that often. */
    @Synchronized
    fun tick() {
        val now = System.currentTimeMillis()
        if (todayDirty && now - todayChangedAt > 20_000L) { todayChangedAt = now; todayDirty = false; todayVer++ }
    }

    /** For the page: "past" (other days + imports) or "today" ({boot:[…], before:[…]}), segments as encoded polylines. */
    @Synchronized
    fun json(part: String): String {
        if (!::dir.isInitialized) return "{}"
        return if (part == "past") {
            JSONObject().put("ver", pastVer).put("segs", org.json.JSONArray(past.values.flatMap { it.split(' ') }.filter { it.isNotEmpty() })).toString()
        } else {
            val boot = bootAt
            val before = today.filter { it.t < boot }
            val since = today.filter { it.t >= boot }
            JSONObject().put("ver", todayVer)
                .put("before", org.json.JSONArray(DriveRules.segments(before).map { DriveRules.encodeOne(it) }))
                .put("boot", org.json.JSONArray(DriveRules.segments(since).map { DriveRules.encodeOne(it) }))
                .toString()
        }
    }

    // ---- Backup to MapPal and restore ----

    /** Worker thread. [api] = Dock's MapPal URL and token. */
    fun sync(base: String, token: String, device: String) {
        fun open(method: String, url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 10_000; readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("Content-Type", "application/json")
        }
        // Pull: days and imports this unit doesn't have, or has older. The travel history is the car's
        // (its drives and the FindPenguins imports are stored as "car"): every unit reads that one, also
        // the emulator, which still writes its own drives as "emulator" only.
        val c = open("GET", "$base/api/dock/drives?device=car")
        val body = try { if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null } finally { c.disconnect() } ?: return
        val days = JSONObject(body).optJSONArray("days") ?: return
        var got = 0
        synchronized(this) {
            for (i in 0 until days.length()) {
                val o = days.getJSONObject(i)
                val key = o.getString("day"); val at = o.getLong("updatedAt")
                if (key == day) continue // today is this unit's own
                val local = meta.optJSONObject(key)?.optLong("at") ?: 0L
                if (at > local || key !in past) { writePoly(key, o.getString("poly"), at, uploaded = true); got++ }
            }
            if (got > 0) { pastVer++; saveMeta() }
        }
        if (got > 0) HomeLog.add("DRIVES", "from MapPal: $got days/trips")
        // Push: past days not backed up yet, then today.
        val pending = synchronized(this) {
            past.keys.filter { k -> meta.optJSONObject(k)?.let { it.optLong("at") > it.optLong("up") } ?: false }
                .map { k -> Triple(k, past[k]!!, meta.getJSONObject(k).getLong("at")) } +
                listOfNotNull(today.takeIf { it.isNotEmpty() && (meta.optJSONObject(day)?.optLong("up") ?: 0L) < it.last().t }
                    ?.let { Triple(day, DriveRules.encode(DriveRules.segments(it)), it.last().t) })
        }
        for ((key, poly, at) in pending) {
            if (poly.isBlank()) continue // nothing drawable that day (single points only)
            val put = open("PUT", "$base/api/dock/drives")
            put.doOutput = true
            val points = poly.split(' ').sumOf { DriveRules.decode(it).size }
            put.outputStream.use { it.write(JSONObject().put("device", device).put("day", key).put("poly", poly).put("points", points).put("updatedAt", at).toString().toByteArray()) }
            var why = ""
            val code = try { put.responseCode.also { c -> if (c !in 200..299) why = runCatching { put.errorStream?.bufferedReader()?.readText().orEmpty().take(300) }.getOrDefault("") } } finally { put.disconnect() }
            if (code in 200..299) synchronized(this) { (meta.optJSONObject(key) ?: JSONObject().also { meta.put(key, it) }).put("up", at); saveMeta() }
            else HomeLog.add("DRIVES", "to MapPal $key: HTTP $code ${poly.length} chars ${poly.take(40)}… $why")
        }
    }

    // ---- Files ----

    private fun dayOf(t: Long): String = synchronized(dayFmt) { dayFmt.format(Date(t)) }
    private fun fileOf(key: String) = URLEncoder.encode(key, "UTF-8")
    private fun keyOf(file: String) = java.net.URLDecoder.decode(file, "UTF-8")

    private fun appendCsv(p: P) = runCatching {
        File(dir, "${dayOf(p.t)}.csv").appendText("${p.t},${"%.6f".format(Locale.US, p.lat)},${"%.6f".format(Locale.US, p.lon)}\n")
    }

    private fun readCsv(f: File): List<P> = if (!f.exists()) emptyList() else f.readLines().mapNotNull { l ->
        val a = l.split(',')
        if (a.size == 3) runCatching { P(a[0].toLong(), a[1].toDouble(), a[2].toDouble()) }.getOrNull() else null
    }.sortedBy { it.t }

    private fun writePoly(key: String, poly: String, at: Long, uploaded: Boolean = false) {
        File(dir, fileOf(key) + ".poly").writeText(poly)
        past[key] = poly
        val m = meta.optJSONObject(key) ?: JSONObject().also { meta.put(key, it) }
        m.put("at", at)
        if (uploaded) m.put("up", at)
        saveMeta()
    }

    private fun saveMeta() = runCatching { File(dir, "meta.json").writeText(meta.toString()) }

    const val MIN_STEP_M = 30.0
}

/** Pure rules (tested without a device): splitting drives into segments, Google's polyline encoding. */
object DriveRules {
    /** A new segment after a 20-minute gap or a 3 km jump, so the map never joins two separate drives with a line. */
    fun segments(pts: List<Drives.P>): List<List<Drives.P>> {
        val out = ArrayList<List<Drives.P>>()
        var cur = ArrayList<Drives.P>()
        for (p in pts) {
            val l = cur.lastOrNull()
            if (l != null && (p.t - l.t > 20 * 60_000L || Trip.distanceM(l.lat, l.lon, p.lat, p.lon) > 3000)) {
                if (cur.size > 1) out += cur
                cur = ArrayList()
            }
            cur += p
        }
        if (cur.size > 1) out += cur
        return out
    }

    fun encode(segs: List<List<Drives.P>>): String = segs.joinToString(" ") { encodeOne(it) }

    fun encodeOne(pts: List<Drives.P>): String {
        val sb = StringBuilder()
        var pLat = 0L; var pLon = 0L
        for (p in pts) {
            val lat = Math.round(p.lat * 1e5); val lon = Math.round(p.lon * 1e5)
            enc(lat - pLat, sb); enc(lon - pLon, sb)
            pLat = lat; pLon = lon
        }
        return sb.toString()
    }

    private fun enc(v: Long, sb: StringBuilder) {
        var x = if (v < 0) (v shl 1).inv() else v shl 1
        while (x >= 0x20) { sb.append(((0x20 or (x and 0x1f).toInt()) + 63).toChar()); x = x shr 5 }
        sb.append((x + 63).toInt().toChar())
    }

    fun decode(s: String): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        var i = 0; var lat = 0L; var lon = 0L
        while (i < s.length) {
            for (k in 0..1) {
                var shift = 0; var res = 0L
                while (true) {
                    val b = s[i++].code - 63
                    res = res or ((b and 0x1f).toLong() shl shift); shift += 5
                    if (b < 0x20) break
                }
                val d = if (res and 1L != 0L) (res shr 1).inv() else res shr 1
                if (k == 0) lat += d else lon += d
            }
            out += doubleArrayOf(lat / 1e5, lon / 1e5)
        }
        return out
    }
}
