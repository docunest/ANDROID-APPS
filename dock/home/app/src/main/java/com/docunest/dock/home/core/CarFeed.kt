package com.docunest.dock.home.core

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.docunest.dock.home.core.car.*
import org.json.JSONObject
import java.io.File

/**
 * The car page's engine room (owner, 2026-12-26: "Car" app). Follows the controller's log ([McuKeys], live, no root), and once a
 * second works out load, fuel use, temperatures, score and refuels, keeps the history and feeds [PositionBackup]. What's measured
 * and what's estimated: docs/CAR-APP.md. Rules are in car/ (tested); this file only connects them.
 */
object CarFeed {
    private val worker by lazy { Handler(HandlerThread("car").apply { start() }.looper) }
    @Volatile private var started = false
    private lateinit var app: Context
    private fun sp() = app.getSharedPreferences("core_car", Context.MODE_PRIVATE)

    // From the log reader's thread.
    @Volatile private var anyAt = 0L
    @Volatile private var drive: CarCodes.Drive? = null
    @Volatile private var asleep = false
    private val body = BodyState()
    @Volatile private var doors: Int? = null
    @Volatile var rawAt = 0L; private set
    private val raw = java.util.concurrent.ConcurrentHashMap<String, Pair<Double, Long>>()
    private val rawClock = RawClock()
    private val gears = GearFinder()
    private val sensors = CarSensors()
    private var fuelCount = FuelCounter()
    /** The gear the car itself names (raw 3F9), and when. */
    @Volatile private var carGear: Pair<Int?, Long> = null to 0L
    /** Forward and sideways force in g, and when: straight from the message, for the G page. */
    @Volatile private var force: Triple<Double, Double, Long>? = null
    @Volatile private var modeSeen: String? = null
    private val alive = Moving()
    // Shown by the driver: which message means what (car/Teach.kt).
    @Volatile private var known = Teach.Known(null)
    @Volatile private var lesson: Teach.Lesson? = null
    private var lessonSays = ""
    private var level = FuelLevel()
    @Volatile private var carAlive = false

    // The worker's.
    private val engine = EngineModel()
    private val motion = Motion()
    private val heat = Heat()
    private val score = DriveScore()
    private val factor = SpeedFactor()
    private var fuel = RefuelDetector()
    private var book = FuelBook(null)
    private lateinit var history: CarHistory
    private lateinit var track: GpsTrack
    private lateinit var log: DriveLog
    val recording get() = started && track.on
    private var out = EngineModel.Out(0.0, 0.0)
    private var tickAt = 0L
    private var savedAt = 0L
    private var rowAt = 0L
    private var rowKm = 0.0
    private var rowG = 0.0
    private var reach = RangeLeft()
    private var ranAt = 0L
    private var restored = false
    private var stop = 0
    private var wasStill = true
    private var kmFill = 0.0
    private var estFill = 0.0
    private var massAt = -60_000L
    private var mass = EngineModel.CAR_KG
    private var towing = false
    private var mode = "Comfort"
    private var burn: BurnTest? = null
    // Which GPS is better (owner, 2026-12-26): the same scores for both, from power-on to power-off.
    private val unitScore = GpsScore()
    private val carScore = GpsScore()
    private var unitFix: android.location.Location? = null
    private var carFixAt = 0L
    private var scoreAt = 0L
    /** Normally up ~20 s after power-on. Later means a restart (an update): the first fix may have come before, so no lock time. */
    private val start = StartLog()
    @Volatile private var heardAt = 0L
    private val lateStart = SystemClock.elapsedRealtime() > 45_000
    private val tank = ArrayDeque<Int>()
    // Towing, slipping, heat on climbs, the timer, the dashboard's messages and the drive's report (car/DriveWatch.kt, car/TripLog.kt).
    private val sway = Sway(); private val slip = Slip(); private val tow = TowDetect(); private val trend = HeatTrend()
    private var sprint = Sprint(); private var trip = TripLog()
    @Volatile private var grade = 0.0
    @Volatile private var bestNew = false
    @Volatile private var locks: Locks.State? = null
    private var swaySaid = 0L; private var slipsWere = 0; private var towNo = false
    /** On right now → since when. */
    private val dash = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private fun dashFile() = File(app.coreFiles, "dash-messages.jsonl")
    private fun tripsFile() = File(app.coreFiles, "trips.jsonl")
    val MODES = listOf("Eco Pro", "Comfort", "Sport")

