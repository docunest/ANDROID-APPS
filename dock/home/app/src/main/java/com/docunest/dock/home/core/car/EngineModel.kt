package com.docunest.dock.home.core.car

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

/**
 * Engine load and fuel use worked out from speed, rpm, slope and weight, because the unit isn't told either.
 * Rolling and air resistance, acceleration and climbing give the power at the wheels; friction grows with rpm. [calibration] is
 * learned from the fuel gauge. An estimate: good for comparing, not for the last tenth. Pure, tested.
 */
class EngineModel(var calibration: Double = 1.0) {
    /** [kw]: power the engine makes now at the flywheel: from the car's torque ([kwMeasured]), else what the road takes, estimated. */
    data class Out(val loadPct: Double, val lph: Double, val kw: Double = 0.0, val kwMeasured: Boolean = false)

    fun step(speedKmh: Double, rpm: Double, accel: Double, grade: Double, massKg: Double, towing: Boolean): Out {
        if (rpm < 300) return Out(0.0, 0.0)
        val v = speedKmh / 3.6
        val wheels = v * (massKg * (accel * 1.05 + G * grade + G * ROLL) + 0.6 * (if (towing) CDA_TOW else CDA) * v * v) / 1000
        val total = wheels / DRIVELINE + FRICTION * rpm / 1000
        // Rolling in gear with the foot off: diesels inject nothing.
        val fuel = if (v > 4 && rpm > 1000 && total < 0) 0.0 else maxOf(total, FRICTION * rpm / 1000 * (if (wheels < 0) 0.4 else 1.0)) / (EFFICIENCY * KWH_PER_L)
        return Out((total / most(rpm) * 100).coerceIn(0.0, 100.0), fuel * calibration, (wheels / DRIVELINE).coerceIn(0.0, MAX_KW))
    }

    companion object {
        const val G = 9.81
        const val CAR_KG = 1900.0
        private const val ROLL = 0.011
        private const val CDA = 0.65
        private const val CDA_TOW = 2.6
        private const val DRIVELINE = 0.9
        private const val FRICTION = 2.9 // kW per 1000 rpm; 0.6 l/h at idle
        private const val EFFICIENCY = 0.42
        const val KWH_PER_L = 9.94
        const val MAX_KW = 140.0
        private const val MAX_NM = 400.0

        /** The most it can give at these revs. */
        private fun most(rpm: Double) = min(MAX_KW, MAX_NM * ((rpm - 600) / 900).coerceIn(0.35, 1.0) * rpm / 9549)

        /** Power from the car's own torque; pushed by the car (foot off) = 0. */
        fun kw(nm: Double, rpm: Double) = (nm * rpm / 9549).coerceIn(0.0, MAX_KW)
        fun loadPct(nm: Double, rpm: Double) = if (rpm < 300) 0.0 else (kw(nm, rpm) / most(rpm) * 100).coerceIn(0.0, 100.0)
    }
}

/** Speed comes in whole km/h: acceleration over 4 s, slope over the last 500 m of GPS height. */
class Motion {
    private val speeds = ArrayDeque<Pair<Long, Double>>()
    private val heights = ArrayDeque<Pair<Double, Double>>()
    var km = 0.0
        private set

    fun accel(atMs: Long, kmh: Double): Double {
        if (speeds.isNotEmpty() && atMs - speeds.last().first > 5_000) speeds.clear()
        speeds.addLast(atMs to kmh)
        while (atMs - speeds.first().first > 4_000) speeds.removeFirst()
        val dt = (atMs - speeds.first().first) / 1000.0
        return if (dt < 2) 0.0 else ((kmh - speeds.first().second) / 3.6 / dt).coerceIn(-10.0, 8.0)
    }

    fun move(m: Double) { km += m / 1000 }

    /** Slope as a fraction; 0 until there's enough road. */
    fun grade(heightM: Double?): Double {
        if (heightM != null && (heights.isEmpty() || km - heights.last().first > 0.02)) heights.addLast(km to heightM)
        while (heights.size > 2 && km - heights.first().first > 0.6) heights.removeFirst()
        if (heights.size < 4) return 0.0
        val d = (heights.last().first - heights.first().first) * 1000
        if (d < 250) return 0.0
        // First against last quarter: one bad height doesn't make a hill.
        val q = maxOf(1, heights.size / 4)
        val a = heights.take(q); val b = heights.takeLast(q)
        val run = (b.map { it.first }.average() - a.map { it.first }.average()) * 1000
        return if (run < 100) 0.0 else ((b.map { it.second }.average() - a.map { it.second }.average()) / run).coerceIn(-0.15, 0.15)
    }
}

