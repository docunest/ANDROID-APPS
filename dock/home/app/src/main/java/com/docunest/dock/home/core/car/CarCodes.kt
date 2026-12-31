package com.docunest.dock.home.core.car

/**
 * What the car's messages mean (docs/CAR-SIGNALS.md; raw frames: monorepo docs/ksw/docs/can-recorder.md). Pure, tested.
 * Two kinds: the controller's own summary (always there) and raw CAN frames `A1 1D` (only with a raw feed).
 * [SURE] raw codes matched another source on this car while idling; the others are best estimates, to be checked on a drive.
 */
object CarCodes {
    /** `A1 19`: once in a while from the controller. Null = a block of zeros, which means "asleep", not "empty tank". */
    data class Drive(val rangeKm: Int, val speed: Int, val rpm: Int, val fuel: Int, val outside: Double, val avgPer100: Double = 0.0)
    data class Body(val lights: Boolean, val handbrake: Boolean, val gear: Char)
    class Raw(val id: Int, val data: IntArray)

    val SURE = setOf("rpm", "outside", "lat", "lng", "clock")

    /** "19-01-3B-…" → numbers; null when it isn't hex. */
    fun bytes(d: String): IntArray? = d.trim('-').split('-').map { it.toIntOrNull(16) ?: return null }.toIntArray()

    private fun hi(b: IntArray, i: Int) = b[i] * 256 + b[i + 1]

    fun drive(b: IntArray): Drive? {
        if (b.size < 15 || b[0] != 0x19) return null
        val t = hi(b, 13)
        val d = Drive(hi(b, 1), hi(b, 7), hi(b, 9), hi(b, 11), (t and 0x7FFF) / 10.0 * if (t and 0x8000 != 0) -1 else 1, hi(b, 3) / 10.0)
        if (d.rangeKm == 0 && d.rpm == 0 && d.fuel == 0) return null
        return d.takeIf { it.speed <= 280 && it.rpm <= 8000 }
    }

    fun body(b: IntArray): Body? {
        if (b.size < 3 || b[0] != 0x10) return null
        return Body(b[1] and 1 != 0, b[1] and 8 != 0, "PNDR"[(b[2] and 6) / 2])
    }

    fun doors(b: IntArray): Int? = if (b.size >= 2 && b[0] == 0x12) b[1] else null

    /** 1D · ID (4) · remote · extended · length · data. */
    fun raw(b: IntArray): Raw? {
        if (b.size < 9 || b[0] != 0x1D || b[5] != 0) return null
        val n = b[7]
        if (n !in 1..8 || b.size < 8 + n) return null
        return Raw((b[1] shl 24) or (b[2] shl 16) or (b[3] shl 8) or b[4], b.copyOfRange(8, 8 + n))
    }

    private fun le(d: IntArray, i: Int) = d[i] + d[i + 1] * 256
    private fun le32(d: IntArray, i: Int) = le(d, i) or (le(d, i + 2) shl 16)

    /** Values in one raw frame; what can't be true is left out. */
    fun decode(f: Raw): Map<String, Double> {
        val d = f.data
        val r = LinkedHashMap<String, Double>()
        fun put(k: String, v: Double, ok: ClosedFloatingPointRange<Double>) { if (v in ok) r[k] = v }
        when (f.id) {
            0x0A5 -> if (d.size >= 7) {
                put("rpm", le(d, 5) / 4.0, 0.0..8000.0)
                // Torque at the crankshaft, 12 bits, half Nm: -35 with the foot off, 35 idling, never over exactly 400 (six recordings, December 2026).
                put("torque", (d[2] or ((d[3] and 15) shl 8)) / 2.0 - 1023.5, -150.0..450.0)
            }
            0x2CA -> put("outside", d[0] / 2.0 - 40, -40.0..60.0)
            0x328 -> if (d.size >= 4) r["clock"] = (le32(d, 0).toLong() and 0xffffffffL).toDouble()
            0x34A -> if (d.size >= 8) {
                val lng = le32(d, 0) * 90.0 / (1 shl 30); val lat = le32(d, 4) * 90.0 / (1 shl 30)
                if (lat in -85.0..85.0 && lng in -180.0..180.0 && (lat != 0.0 || lng != 0.0)) { r["lat"] = lat; r["lng"] = lng }
            }
            // Best estimates from here on.
            // 90 and 94 °C on the warm engine, 84 rising to 86 after a start (2026-12-27); not yet checked against a diagnostic tool.
            0x3F9 -> if (d.size >= 6) { put("coolant", d[4] - 48.0, -40.0..150.0); put("oil", d[5] - 48.0, -40.0..170.0) }
            0x1A1 -> if (d.size >= 4) put("speed", le(d, 2) / 64.0, 0.0..280.0)
        }
        return r
    }