    fun start(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        history = CarHistory(File(app.coreFiles, "car"))
        track = GpsTrack(File(app.coreFiles, "gps-tracks"))
        log = DriveLog(File(app.coreFiles, "drives")) { app.coreFiles.usableSpace }
        worker.post {
            val p = sp()
            known = Teach.Known(p.getString("signals", null)); level = FuelLevel(p.getFloat("level", -1f).takeIf { it > 0 }?.toDouble())
            fuel = RefuelDetector(p.getFloat("fuelBase", -1f).takeIf { it >= 0 }?.toDouble())
            book = FuelBook(runCatching { bookFile().readText() }.getOrNull())
            engine.calibration = p.getFloat("calibration", 1f).toDouble()
            sprint = Sprint(p.getString("sprint", null)); trip = TripLog(p.getString("tripNow", null))
            reach = RangeLeft(p.getFloat("reachKm", 0f).toDouble(), p.getFloat("reachL", 0f).toDouble(), p.getBoolean("reachTow", false))
            fuelCount = FuelCounter(p.getFloat("mlPerStep", 0f).takeIf { it > 0 }?.toDouble())
            factor.value = p.getFloat("speedFactor", 1f).toDouble()
            stop = p.getInt("stop", 0); mode = p.getString("mode", mode)!!
            for (t in listOf(true, false)) use[t] = doubleArrayOf(p.getFloat("useReal$t", 0f).toDouble(), p.getFloat("useModel$t", 0f).toDouble())
            // The last power-on's scores go to the list.
            p.getString("gpsNow", null)?.let { gpsFile().appendText(it + "\n"); p.edit().remove("gpsNow").apply() }
            burn = runCatching { BurnTest.load(burnFile().readText()) }.getOrNull()
            kmFill = p.getFloat("kmFill", 0f).toDouble(); estFill = p.getFloat("estFill", 0f).toDouble()
        }
        ReverseWatch.start(app)
        McuKeys.start(app)
        Relay.follow()
        start.mark("app", SystemClock.elapsedRealtime() / 1000.0)
        McuKeys.carListener = { t, d, at ->
            // How long KSW's service was silent because the relay restarted it.
            val now = SystemClock.elapsedRealtime(); val tried = Relay.triedStartAt
            if (tried > 0 && now - tried < 60_000) start.most("ksw", (now - (if (heardAt > 0) heardAt else tried)) / 1000.0)
            heardAt = now
            frame(t, d, at)
        }
        worker.post(object : Runnable { override fun run() { runCatching { tick() }.onFailure { DebugLog.change("CARAPP", "error", "$it") }; runCatching { ScreenLight.tick(app) }; worker.postDelayed(this, 1000) } })
    }

    private fun gpsFile() = File(app.coreFiles, "gps-scores.jsonl")
    private fun burnFile() = File(app.coreFiles, "burn.json")
    private fun burnsFile() = File(app.coreFiles, "burns.jsonl")
    private fun bookFile() = File(app.coreFiles, "fuel.json")

    /** The recorder's backlog is running: everything from the controller comes minutes late. */
    fun late(now: Long = SystemClock.elapsedRealtime()) = !Relay.on && rawAt > 0 && now - rawAt < 5_000 && !rawClock.live(now)

    /** One raw message from [Relay], on time. */
    fun raw(line: String) = frame("A1", line, System.currentTimeMillis())

    /** Null = nothing says that the car rolls; right after power-on nothing may have been said yet. */
    fun rolling(): String? {
        val now = SystemClock.elapsedRealtime(); val d = drive
        return if (d != null && !asleep && d.speed > 0 || (GpsWatch.lastFix?.speed ?: 0f) > 1.5f && now - GpsWatch.lastFixAt < 4_000) "the car is moving" else null
    }

    /** Null = standing with the handbrake on; the engine may run. */
    fun moving(): String? {
        val now = SystemClock.elapsedRealtime()
        return when {
            body.handbrake(now) == null -> "the car hasn't said yet that the handbrake is on"
            body.handbrake(now) == false -> "the handbrake is off"
            else -> rolling()
        }
    }

    private fun frame(type: String, data: String, loggedAt: Long) {
        val now = SystemClock.elapsedRealtime()
        anyAt = now
        if (Switches.on("drive.recorder")) log.frame(loggedAt, type, data)
        ReverseTest.message(type, data)
        ReverseWatch.message(type, data)
        if (type != "A1") return
        val b = CarCodes.bytes(data) ?: return
        when (b[0]) {
            0x19 -> { val d = CarCodes.drive(b); if (d != null) { drive = d; asleep = false } else asleep = true }
            0x10 -> { CarCodes.body(b)?.let { body.feed(now, it) }; if (b.size > 1) ScreenLight.lights(b[1] and 1 == 1) }
            0x12 -> doors = CarCodes.doors(b)
            0x18 -> if (!late(now) && b.size >= 7 && b[2] in 1..12 && b[3] in 1..31 && b[4] < 24 && b[5] < 60 && b[6] < 60) {
                val c = java.util.Calendar.getInstance().apply { clear(); set(2000 + b[1], b[2] - 1, b[3], b[4], b[5], b[6]) }
                Upkeep.fromCar(app, c.timeInMillis + (System.currentTimeMillis() - loggedAt).coerceIn(0, 5_000))
            }
            0x1D -> {
                rawAt = now
                val f = CarCodes.raw(b) ?: return
                AwakeCheck.seen(f.id)
                if (Relay.on) {
                    known.feed(f.id, f.data); lesson?.feed(now, f.id, f.data); sensors.feed(now, f.id, f.data)
                    when (f.id) {
                        0x1A0 -> { CarSensors.force(f.data)?.let { force = Triple(it.first, it.second, now) }; CarSensors.yaw(f.data)?.let { sway.feed(now, it, raw["speed"]?.first ?: 0.0) } }
                        0x254 -> CarSensors.wheels(f.data)?.let { slip.feed(now, it) }
                        0x1A1 -> if (f.data.size >= 4 && sprint.feed(now, (f.data[2] + f.data[3] * 256) / 64.0)) bestNew = true
                        0x5C0 -> dashMessage(f.data)
                        0x2FC -> locks = Locks.read(f.data)
                        0x3F9 -> carGear = CarSensors.gear(f.data) to now
                        0x3A7 -> if (f.data.size >= 5) CarSensors.mode(f.data[4])?.let { modeSeen = it }
                        0x2C4 -> fuelCount.feed(now, f.data)
                    }
                }
                CarCodes.decode(f).forEach { (k, v) -> if (k == "clock") { rawClock.feed(v, now); if (Relay.on) Upkeep.fromCounter(app, v.toLong()) } else raw[k] = v to now }
            }
        }
    }

