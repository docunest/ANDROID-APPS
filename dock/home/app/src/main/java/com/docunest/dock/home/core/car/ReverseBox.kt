package com.docunest.dock.home.core.car

/**
 * Black box round the reversing camera (owner, 2026-12-29: raw data on, "figure out exactly why it happens"): every message, raw ones
 * too, from 20 s before the camera comes on until 20 s after it goes off, and what the unit did. Also notices a camera that stays: the
 * car drives [FAST] km/h or more for [HITS] messages while it's "on". Nobody reverses that fast. Pure, tested.
 */
class ReverseBox {
    private val ring = ArrayDeque<Pair<Long, String>>()
    private val out = StringBuilder()
    var open = false; private set
    var camera = false; private set
    private var openAt = 0L
    private var offAt = 0L
    private var fast = 0
    var stuck = false; private set

    /** True = the camera has just been found stuck. */
    fun message(t: Long, type: String, data: String): Boolean {
        val line = "$t,$type,$data\n"
        if (type == "11") {
            val b = data.split('-')
            if (b.size >= 2 && b[0] in setOf("01", "02", "03")) {
                if (b[1] == "01") {
                    if (!open) { open = true; openAt = t; out.setLength(0); ring.forEach { out.append(it.second) }; ring.clear() }
                    if (!camera) { camera = true; fast = 0; stuck = false }
                } else if (b[1] == "00" && camera) { camera = false; offAt = t; stuck = false }
            }
        }
        if (open) { if (out.length < MOST) out.append(line) } else {
            ring.addLast(t to line)
            while (t - ring.first().first > BEFORE_MS || ring.size > 12_000) ring.removeFirst()
        }
        if (!camera || stuck || type != "A1" || !data.startsWith("19-")) return false
        val b = data.split('-')
        val v = if (b.size > 8) (b[7].toIntOrNull(16) ?: 0) * 256 + (b[8].toIntOrNull(16) ?: 0) else 0
        fast = if (v in FAST..280) fast + 1 else 0
        if (fast < HITS) return false
        stuck = true
        return true
    }

    fun note(t: Long, s: String) { if (open) out.append("$t,NOTE,$s\n") }

    /** The whole recording, once it's over; else null. */
    fun done(t: Long): String? {
        if (!open || camera && t - openAt < LONGEST_MS || !camera && t - offAt < AFTER_MS) return null
        open = false
        return out.toString().also { out.setLength(0) }
    }

    companion object {
        const val FAST = 20; const val HITS = 4
        const val BEFORE_MS = 20_000L; const val AFTER_MS = 20_000L; const val LONGEST_MS = 10 * 60_000L
        private const val MOST = 12_000_000
    }
}
