package com.docunest.dock.home.core.car

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Everything readable in the raw messages, for the Car app's Sensors tab (owner, 2026-12-29: "add all sensors"). Where each field comes
 * from and how sure it is: monorepo docs/ksw/docs/can-recorder.md, "Every raw message". [likely] = fits, not proven: shown with "?".
 * Pure, thread-safe.
 */
class CarSensors {
    class Def(val key: String, val group: String, val name: String, val likely: Boolean = false)

    /** Only the newest bytes: 430 messages a second come in, and they're worked out when somebody looks. */
    private val last = HashMap<Int, Pair<IntArray, Long>>()

    @Synchronized fun feed(t: Long, id: Int, d: IntArray) { if (id in IDS) last[id] = d to t }

    /** Some kinds come only every few minutes; [old] = not heard for a minute and a half. */
    @Synchronized fun json(t: Long): JSONArray {
        val now = HashMap<String, Pair<String, Long>>()
        last.forEach { (id, x) -> read(id, x.first).forEach { (k, v) -> now[k] = v to x.second } }
        val out = JSONArray()
        DEFS.groupBy { it.group }.forEach { (g, l) ->
            val a = JSONArray()
            l.forEach { s -> now[s.key]?.let { (v, at) -> a.put(JSONObject().put("n", s.name).put("v", v).put("likely", s.likely).put("old", t - at > 90_000)) } }
            if (a.length() > 0) out.put(JSONObject().put("name", g).put("items", a))
        }
        return out
    }