    private fun dashMessage(d: IntArray) {
        val w = DashWarning.read(d) ?: return
        val at = System.currentTimeMillis()
        // The clock may still be wrong right after power-on.
        if (w.on) { if (dash.putIfAbsent(w.code, at) != null) return } else dash.remove(w.code) ?: return
        val v = raw["speed"]?.first ?: 0.0; val c = heat.coolant.toInt(); val o = heat.oil.toInt()
        worker.post { runCatching { dashFile().appendText(JSONObject().put("at", at).put("code", w.code).put("on", w.on).put("kmh", v.toInt()).put("coolant", c).put("oil", o).toString() + "\n") } }
        DebugLog.log("CARAPP", "dashboard: ${DashWarning.name(w.code)} ${if (w.on) "on" else "off"}")
    }

    /** Newest first; names are looked up when shown, so a name learned later also counts for the past. */
    private fun dashJson() = org.json.JSONArray(runCatching { dashFile().readLines() }.getOrDefault(emptyList()).takeLast(400).reversed().mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
        .filter { it.optBoolean("on") }.take(60).map { it.put("name", DashWarning.name(it.optInt("code"))).put("now", dash[it.optInt("code")] == it.optLong("at")) })
    private fun tripsJson() = book.price().let { p -> org.json.JSONArray(runCatching { tripsFile().readLines() }.getOrDefault(emptyList()).takeLast(60).reversed().mapNotNull { runCatching { TripLog.report(JSONObject(it), p) }.getOrNull() }) }

    /** The one thing to say now, the most urgent first. */
    private fun alert(now: Long): JSONObject? {
        fun say(k: String, t: String, i: String) = JSONObject().put("k", k).put("t", t).put("i", i)
        val s = trend.soon()
        return when {
            sway.alert(now) -> say("sway", "Caravan is swaying", "Foot off, hold the wheel straight. Don't brake hard, don't steer against it.")
            slip.now(now) -> say("slip", "A wheel is slipping", "Ease off the throttle.")
            s != null && heat.measured && heat.hot == Heat.Hot.NO -> say("climb", "${s.first} is climbing: too hot in about ${s.second} min", "Ease off a little: lower gear, less throttle.")
            else -> null
        }
    }

    private fun onTime(now: Long) = rawClock.ok(now, Relay.on, rawAt)

    /** A raw value, only while the raw feed is on time. */
    private fun rawNow(k: String, now: Long, maxAgeMs: Long) = if (onTime(now)) raw[k]?.takeIf { now - it.second < maxAgeMs }?.first else null