    /** Module names from the car's fault scan (2026-11-13); others stay a number. */
    private val MODULES = mapOf(
        0x01 to "Airbag", 0x10 to "Central gateway", 0x12 to "Engine", 0x18 to "Gearbox", 0x20 to "Tyre pressure", 0x29 to "Stability control",
        0x30 to "Steering", 0x40 to "Body and keys", 0x60 to "Instrument cluster", 0x63 to "Head unit", 0x64 to "Parking sensors", 0x78 to "Climate",
    )

    /** A module's "I'm awake" message: 0x500 + its number (estimate). Above 0x57F other things follow. */
    fun awakeModule(id: Int): Int? = if (id in 0x500..0x57F) id - 0x500 else null
    fun moduleName(m: Int): String = MODULES[m] ?: "Unknown module %02X".format(m)
}

/**
 * The gear in use, from engine speed against road speed (the car itself always says "P"): on the drive of 2026-12-27 the two fell into
 * clear steps that fit BMW's 8-speed automatic. Null while shifting, slipping or crawling. Speed as the car's raw frame gives it.
 */
class GearFinder {
    private var seen = 0
    private var count = 0
    var gear: Int? = null; private set

    fun step(speedKmh: Double, rpm: Double): Int? {
        val g = if (speedKmh < 8 || rpm < 600) 0 else {
            val x = rpm / speedKmh / TOP
            val i = RATIOS.indices.minByOrNull { Math.abs(Math.log(x / RATIOS[it])) }!!
            if (Math.abs(x / RATIOS[i] - 1) < 0.08) i + 1 else 0
        }
        if (g == seen) count++ else { seen = g; count = 1 }
        // Two seconds the same: passing through a step while shifting isn't that gear.
        if (count >= 2) gear = g.takeIf { it > 0 }
        return gear
    }

    companion object { private const val TOP = 22.9; private val RATIOS = doubleArrayOf(4.714, 3.143, 2.106, 1.667, 1.285, 1.0, 0.839, 0.667) }
}

/**
 * Is the car's own position alive? In a tunnel it may go on sending the last one (not seen yet): the same place for 3 s while the car
 * drives is as good as none, and the estimate from speed and route takes over.
 */
class Moving {
    private var at: Pair<Double, Double>? = null
    private var since = 0L
    fun ok(now: Long, lat: Double, lng: Double, speedKmh: Double): Boolean {
        val p = lat to lng
        if (p != at || speedKmh < 8) { at = p; since = now }
        return now - since < 3_000
    }
}

/**
 * Is the raw feed on time? KSW's recorder plays frames back about nine times too slowly (2026-12-26): after a minute its
 * "position" is minutes old. The car's own seconds counter (0x328) must run at the speed of the real clock, else nothing raw is used live.
 */
class RawClock {
    private var first: Pair<Double, Long>? = null
    private var last: Pair<Double, Long>? = null
    var rate: Double? = null
        private set

    fun feed(clockS: Double, atMs: Long) {
        val l = last
        if (l == null || clockS < l.first || atMs - l.second > 30_000) { first = clockS to atMs; rate = null }
        last = clockS to atMs
        val f = first ?: return
        if (atMs - f.second >= 8_000) {
            rate = (clockS - f.first) / ((atMs - f.second) / 1000.0)
            if (atMs - f.second > 60_000) first = clockS to atMs
        }
    }

    /** Through the relay nothing waits in KSW's queue, so messages still coming are on time. The clock message itself pauses for up to
        half a minute while driving, and good positions were thrown away then (2026-12-28). */
    fun ok(nowMs: Long, relay: Boolean, rawAtMs: Long): Boolean = if (relay) rawAtMs > 0 && nowMs - rawAtMs < 2_000 else live(nowMs)

    fun live(nowMs: Long): Boolean = (last?.let { nowMs - it.second < 30_000 } == true) && rate?.let { it in 0.8..1.25 } == true
}

/**
 * Handbrake and gear as they really are on this car (first drive, 2026-12-27): with the handbrake off the controller still says "on"
 * for 0.1 s every 5 s, so a value counts once it has held for a second; and it said gear 0 ("P") while driving, so gear is unknown
 * until something else than 0 has been seen.
 */
class BodyState {
    private var raw: Boolean? = null
    private var rawAt = 0L
    private var hand: Boolean? = null
    private var gear: Char? = null

    @Synchronized fun feed(t: Long, b: CarCodes.Body) {
        handbrake(t)
        if (raw != b.handbrake) { raw = b.handbrake; rawAt = t }
        if (b.gear != 'P' || gear != null) gear = b.gear
    }
    /** Null = not known yet. */
    @Synchronized fun handbrake(t: Long): Boolean? { if (raw != null && t - rawAt >= HOLD_MS) hand = raw; return hand }
    @Synchronized fun gear(): Char? = gear
    companion object { const val HOLD_MS = 1_000L }
}