    companion object {
        private fun d(k: String, g: String, n: String, likely: Boolean = false) = Def(k, g, n, likely)
        val DEFS = listOf(
            d("rpm", "Engine", "Engine speed"), d("pedal", "Engine", "Accelerator", true), d("gear", "Engine", "Gear in use"), d("lever", "Engine", "Lever"),
            d("coolant", "Engine", "Coolant", true), d("oil", "Engine", "Oil", true), d("mode", "Engine", "Driving mode"), d("ign", "Engine", "Ignition"),
            d("speed", "Driving", "Speed"), d("w1", "Driving", "Wheel 1"), d("w2", "Driving", "Wheel 2"), d("w3", "Driving", "Wheel 3"), d("w4", "Driving", "Wheel 4"),
            d("steer", "Driving", "Steering wheel", true), d("turn", "Driving", "Turning"), d("height", "Driving", "Height (GPS)"), d("gpsSpeed", "Driving", "Speed (GPS)"),
            d("tank", "Trip", "Tank"), d("tankL", "Trip", "Tank half 1", true), d("tankR", "Trip", "Tank half 2", true), d("range", "Trip", "Range"), d("odo", "Trip", "Odometer"), d("outside", "Trip", "Outside"), d("clock", "Trip", "Car's clock"),
            d("doorA", "Doors", "Front door A"), d("doorB", "Doors", "Front door B"), d("doorC", "Doors", "Rear door, A's side"), d("doorD", "Doors", "Rear door, B's side"), d("lock", "Doors", "Locks"),
            d("inside", "Cabin", "Inside", true), d("set1", "Cabin", "Driver wants", true), d("set2", "Cabin", "Passenger wants", true), d("fan", "Cabin", "Fan", true),
            d("wiper", "Outside", "Wiper stalk", true), d("rain", "Outside", "Rain and light sensor", true), d("day", "Outside", "Daylight sensor", true), d("blink", "Outside", "Indicators", true), d("lights", "Outside", "Lights code", true),
            d("park1", "Parking", "Sensors, end 1", true), d("park2", "Parking", "Sensors, end 2", true),
        )

        val IDS = setOf(0x0A5, 0x0D9, 0x0DC, 0x3F9, 0x3A7, 0x12F, 0x1A1, 0x254, 0x302, 0x1A0, 0x34C, 0x330, 0x2CA, 0x2F8, 0x0EA, 0x0E2, 0x0EE, 0x0E6,
            0x2FC, 0x32E, 0x2E6, 0x2EA, 0x2A6, 0x226, 0x314, 0x1F6, 0x21A, 0x365, 0x36D)

        private fun le(d: IntArray, i: Int) = d[i] + d[i + 1] * 256
        private fun s12(v: Int) = if (v > 2047) v - 4096 else v
        private fun f(x: Double, n: Int, u: String) = "%.${n}f".format(Locale.US, x) + u
        fun mode(b: Int): String? = when (b) { 0x13 -> "Comfort"; 0x47 -> "Eco Pro"; 0x24 -> "Sport"; else -> null }

        /** Forward (+ = speeding up), sideways (+ = pushed to the right, a left turn), both in g. About right: fitted on drives. */
        fun force(d: IntArray): Pair<Double, Double>? = if (d.size < 7) null else
            s12(d[2] or ((d[3] and 15) shl 8)) * STEP_G to s12((d[3] shr 4) or (d[4] shl 4)) * STEP_G
        private const val STEP_G = 0.025 / 9.81

        /** Turning rate, °/s, + = left. */
        fun yaw(d: IntArray): Double? = if (d.size < 7) null else s12(d[5] or ((d[6] and 15) shl 8)) * 0.05
        /** The four wheels in km/h; null when one isn't measured. */
        fun wheels(d: IntArray): List<Double>? = if (d.size < 8) null else (0..3).map { le(d, it * 2) }.takeIf { l -> l.none { it == 0xFFFF || it == 0x7FFF } }?.map { (it - 32768) / 52.0 }

        fun read(id: Int, d: IntArray): Map<String, String> {
            val r = LinkedHashMap<String, String>(); val n = d.size
            fun dist(k: String) { if (n >= 5) r[k] = d.slice(1..4).joinToString(" · ") { if (it >= 0xFD) "–" else "$it" } }
            fun door(k: String) { if (n >= 4) r[k] = (if (d[3] and 1 == 1) "OPEN" else "shut") + when (d[0] and 15) { 1 -> ", unlocked"; 2 -> ", locked"; 3 -> ", double-locked"; else -> "" } }
            when (id) {
                0x0A5 -> if (n >= 7) r["rpm"] = "${le(d, 5) / 4}"
                0x0D9 -> if (n >= 4) r["pedal"] = "${(d[2] or ((d[3] and 15) shl 8)) * 100 / 4095} %"
                0x0DC -> if (n >= 3) r["lever"] = when (d[2] and 15) { 2 -> "P"; 4 -> "D"; 5 -> "R"; else -> "code ${d[2] and 15}" }
                0x3F9 -> if (n >= 7) { r["coolant"] = "${d[4] - 48}°"; r["oil"] = "${d[5] - 48}°"; r["gear"] = gear(d)?.toString() ?: "–" }
                0x3A7 -> if (n >= 5) r["mode"] = mode(d[4]) ?: "code %02X".format(d[4])
                0x12F -> if (n >= 3) when (d[2]) { 0x8A -> r["ign"] = "on"; 0x88 -> r["ign"] = "standby" }
                0x1A1 -> if (n >= 4) r["speed"] = f(le(d, 2) / 64.0, 1, " km/h")
                0x254 -> if (n >= 8) for (i in 0..3) r["w${i + 1}"] = f((le(d, i * 2) - 32768) / 52.0, 1, " km/h")
                0x302 -> if (n >= 4) { val a = (le(d, 2) - 32768) * 360 / 8192; r["steer"] = if (a == 0) "straight" else "${Math.abs(a)}° ${if (a > 0) "left" else "right"}" }
                0x1A0 -> if (n >= 7) r["turn"] = s12(d[5] or ((d[6] and 15) shl 8)).let { f(Math.abs(it) * 0.05, 1, "°/s " + if (it >= 0) "left" else "right") }
                0x34C -> if (n >= 4) { r["height"] = "${le(d, 0)} m"; r["gpsSpeed"] = f(le(d, 2) * 0.036, 1, " km/h") }
                0x330 -> if (n >= 8) { r["odo"] = "${d[0] + d[1] * 256 + d[2] * 65536} km"; r["tank"] = "${d[3]} l"; r["tankR"] = f(d[4] / 2.0, 1, " l"); r["tankL"] = f(d[5] / 2.0, 1, " l"); r["range"] = "${le(d, 6) / 16} km" }
                0x2CA -> r["outside"] = f(d[0] / 2.0 - 40, 1, "°")
                0x2F8 -> if (n >= 3 && d[0] < 24 && d[1] < 60) r["clock"] = "%02d:%02d".format(d[0], d[1])
                0x0EA -> door("doorA"); 0x0E2 -> door("doorB"); 0x0EE -> door("doorC"); 0x0E6 -> door("doorD")
                0x2FC -> when (d[0]) { 0x81 -> r["lock"] = "unlocked"; 0x82 -> r["lock"] = "locked"; 0x83, 0x84, 0x11, 0x13 -> r["lock"] = "partly" }
                0x32E -> if (n >= 4) r["inside"] = f(d[3] / 10.0 + 6, 1, "°")
                0x2E6 -> if (n >= 8) { r["set1"] = f(d[7] / 2.0, 1, "°"); r["fan"] = "${d[5]}" }
                0x2EA -> if (n >= 8) r["set2"] = f(d[7] / 2.0, 1, "°")
                0x2A6 -> r["wiper"] = if (d[0] and 0x10 != 0) "wiping" else "off"
                0x226 -> r["rain"] = "${d[0]}"
                0x314 -> r["day"] = "${d[0]}"
                0x1F6 -> r["blink"] = when (d[0]) { 0x80 -> "off"; 0x91 -> "one side"; 0xA1 -> "other side"; 0xB1 -> "both"; else -> "code %02X".format(d[0]) }
                0x21A -> if (n >= 2) r["lights"] = "%02X %02X".format(d[0], d[1])
                0x365 -> dist("park1"); 0x36D -> dist("park2")
            }
            return r
        }

        /** 5 = 1st … 12 = 8th; other values (2 seen when slipping or reversing) aren't a forward gear. */
        fun gear(d: IntArray): Int? = if (d.size < 7) null else ((d[6] and 15) - 4).takeIf { it in 1..8 }
    }
}