    /** The car's own GPS position, only when it's fresh. */
    fun carGps(): Pair<Double, Double>? {
        val now = SystemClock.elapsedRealtime()
        if (!carAlive) return null
        return (rawNow("lat", now, 3_000) ?: return null) to (rawNow("lng", now, 3_000) ?: return null)
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val dt = if (tickAt == 0L) 1.0 else ((now - tickAt) / 1000.0).coerceIn(0.0, 3.0)
        tickAt = now
        val d = drive
        val live = d != null && !asleep && now - anyAt < 5_000 && !late(now)
        val outside = d?.outside ?: sp().getFloat("outside", 15f).toDouble()
        if (!restored && (live || now > 120_000)) {
            restored = true
            val p = sp(); val off = (System.currentTimeMillis() - p.getLong("at", 0)) / 1000.0
            if (p.contains("coolant") && off >= 0) heat.restore(p.getFloat("coolant", 20f).toDouble(), p.getFloat("oil", 20f).toDouble(), off, outside) else heat.restore(outside, outside, 0.0, outside)
        }
        // The raw frames are finer (KSW's speed goes in steps of 3) and more regular; they must agree with KSW's.
        val fine = rawNow("speed", now, 2_000)?.takeIf { live && Math.abs(it - d!!.speed) < 8 }
        val speed = if (live) fine ?: d!!.speed.toDouble() else 0.0
        val rpm = if (live) rawNow("rpm", now, 2_000) ?: d!!.rpm.toDouble() else 0.0
        if (fine != null) gears.step(fine, rpm) else gears.step(if (speed > 0) speed + 1.5 else 0.0, rpm)
        carAlive = raw["lat"]?.let { la -> raw["lng"]?.let { ln -> alive.ok(now, la.first, ln.first, speed) } } ?: false
        Relay.auto(app, live)
        startTimes(now)
        teach(now)
        val running = rpm > 300
        if (running) { if (ranAt > 0 && now - ranAt > 10 * 60_000) score.newTrip(); ranAt = now }
        val fix = GpsWatch.lastFix?.takeIf { now - GpsWatch.lastFixAt < 4_000 }
        if (live && fix != null && fix.hasSpeed()) factor.learn(speed, fix.speed * 3.6)
        load(now)
        if (Switches.on("drive.recorder")) GpsWatch.lastFix?.let { f ->
            if (live || f.hasSpeed() && f.speed > 1) log.gps(System.currentTimeMillis() - (now - f.elapsedRealtimeNanos / 1_000_000), f.latitude, f.longitude,
                if (f.hasAccuracy()) f.accuracy else null, if (f.hasSpeed()) f.speed * 3.6 else null, if (f.hasBearing()) f.bearing else null, if (f.hasAltitude()) f.altitude else null)
        }
        log.flush(System.currentTimeMillis())
        if (track.on) {
            GpsWatch.lastFix?.let { track.add('u', it.elapsedRealtimeNanos / 1_000_000, it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy else null) }
            val la = raw["lat"]; val ln = raw["lng"]
            // Late positions would sit in the wrong second.
            if (la != null && ln != null && onTime(now)) track.add('c', la.second, la.first, ln.first, null)
        }
        if (live) scoreGps(now, dt, speed * factor.value)

        if (live) {
            val a = motion.accel(now, speed)
            val m = speed / 3.6 * factor.value * dt
            motion.move(m); rowKm += m / 1000; kmFill += m / 1000
            val height = fix?.takeIf { it.hasAltitude() && it.accuracy < 30 }?.altitude
            grade = motion.grade(height)
            out = engine.step(speed, rpm, a, grade, mass, towing)
            // The car's own torque is better than what the road should take (owner, 2026-12-30: 0 kW far too often).
            rawNow("torque", now, 1_500)?.let { nm -> out = out.copy(loadPct = EngineModel.loadPct(nm, rpm), kw = EngineModel.kw(nm, rpm), kwMeasured = true) }
            if (fuelCount.gauge(d!!.fuel)) { sp().edit().putFloat("mlPerStep", fuelCount.mlPerStep!!.toFloat()).apply(); DebugLog.log("CARAPP", "fuel counter: ${fuelCount.mlPerStep} ml a step") }
            fuelCount.lph(now)?.takeIf { it < 60 }?.let { real ->
                // The model against the car's own counter, with and without the caravan apart: Trip cost uses it.
                val solo = engine.step(speed, rpm, a, grade, EngineModel.CAR_KG, false).lph / engine.calibration * factorOf(false)
                if (Math.abs(a) < 0.6) tow.step(dt, speed, real, solo)
                tow.pull(speed, a, grade, (real / factorOf(false) * EngineModel.KWH_PER_L * 0.42 - 2.9 * rpm / 1000) * 0.9)
                // A forgotten caravan switch must not teach the wrong half.
                if (speed > 30 && tow.towing != !towing) use.getOrPut(towing) { doubleArrayOf(0.0, 0.0) }.let { u -> u[0] += real * dt / 3600; u[1] += out.lph / engine.calibration * dt / 3600 }
                out = out.copy(lph = real)
            }
            if (d.fuel > 0) { tank.addLast(d.fuel); if (tank.size > 60) tank.removeFirst() }
            if (running) reach.step(m / 1000, out.lph * dt / 3600, towing)
            burn?.step(dt, m, out.lph, out.loadPct, tankNow(), d.avgPer100, height)
            estFill += out.lph * dt / 3600
            if (running) {
                trip.step(System.currentTimeMillis(), dt, m / 1000, speed, out.lph, height, heat.coolant.takeIf { heat.measured }, heat.oil.takeIf { heat.measured }, score.now, mode, towing)?.let { t ->
                    book.price()?.let { t.put("price", it) }; tripsFile().appendText(t.toString() + "\n"); DebugLog.log("CARAPP", "drive kept: ${TripLog.report(t, null)}")
                }
                if (heat.measured) trend.feed(now, heat.coolant, heat.oil)
                if (slip.count > slipsWere) { slipsWere = slip.count; trip.count("slips"); DebugLog.log("CARAPP", "wheel slip, %.1f km/h apart at %.0f km/h".format(java.util.Locale.US, slip.most, speed)) }
                if (sway.alert(now) && now - swaySaid > 20_000) { swaySaid = now; trip.count("sways"); DebugLog.log("CARAPP", "sway at %.0f km/h, up to %.1f °/s".format(java.util.Locale.US, speed, sway.most)) }
                if (bestNew) { bestNew = false; sp().edit().putString("sprint", sprint.saved()).apply() }
            }
            if (running) {
                val f = force?.takeIf { now - it.third < 1_500 }
                rowG = maxOf(rowG, f?.let { Math.hypot(it.first, it.second) } ?: 0.0)
                score.step(dt, speed, a, rpm, heat.oil < 60, (f?.second ?: 0.0) * EngineModel.G)
            }
            if (speed > 5) { if (wasStill) stop++; wasStill = false } else wasStill = true
            level.step(dt, d.fuel, out.lph)
            fuel.feed(d.fuel, speed)?.let { refuel(it, fix) }
        } else out = EngineModel.Out(0.0, 0.0)
        heat.step(dt, running, out.lph, out.loadPct, outside, rawNow("coolant", now, 60_000), rawNow("oil", now, 60_000))
        if (running && now - rowAt >= 5_000) {
            rowAt = now
            history.add(CarHistory.Row(System.currentTimeMillis(), speed, rpm, out.loadPct, out.lph, heat.coolant, heat.oil, heat.measured, score.now, mode, rowKm, out.kw,
                fix?.latitude ?: Double.NaN, fix?.longitude ?: Double.NaN, fix?.takeIf { it.hasAltitude() }?.altitude ?: Double.NaN, rowG))
            rowKm = 0.0; rowG = 0.0
        }
        DebugLog.change("CARAPP", "feed", if (late(now)) "late (recorder)" else if (live) "live" else "no car data")
        DebugLog.change("CARAPP", "hot", heat.hot.name)
        if (now - savedAt > 15_000 && (live || savedAt == 0L) && restored) save(now, outside)
        ParkedCar.step(app, running, speed, locks) {
            JSONObject().put("tankL", level.level ?: drive?.fuel ?: JSONObject.NULL).put("rangeKm", reach.left(level.level ?: drive?.fuel?.toDouble()) ?: drive?.rangeKm ?: JSONObject.NULL)
                .put("outside", drive?.outside ?: JSONObject.NULL).put("towing", towing)
        }
        PositionBackup.tick(app, if (live) speed * factor.value else null)
    }