/**
 * Engine temperatures. Measured when the raw feed is live; else estimated from the fuel burnt and the outside temperature.
 * An estimate can say "probably warm"; it can never see overheating, so [hot] needs a measured value.
 */
class Heat {
    enum class Hot { NO, WARM, STOP, UNKNOWN }

    var coolant = 20.0; private set
    var oil = 20.0; private set
    /** 0 cool … 1 glowing: follows the load, up within 40 s, down in 45 s of idling. */
    var turbo = 0.0; private set
    var measured = false; private set

    /** After a stop of [offS]: cooled down towards the outside temperature. */
    fun restore(coolantWas: Double, oilWas: Double, offS: Double, outside: Double) {
        val k = exp(-offS / COOL_S)
        coolant = outside + (coolantWas - outside) * k
        oil = outside + (oilWas - outside) * k
        turbo = 0.0
    }

    fun step(dt: Double, running: Boolean, lph: Double, loadPct: Double, outside: Double, realCoolant: Double? = null, realOil: Double? = null) {
        if (!running) restoreStep(dt, outside) else {
            val share = 0.28 + 0.14 / (1 + lph / 2)
            val lossKw = (0.012 + 0.0001 * lph) * (coolant - outside)
            coolant = min(coolant + (lph * EngineModel.KWH_PER_L * share - lossKw) / HEAT_KJ * dt, if (loadPct > 80) 94.0 else 90.0)
            oil += (coolant + loadPct / 8 - oil) * (1 - exp(-dt / 420))
            val goal = loadPct / 100
            turbo += (goal - turbo) * (1 - exp(-dt / if (goal > turbo) 40.0 else TURBO_S))
        }
        measured = realCoolant != null && realOil != null
        realCoolant?.let { coolant = it }
        realOil?.let { oil = it }
    }

    private fun restoreStep(dt: Double, outside: Double) {
        val k = exp(-dt / COOL_S)
        coolant = outside + (coolant - outside) * k; oil = outside + (oil - outside) * k; turbo *= exp(-dt / 120)
    }

    val ready get() = oil >= READY_OIL && coolant >= 70
    val hot get() = when {
        !measured -> Hot.UNKNOWN
        coolant >= 118 || oil >= 140 -> Hot.STOP
        coolant >= 110 || oil >= 130 -> Hot.WARM
        else -> Hot.NO
    }

    /** Seconds to idle before switching off; 0 = no need. */
    fun cooldownS(): Int = if (turbo < 0.38) 0 else (TURBO_S * ln(turbo / 0.2)).toInt().coerceIn(20, 120)

    companion object {
        const val READY_OIL = 70.0
        private const val HEAT_KJ = 80.0
        private const val COOL_S = 2.2 * 3600
        private const val TURBO_S = 45.0
    }
}

/**
 * 100 = calm. Hard pulls, hard braking, fast bends, high revs (worse while cold) and long idling cost points; they come back over 4 minutes.
 * Set on the drives of 27-29 December 2026: brisk ones on small roads came to 84 and 86, calm ones to 99 (the first formula gave 100 to all).
 */
class DriveScore {
    private var minus = 0.0
    private var idleS = 0.0
    private var sum = 0.0
    private var sumS = 0.0
    val now get() = (100 - minus).coerceIn(0.0, 100.0)
    val trip get() = if (sumS < 60) null else sum / sumS

    fun step(dt: Double, speedKmh: Double, accel: Double, rpm: Double, cold: Boolean, sideways: Double = 0.0) {
        idleS = if (speedKmh < 1 && rpm > 300) idleS + dt else 0.0
        var p = 0.0
        if (accel > 1.2) p += (accel - 1.2) * 2.5
        if (accel < -1.5) p += (-accel - 1.5) * 2.5
        if (accel < -2.8) p += (-accel - 2.8) * 4
        if (abs(sideways) > 2.0) p += (abs(sideways) - 2.0) * 1.5
        if (cold && rpm > 2700) p += 1.0 else if (rpm > 2900) p += 0.5
        if (idleS > 180) p += 0.15
        minus = (minus * exp(-dt / 240) + p * dt).coerceIn(0.0, 100.0)
        if (speedKmh > 3) { sum += now * dt; sumS += dt }
    }

    fun newTrip() { sum = 0.0; sumS = 0.0; minus = 0.0; idleS = 0.0 }
}

/** The car's own speed against GPS speed (dashboards read high): learned while the GPS is good, used in tunnels. */
class SpeedFactor(var value: Double = 1.0) {
    fun learn(carKmh: Double, gpsKmh: Double) {
        if (carKmh < 40 || abs(gpsKmh / carKmh - 1) > 0.15) return
        value += (gpsKmh / carKmh - value) * 0.02
    }
}