/**
 * The car's own running count of burnt fuel (raw 2C4, 16 bit, wraps). What one step is worth isn't known: it's learned from the tank,
 * over [NEED_L] litres of drop between two moments the gauge moved. Until then [lph] is null. Pure, tested.
 */
class FuelCounter(var mlPerStep: Double? = null) {
    private var last = -1
    private var lastAt = 0L
    var total = 0.0; private set
    private val rate = ArrayDeque<Pair<Long, Double>>()
    private var gauge = -1
    private var from: Pair<Int, Double>? = null

    @Synchronized fun feed(t: Long, d: IntArray) {
        if (d.size < 2) return
        val v = d[0] + d[1] * 256
        // Wraps in under a minute at full power: after a longer silence the count is lost and the lesson starts again.
        if (last >= 0 && t - lastAt < 15_000) total += (v - last) and 0xFFFF else { from = null; rate.clear() }
        last = v; lastAt = t
        rate.addLast(t to total)
        while (rate.size > 2 && t - rate.first().first > 5_000) rate.removeFirst()
    }

    /** The tank's litres as the gauge shows them. True = learned something new. */
    @Synchronized fun gauge(litres: Int): Boolean {
        if (litres == gauge) return false
        val fell = gauge - litres == 1
        gauge = litres
        if (!fell) { from = null; return false }
        val f = from ?: run { from = litres to total; return false }
        if (f.first - litres < NEED_L || total <= f.second) return false
        mlPerStep = (f.first - litres) * 1000.0 / (total - f.second)
        return true
    }

    @Synchronized fun lph(now: Long): Double? {
        val m = mlPerStep ?: return null
        if (rate.size < 2 || now - lastAt > 3_000) return null
        val dt = (rate.last().first - rate.first().first) / 1000.0
        return if (dt < 1) null else (rate.last().second - rate.first().second) * m / dt * 3.6
    }

    companion object { const val NEED_L = 5 }
}