    /** The fuel sloshes: the middle of the last minute. */
    private fun tankNow(): Double? = if (tank.size < 10) null else RefuelDetector.median(tank)

    private fun burnDo(what: String): Boolean = when (what) {
        "start" -> { burn = BurnTest(mode, System.currentTimeMillis(), tankNow()); true }
        "stop" -> burn?.let { b -> burnsFile().appendText(b.result().toString() + "\n"); burn = null; burnFile().delete(); DebugLog.log("CARAPP", "fuel test: ${b.result()}"); true } ?: false
        "drop" -> { burn = null; burnFile().delete(); true }
        else -> false
    }

    private fun burns() = org.json.JSONArray(runCatching { burnsFile().readLines() }.getOrDefault(emptyList()).takeLast(30).reversed().mapNotNull { runCatching { JSONObject(it) }.getOrNull() })

    private fun scoreGps(now: Long, dt: Double, kmh: Double) {
        fun road(la: Double, ln: Double) = if (Trip.route?.straight == false) Trip.progress(la, ln)?.offM else null
        // Android pauses the unit's GPS while another position is given out: not its gap.
        if (!PositionBackup.mocking) unitScore.tick(now, dt, kmh)
        GpsWatch.lastFix?.takeIf { it !== unitFix }?.let { unitFix = it; unitScore.fix(it.elapsedRealtimeNanos / 1_000_000, it.latitude, it.longitude, kmh, road(it.latitude, it.longitude)) }
        // The car's only while its messages are on time: late ones can't be compared with now.
        if (onTime(now)) {
            carScore.tick(now, dt, kmh)
            val la = raw["lat"]; val ln = raw["lng"]
            if (la != null && ln != null && la.second != carFixAt) { carFixAt = la.second; carScore.fix(carFixAt, la.first, ln.first, kmh, road(la.first, ln.first)) }
        }
        if (now - scoreAt < 60_000) return
        scoreAt = now
        val j = scores().put("at", System.currentTimeMillis())
        sp().edit().putString("gpsNow", j.toString()).apply()
        if (now / 600_000 != (now - 60_000) / 600_000) DebugLog.log("CARAPP", "GPS scores: $j")
    }

    private fun scores(): JSONObject {
        fun one(s: GpsScore) = s.json().also { if (lateStart) it.put("lockS", JSONObject.NULL) }
        return JSONObject().put("unit", one(unitScore)).put("car", one(carScore))
    }

    /** Litres while driving, by the car's counter and by the model: [towing] → (real, model). */
    private val use = java.util.concurrent.ConcurrentHashMap<Boolean, DoubleArray>()
    private fun factorOf(t: Boolean): Double = use[t]?.takeIf { it[0] > 3 && it[1] > 0.5 }?.let { (it[0] / it[1]).coerceIn(0.5, 2.5) } ?: engine.calibration
    /** From 3 litres on the car's own numbers count; before that the tank gauge's calibration. */
    private fun rig(): CarPlan.Rig {
        val u = use[towing]; val sure = u != null && u[0] > 3 && u[1] > 0.5
        return CarPlan.Rig(towing, mass, factorOf(towing), sure, ask { book.price() }, level.level ?: drive?.fuel?.toDouble())
    }

