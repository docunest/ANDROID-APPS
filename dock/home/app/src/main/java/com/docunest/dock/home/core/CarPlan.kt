package com.docunest.dock.home.core

import android.content.Context
import com.docunest.dock.home.Hours
import com.docunest.dock.home.core.car.EngineModel
import com.docunest.dock.home.core.car.RoadSim
import com.docunest.dock.home.core.car.SpeedChoice
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * The Car app's "Trip cost" tab (owner, 2026-12-29): what 80 or 90 costs and saves on the way to where the car is going, with the closing time
 * there; steady speed against up slow / down fast; following changing limits against one speed. Sums: [RoadSim]. Runs when the page asks.
 */
object CarPlan {
    /** [factor]: this car's real use against the model, [sure] = learned from the car's own fuel counter. [price] = the last refuel's € per litre. */
    class Rig(val towing: Boolean, val massKg: Double, val factor: Double, val sure: Boolean, val price: Double?, val tankL: Double?)

    private fun r1(x: Double) = Math.round(x * 100) / 100.0
    private fun JSONObject.cost(litres: Double, rig: Rig) = put("l", r1(litres)).put("eur", rig.price?.let { r1(litres * it) } ?: JSONObject.NULL)
    private fun sim(rig: Rig) = RoadSim(rig.massKg, rig.towing, rig.factor)

    /** "route <deadline, min of the day or -1>" · "hill <grade %> <km up> <up> <down>" · "steps <high> <low> <km>" */
    fun json(app: Context, p: List<String>, rig: Rig): JSONObject {
        fun n(i: Int, d: Double, r: ClosedFloatingPointRange<Double>) = (p.getOrNull(i)?.toDoubleOrNull() ?: d).coerceIn(r)
        val o = when (p.getOrNull(0)) {
            "hill" -> hill(rig, n(1, 4.0, 1.0..12.0), n(2, 5.0, 1.0..30.0), n(3, 80.0, 40.0..130.0), n(4, 100.0, 40.0..130.0))
            "steps" -> steps(rig, n(1, 120.0, 50.0..130.0), n(2, 80.0, 30.0..120.0), n(3, 2.0, 0.5..20.0))
            else -> route(app, rig, n(1, -1.0, -1.0..1439.0).toInt())
        }
        return o.put("what", p.getOrNull(0) ?: "route").put("towing", rig.towing).put("kg", rig.massKg).put("price", rig.price ?: JSONObject.NULL).put("sure", rig.sure)
    }

    private var hoursFor = ""
    private var place: Triple<String, Hours, String>? = null

    /** The shop or sight with known hours at the destination: the one with its name, else the only one within 60 m. */
    private fun hours(app: Context, d: Trip.Dest): Triple<String, Hours, String>? {
        val key = "${d.lat} ${d.lng}"
        if (key == hoursFor) return place
        val a = OfflinePois.explore(app, d.lat - 0.0015, d.lat + 0.0015, d.lng - 0.002, d.lng + 0.002, OfflinePois.ICON.keys, 20)
        val l = (0 until a.length()).map { a.getJSONObject(it) }.mapNotNull { x -> Hours.parse(x.optString("hours").takeIf { it.isNotBlank() && it != "null" })?.let { h -> x to h } }
        fun name(x: JSONObject) = listOf(x.optString("name"), x.optString("brand")).firstOrNull { it.isNotBlank() && it != "null" }
        val hit = l.firstOrNull { (x, _) -> name(x)?.let { it.length > 2 && d.title.contains(it, true) } == true }
            ?: l.filter { (x, _) -> RouteGeo.distM(d.lat, d.lng, x.getDouble("lat"), x.getDouble("lng")) < 60 }.singleOrNull()
        place = hit?.let { (x, h) -> Triple(name(x) ?: d.title, h, x.optString("cc", "es")) }
        hoursFor = key
        return place
    }

