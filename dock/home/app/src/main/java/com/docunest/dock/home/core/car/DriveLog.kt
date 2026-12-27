package com.docunest.dock.home.core.car

import java.io.File

/**
 * The drive recorder (owner, 2026-12-27): everything the car's controller says, as it came, and the unit's real GPS fixes, to work out
 * codes after a drive. Only listens. One file per start of the background part, `<ms>.log`:
 * Raw messages: every kind for the first [ALL_RAW_MS], later only those with a known use ([KEEP]), or it would be 15 MB an hour.
 * "ms,type,data" (type A1, 1C…) and "ms,GPS,lat,lng,accuracy,km/h,direction,altitude". The same message again is written every 10 s only.
 * Nothing is deleted by itself; it stops below [MIN_FREE] of free space. Thread-safe.
 */
class DriveLog(private val dir: File, private val free: () -> Long) {
    private var file: File? = null
    private val buf = StringBuilder()
    private val last = HashMap<String, Pair<String, Long>>()
    private var savedAt = 0L
    private var gpsAt = 0L
    private var rawSince = 0L
    @Volatile var lines = 0; private set

    @Synchronized fun frame(t: Long, type: String, data: String) {
        // Several kinds share type A1: the first byte tells them apart; raw ones (1D) also by their ID.
        val key = type + data.take(if (type == "A1" && data.startsWith("1D")) 14 else 2)
        if (key.length > 4) { if (rawSince == 0L) rawSince = t; if (t - rawSince > ALL_RAW_MS && data.drop(9).take(5) !in KEEP) return }
        val l = last[key]
        // Raw messages come 400 a second: one a second of each kind is enough to work out what it means.
        if (l != null && (l.first == data && t - l.second in 0..REPEAT_MS || key.length > 4 && t - l.second in 0 until RAW_MS)) return
        last[key] = data to t
        add(t, "$type,$data")
    }

    /** Only while the car is awake or moving: parked fixes would fill the file. */
    @Synchronized fun gps(t: Long, lat: Double, lng: Double, acc: Float?, kmh: Double?, dir: Float?, alt: Double?) {
        if (t <= gpsAt) return
        gpsAt = t
        fun n(x: Number?, d: Int) = if (x == null) "" else "%.${d}f".format(java.util.Locale.US, x.toDouble())
        add(t, "GPS,${n(lat, 7)},${n(lng, 7)},${n(acc, 1)},${n(kmh, 1)},${n(dir, 1)},${n(alt, 1)}")
    }

    private fun add(t: Long, s: String) {
        buf.append(t).append(',').append(s).append('\n'); lines++
        if (buf.length > 200_000) buf.setLength(0) // the disk doesn't take it: don't fill the memory
    }

    /** Every second; writes every 5 s, so a power cut loses little. */
    @Synchronized fun flush(now: Long, force: Boolean = false) {
        if (buf.isEmpty() || !force && now - savedAt in 0 until SAVE_MS) return
        savedAt = now
        if (free() < MIN_FREE) { buf.setLength(0); return }
        dir.mkdirs()
        val f = file ?: File(dir, "$now.log").also { file = it }
        f.appendText(buf.toString()); buf.setLength(0)
    }

    companion object { const val REPEAT_MS = 10_000L; const val RAW_MS = 1_000L; const val ALL_RAW_MS = 20 * 60_000L
        val KEEP = setOf("00-A5", "00-D9", "01-A1", "03-28", "03-49", "03-4A", "03-F9"); const val SAVE_MS = 5_000L; const val MIN_FREE = 500_000_000L }
}