    private fun save(now: Long, outside: Double) {
        sp().edit().putString("tripNow", trip.saved()).putFloat("reachKm", reach.km.toFloat()).putFloat("reachL", reach.l.toFloat()).putBoolean("reachTow", reach.towing).apply()
        use.forEach { (t, u) -> if (u[0] > 0) sp().edit().putFloat("useReal$t", u[0].toFloat()).putFloat("useModel$t", u[1].toFloat()).apply() }
        savedAt = now
        burn?.let { b -> runCatching { burnFile().writeText(b.save()) } }
        sp().edit().putFloat("fuelBase", (fuel.keep ?: -1.0).toFloat()).putFloat("calibration", engine.calibration.toFloat()).putFloat("speedFactor", factor.value.toFloat())
            .putFloat("coolant", heat.coolant.toFloat()).putFloat("oil", heat.oil.toFloat()).putLong("at", System.currentTimeMillis()).putFloat("outside", outside.toFloat())
            .putFloat("level", level.level?.toFloat() ?: -1f).putInt("stop", stop).putFloat("kmFill", kmFill.toFloat()).putFloat("estFill", estFill.toFloat()).putString("mode", mode).apply()
    }

    /** Weight and air resistance with the caravan: Car home's caravan mode (its own process's settings, so re-read). */
    private fun load(now: Long) {
        if (now - massAt < 60_000) return
        massAt = now
        @Suppress("DEPRECATION") val nav = app.getSharedPreferences("nav", Context.MODE_MULTI_PROCESS)
        towing = nav.getBoolean("caravan", false)
        mass = if (towing) (nav.getFloat("rigW", 3.5f) * 1000.0).coerceIn(1500.0, 7500.0) else EngineModel.CAR_KG
    }

    private fun refuel(r: RefuelDetector.Refuel, fix: android.location.Location?) {
        val fresh = book.isNew("$stop")
        val used = book.lastAfter()?.let { it - r.before }
        val at = fix ?: GpsWatch.lastFix
        if (!book.refuel(r, "$stop", System.currentTimeMillis(), kmFill, at?.latitude, at?.longitude)) return
        if (fresh) {
            // The gauge against the estimate over a whole tank: later estimates use it.
            if (used != null && used > 6 && estFill > 3) engine.calibration = (engine.calibration * Math.pow((used / estFill).coerceIn(0.4, 2.5), 0.7)).coerceIn(0.4, 3.0)
            DebugLog.log("CARAPP", "refuel: gauge ${r.before} → ${r.after} l · %.0f km · used ${used ?: "?"} l, estimated %.1f · calibration %.2f".format(java.util.Locale.US, kmFill, estFill, engine.calibration))
            kmFill = 0.0; estFill = 0.0
        }
        writeBook(); savedAt = 0
    }

    private fun startsFile() = File(app.coreFiles, "starts.jsonl")
    private fun startTimes(now: Long) {
        if (lateStart || start.saved) return
        val s = now / 1000.0
        if (Relay.on) start.mark("raw", s)
        val u = GpsWatch.lastFix; val la = raw["lat"]; val ln = raw["lng"]
        if (u != null && GpsWatch.lastFixAt > 0) start.mark("unit", GpsWatch.lastFixAt / 1000.0)
        if (la != null && ln != null) start.mark("bmw", la.second / 1000.0)
        if (u != null && la != null && ln != null && now - GpsWatch.lastFixAt < 2_000 && now - la.second < 2_000) start.mark("apart", RouteGeo.distM(u.latitude, u.longitude, la.first, ln.first))
        if (start.due(s)) { val j = start.json().put("at", System.currentTimeMillis()); startsFile().appendText("$j\n"); DebugLog.log("CARAPP", "start-up: $j") }
    }
    private fun starts() = org.json.JSONArray(runCatching { startsFile().readLines() }.getOrDefault(emptyList()).takeLast(8).reversed().mapNotNull { runCatching { JSONObject(it) }.getOrNull() })

    /** Reads the taught signals and moves a lesson on. */
    private fun teach(now: Long) {
        if (!Relay.on) { known.forget(); modeSeen = null }
        modeSeen?.takeIf { it != mode && lesson == null }?.let { mode = it; savedAt = 0; DebugLog.log("CARAPP", "driving mode from the car: $it") }
        known.state(Teach.SIGNALS[0])?.takeIf { modeSeen == null && it != mode && it in MODES && lesson == null }?.let { mode = it; savedAt = 0; DebugLog.log("CARAPP", "driving mode from the car: $it") }
        val l = lesson ?: return
        val stop = if (!Relay.on) "The raw data stopped. Try again." else moving()?.let { "Stopped: $it." }
        if (stop != null) { lesson = null; lessonSays = stop; return }
        if (!l.tick(now) || !l.done) return
        val c = l.codes()
        lessonSays = if (c.isEmpty()) "No message follows ${l.signal.name.lowercase()}. The car may not send it here, or one step was tapped wrong." else "Found. ${l.signal.name} is read from the car now."
        if (c.isNotEmpty()) { known.put(l.signal.id, c); saveSignals() }
        DebugLog.log("CARAPP", "taught ${l.signal.id}: ${if (c.isEmpty()) "nothing found" else c.joinToString(" · ")}")
        lesson = null
    }
    private fun saveSignals() = sp().edit().putString("signals", known.toString()).apply()