    private fun route(app: Context, rig: Rig, deadline: Int): JSONObject {
        val o = JSONObject()
        val d = Trip.dest ?: return o.put("none", "No destination. Start a drive in Waze, then the speeds are compared for the rest of the way.")
        val r = Trip.route?.takeIf { !it.straight } ?: return o.put("none", "The road to ${d.title} isn't known yet. It comes with the next signal.")
        val here = Trip.here(app) ?: return o.put("none", "No position yet.")
        val along = (Trip.progress(here.latitude, here.longitude)?.alongM ?: 0.0) / 1000
        val total = r.lengthM / 1000
        // Older saved trips have no speeds: the router's average for all of it.
        val speeds = r.speeds.ifEmpty { listOf(total to (r.durationS?.takeIf { it > 0 }?.let { total / it * 3600 } ?: 80.0)) }
        val scale = speeds.sumOf { it.first }.let { if (it > 0 && total > 0) total / it else 1.0 }
        val road = RoadSim.road(speeds.map { it.first * scale to it.second }, r.heights, along)
        val now = System.currentTimeMillis(); val shop = if (deadline < 0) hours(app, d) else null
        val zone = TimeZone.getTimeZone(if (shop?.third == "pt") "Europe/Lisbon" else if (shop != null) "Europe/Madrid" else TimeZone.getDefault().id)
        val until = if (deadline >= 0) Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, deadline / 60); set(Calendar.MINUTE, deadline % 60); set(Calendar.SECOND, 0); if (timeInMillis < now) add(Calendar.DATE, 1) }.timeInMillis else 0L
        val s = sim(rig); val list = if (rig.towing) listOf(70, 80, 90, 100) else listOf(80, 90, 100, 110, 120)
        val out = JSONArray(); val rows = ArrayList<SpeedChoice.Row>()
        for (v in list) {
            val t = s.drive(road) { v.toDouble() }
            val at = now + (t.min * 60_000).toLong()
            var margin: Double? = null; var label = ""
            if (deadline >= 0) margin = (until - at) / 60_000.0
            else if (shop != null) {
                val n = Hours.at(shop.second, emptyMap(), Calendar.getInstance(zone).apply { timeInMillis = at }, shop.third)
                label = n.label
                margin = when (n.state) { Hours.State.OPEN -> (n.untilMin ?: 1440).toDouble(); Hours.State.CLOSED -> -1.0; else -> null }
            }
            val row = SpeedChoice.Row(v, t.min, t.litres, margin); val before = rows.lastOrNull(); rows += row
            out.put(JSONObject().put("kmh", v).put("at", at).put("min", r1(t.min)).cost(t.litres, rig).put("avg", r1(t.kmh)).put("margin", margin?.let { Math.round(it) } ?: JSONObject.NULL).put("open", label)
                .put("tank", rig.tankL?.let { r1(it - t.litres) } ?: JSONObject.NULL)
                .also { j -> if (before != null) { j.put("lPerH", SpeedChoice.litresPerHour(before, row)?.let { r1(it) } ?: JSONObject.NULL).put("saved", r1(before.min - t.min)).put("more", r1(t.litres - before.litres)) } })
        }
        return o.put("to", d.title).put("km", r1(road.sumOf { it.km })).put("rows", out).put("pick", SpeedChoice.pick(rows)?.kmh ?: JSONObject.NULL).put("shop", shop?.first ?: JSONObject.NULL)
            .put("deadline", if (deadline >= 0) until else JSONObject.NULL).put("hills", r.heights.isNotEmpty()).put("rough", r.speeds.isEmpty())
            .put("up", Math.round(road.filter { it.grade > 0 }.sumOf { it.km * it.grade * 1000 })).put("down", Math.round(-road.filter { it.grade < 0 }.sumOf { it.km * it.grade * 1000 }))
    }

    private fun way(name: String, t: RoadSim.Out, rig: Rig, note: String = "") = JSONObject().put("name", name).put("min", r1(t.min)).cost(t.litres, rig).put("avg", Math.round(t.kmh)).put("note", note)

    /** Ten hills, so that starting and ending speeds don't matter; the answer is per 100 km of such road. */
    private fun hill(rig: Rig, pct: Double, km: Double, up: Double, down: Double): JSONObject {
        val s = sim(rig); val g = pct / 100
        val road = (1..10).flatMap { listOf(RoadSim.Piece(km, 130.0, g), RoadSim.Piece(km, 130.0, -g)) }
        fun per100(t: RoadSim.Out) = RoadSim.Out(t.min * 100 / t.km, t.litres * 100 / t.km, 100.0)
        val mix = s.drive(road) { if (it.grade > 0) up else down }
        val even = Math.round((up + down) / 2 / 5) * 5.0
        val a = JSONArray().put(way("Steady ${even.toInt()}", per100(s.drive(road) { even }), rig))
            .put(way("Up ${up.toInt()}, down ${down.toInt()}", per100(mix), rig))
            .put(way("Up ${down.toInt()}, down ${up.toInt()}", per100(s.drive(road) { if (it.grade > 0) down else up }), rig))
            .put(way("Steady ${Math.round(mix.kmh)}: same time", per100(s.drive(road) { mix.kmh }), rig))
        val climb = s.drive(listOf(RoadSim.Piece(km, 130.0, g))) { up }; val desc = s.drive(listOf(RoadSim.Piece(km, 130.0, -g))) { down }; val flat = s.drive(listOf(RoadSim.Piece(km, 130.0))) { even }
        return JSONObject().put("ways", a).put("climb", JSONObject().cost(climb.litres, rig)).put("descent", JSONObject().cost(desc.litres, rig)).put("flat", JSONObject().cost(flat.litres, rig)).put("m", Math.round(km * g * 1000))
    }

    /** 100 km where the limit goes up and down every [km]. */
    private fun steps(rig: Rig, hi: Double, lo: Double, km: Double): JSONObject {
        val s = sim(rig); val n = Math.max(1, Math.round(50 / km).toInt())
        val road = (1..n).flatMap { listOf(RoadSim.Piece(km, hi), RoadSim.Piece(km, lo)) }; val open = listOf(RoadSim.Piece(2 * km * n, 130.0))
        val f = s.drive(road) { hi }
        val a = JSONArray().put(way("Follow the limits, brake late", f, rig)).put(way("Follow them, let it roll", s.drive(road, gentle = true) { hi }, rig, "off the throttle early"))
            .put(way("Always ${lo.toInt()}", s.drive(road) { lo }, rig)).put(way("Steady ${Math.round(f.kmh)}", s.drive(open) { f.kmh }, rig, "same time as following; over the limit in the slow parts"))
            .put(way("Always ${hi.toInt()}", s.drive(open) { hi }, rig, "only to compare: over the limit"))
        return JSONObject().put("ways", a).put("changes", n * 2 - 1).put("km", 2 * km * n)
    }
}