    private fun teachDo(what: String, id: String): Boolean = when (what) {
        "start" -> { val s = Teach.SIGNALS.find { it.id == id }; lessonSays = teachBlocked() ?: ""; (s != null && lessonSays == "").also { if (it) lesson = Teach.Lesson(s!!) } }
        "shown" -> lesson?.shown(SystemClock.elapsedRealtime()) ?: false
        "cancel" -> { lesson = null; lessonSays = ""; true }
        "forget" -> { known.put(id, emptyList()); saveSignals(); lessonSays = ""; true }
        else -> false
    }
    private fun teachBlocked(): String? = moving()?.let { "Only standing with the handbrake on: $it." } ?: if (Relay.on) null else "The raw car data isn't running yet. It starts by itself about a minute after power-on, standing with the handbrake on."

    private fun teachJson(): JSONObject {
        val l = lesson
        return JSONObject().put("says", lessonSays).put("blocked", teachBlocked() ?: "")
            .put("signals", org.json.JSONArray(Teach.SIGNALS.map { s -> JSONObject().put("id", s.id).put("name", s.name).put("known", known.has(s.id)).put("now", known.state(s) ?: JSONObject.NULL) }))
            .put("lesson", if (l == null || l.done) JSONObject.NULL else JSONObject().put("name", l.signal.name).put("want", l.want).put("step", l.step + 1).put("steps", l.steps).put("left", l.leftS(SystemClock.elapsedRealtime())))
    }

    private fun writeBook() { val t = File(app.coreFiles, "fuel.json.tmp"); t.writeText(book.toString()); t.renameTo(bookFile()) }

    /** Runs on the worker and waits: the page's questions come from another process. */
    private fun <T> ask(f: () -> T): T? {
        if (!started) return null
        val done = java.util.concurrent.FutureTask(f)
        worker.post(done)
        return runCatching { done.get(4, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()
    }

    private var modesAt = 0L
    private var modes = org.json.JSONArray()

    /** "" = the live values and an open refuel question; "chart <minutes>", "modes", "fuel", "awake" add their part. */
    fun json(arg: String): String {
        // Eight times a second for the G page: no waiting for the worker.
        if (arg == "g") return JSONObject().put("g", force?.takeIf { SystemClock.elapsedRealtime() - it.third < 1_500 }?.let { org.json.JSONArray(listOf(it.first, it.second)) } ?: JSONObject.NULL)
            .put("kw", SystemClock.elapsedRealtime().let { t -> rawNow("torque", t, 1_500)?.let { nm -> rawNow("rpm", t, 1_500)?.let { EngineModel.kw(nm, it) } } } ?: out.kw)
            .put("rpm", raw["rpm"]?.takeIf { SystemClock.elapsedRealtime() - it.second < 1_500 }?.first ?: drive?.rpm ?: 0).put("gear", (if (SystemClock.elapsedRealtime() - carGear.second < 3_000) carGear.first else gears.gear) ?: JSONObject.NULL).put("kmh", raw["speed"]?.first ?: 0).toString()
        val o = ask { live() } ?: return "null"
        val p = arg.split(' ')
        // Files are read here, not on the worker: it has a second for each round.
        when (p[0]) {
            "chart" -> o.put("chart", CarHistory.chart(history.rows(System.currentTimeMillis() - (p.getOrNull(1)?.toLongOrNull() ?: 30).coerceIn(5, 7 * 1440) * 60_000)))
            "modes" -> {
                if (SystemClock.elapsedRealtime() - modesAt > 60_000 || modesAt == 0L) { modes = CarHistory.modes(history.rows(System.currentTimeMillis() - 30L * 86_400_000)); modesAt = SystemClock.elapsedRealtime() }
                o.put("modes", modes)
            }
            "fuel" -> o.put("fuel", ask { book.newestFirst(30) })
            "gps" -> o.put("scores", ask { scores() }).put("tracks", track.list()).put("starts", starts())
            "trackLive" -> o.put("trackNew", ask { track.since(p.getOrNull(1)?.toIntOrNull() ?: 0, p.getOrNull(2)?.toIntOrNull() ?: 0) } ?: JSONObject.NULL)
            "track" -> o.put("track", track.json(p.getOrNull(1)?.toLongOrNull() ?: 0))
            "awake" -> o.put("awake", AwakeCheck.json(app))
            "drives" -> o.put("drives", ask { tripsJson() }).put("driveNow", ask { trip.now() } ?: JSONObject.NULL).put("dash", dashJson())
            "replay" -> { val a = p.getOrNull(1)?.toLongOrNull() ?: 0; val b = p.getOrNull(2)?.toLongOrNull() ?: 0; o.put("replay", CarHistory.replay(history.rows(a).filter { it.at <= b })).put("replayOf", a) }
            "sprint" -> o.put("sprint", sprint.json())
            "plan" -> o.put("plan", CarPlan.json(app, p.drop(1), rig()))
            "sensors" -> o.put("sensors", sensors.json(SystemClock.elapsedRealtime()))
            "teach" -> o.put("teach", ask { teachJson() })
            "burn" -> o.put("burn", ask { JSONObject().put("now", burn?.json() ?: JSONObject.NULL).put("runs", burns()) })
        }
        return o.toString()
    }

    private fun live(): JSONObject {
        val now = SystemClock.elapsedRealtime()
        val d = drive
        val live = d != null && !asleep && now - anyAt < 5_000 && !late(now)
        val o = JSONObject().put("live", live).put("late", late(now)).put("mode", mode).put("modeAuto", (modeSeen ?: known.state(Teach.SIGNALS[0])) != null).put("modeList", org.json.JSONArray(MODES)).put("towing", towing)
        if (d != null) o.put("speed", if (live) d.speed else 0).put("rpm", if (live) d.rpm else 0).put("fuelL", d.fuel).put("fuelFine", level.level ?: JSONObject.NULL).put("range", d.rangeKm).put("outside", d.outside)
        body.gear()?.let { o.put("gear", it.toString()) }; body.handbrake(now)?.let { o.put("handbrake", it) }
        doors?.let { o.put("doors", it) }
        (if (now - carGear.second < 5_000) carGear.first else gears.gear)?.takeIf { live }?.let { o.put("gearNow", it) }; o.put("raw", Relay.on && onTime(now))
        o.put("load", out.loadPct).put("lph", out.lph).put("kw", out.kw).put("kwMeasured", out.kwMeasured).put("turbo", heat.turbo).put("coolant", heat.coolant).put("oil", heat.oil).put("measured", heat.measured)
            .put("ready", heat.ready).put("hot", heat.hot.name).put("cooldown", heat.cooldownS()).put("score", score.now).put("trip", score.trip ?: JSONObject.NULL)
            .put("km", kmFill).put("fuelMeasured", fuelCount.lph(now) != null)
        o.put("gps", JSONObject().put("source", PositionBackup.source(app).name).put("state", PositionBackup.state.name).put("why", PositionBackup.why)
            .put("car", carGps() != null).put("acc", GpsWatch.lastAccuracy ?: JSONObject.NULL).put("age", if (GpsWatch.lastFixAt > 0) (now - GpsWatch.lastFixAt) / 1000 else JSONObject.NULL)
            .put("problem", PositionBackup.problem)
            .put("rec", if (track.on) JSONObject().put("s", (System.currentTimeMillis() - track.startedAt) / 1000).put("unit", track.count['u']).put("car", track.count['c']) else JSONObject.NULL))
        alert(now)?.takeIf { live }?.let { o.put("alert", it) }
        // Asked once a drive: the driver decides, the switch stays theirs.
        if (live && !towNo && tow.towing == !towing) o.put("askTow", JSONObject().put("on", !towing).put("kg", tow.massKg?.let { Math.round(it / 100) * 100 } ?: JSONObject.NULL))
        reach.left(level.level ?: d?.fuel?.toDouble())?.let { o.put("reach", it).put("reachPer100", reach.per100) }
        o.put("grade", grade * 100).put("coolantMin", trend.coolantPerMin).put("oilMin", trend.oilPerMin).put("height", GpsWatch.lastFix?.takeIf { it.hasAltitude() }?.altitude ?: JSONObject.NULL)
        book.asking()?.let { o.put("ask", it) }
        return o
    }

    fun act(j: JSONObject): Boolean {
        fun n(k: String): Double? = j.optDouble(k).takeIf { !it.isNaN() && it in 0.01..9999.0 }
        return act(j, ::n)
    }

    private fun act(j: JSONObject, n: (String) -> Double?): Boolean = when (j.optString("do")) {
        "mode" -> ask { val m = j.optString("mode"); (m in MODES).also { if (it) { mode = m; savedAt = 0 } } } ?: false
        "fill" -> ask { book.fill(j.optLong("id"), n("litres"), n("price"), n("total")).also { if (it) writeBook() } } ?: false
        "answer" -> ask { book.answer(j.optLong("id"), j.optString("what")).also { if (it) writeBook() } } ?: false
        "teach" -> ask { teachDo(j.optString("what"), j.optString("id")) } ?: false
        "burn" -> ask { burnDo(j.optString("what")) } ?: false
        "track" -> ask {
            when (j.optString("what")) {
                "start" -> { track.start(System.currentTimeMillis(), SystemClock.elapsedRealtime()); PositionBackup.stop("Recording both GPS units"); true }
                "stop" -> { track.stop(); true }
                "delete" -> track.delete(j.optLong("id"))
                else -> false
            }
        } ?: false
        "source" -> PositionBackup.setSource(app, j.optString("source"))
        "awake" -> AwakeCheck.start(app)
        "tow" -> { towNo = true; massAt = -60_000L; true }
        else -> false
    }

    /** Null = surely parked with the engine off, else why the awake check may not run. */
    fun notParked(): String? {
        val now = SystemClock.elapsedRealtime(); val hand = body.handbrake(now); val gear = body.gear(); val d = drive
        return when {
            late(now) -> "The last check's messages are still coming in."
            hand == null -> "The car hasn't said yet that it's parked. Try again with the ignition on, engine off."
            !hand || gear != null && gear != 'P' -> "Only parked, with the handbrake on."
            d != null && !asleep && (d.rpm > 0 || d.speed > 0) -> "Only with the engine off."
            else -> null
        }
    }
}
