package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock

/**
 * What the old `/system/bin/wifi-keeper.sh` did besides Wi-Fi (owner, 2026-12-22: "remove keeper, all
 * fixing must be in car home"):
 *  - the unit wakes up in 1970 or December 2023, which breaks Waze, GPS and HTTPS: put the last good
 *    time back right after power-on; Android's own time sync then corrects the rest;
 *  - FindPenguins disappears from memory: start it again without a screen, unless it's frozen.
 * Wi-Fi itself is [WifiDoctor]'s alone.
 */
object Upkeep {
    /** 2026-12-01: a clock before this is the unit's power-on default, never the real time. */
    const val FLOOR = 1_796_083_200_000L
    private const val FP = "com.findpenguins.app"
    @Volatile private var started = false

    /** The time to set, or null when the clock is believable or there's nothing better. */
    fun clockToSet(now: Long, saved: Long): Long? = if (now < FLOOR && saved >= FLOOR) saved else null

    /**
     * The exact time from a web answer's Date header (owner, 2026-12-26: "do the Wi-Fi clock check"): in a closed garage there's
     * no GPS, and after hours off the restored time is hours behind. Whole seconds, so +0.5 s, plus half the round trip.
     * Corrects only when the clock is more than [OFF_MS] out and the answer came back fast enough to trust. Pure.
     */
    fun webTime(now: Long, header: Long, roundTripMs: Long): Long? {
        if (header < FLOOR || roundTripMs !in 0..MAX_TRIP_MS) return null
        val t = header + 500 + roundTripMs / 2
        return t.takeIf { Math.abs(t - now) > OFF_MS }
    }

    /**
     * The car's own clock (controller message A1 18, owner 2026-12-26): there seconds after power-on, before GPS or internet.
     * Only until one of those has [confirmed] the time. It must be later than the [saved] good time (the unit's software also sends
     * its 2023 default this way) and not by more than half a year. It shows local time as set in the car, so it can be an hour out:
     * GPS and the web correct that. Pure.
     */
    fun carTime(now: Long, saved: Long, car: Long, confirmed: Boolean): Long? = when {
        confirmed || car < maxOf(FLOOR, saved - 120_000) || saved >= FLOOR && car - saved > 183L * 86_400_000 -> null
        else -> car.takeIf { Math.abs(it - now) > OFF_MS }
    }
    /** GPS or the internet gave the time since the start. */
    @Volatile var confirmed = false
    @Volatile private var carSetAt = 0L

    /** The real time once something exact has given it: that moment, and the time since power-on then. */
    @Volatile private var real: Pair<Long, Long>? = null
    private fun realNow(): Long? = real?.let { it.first + SystemClock.elapsedRealtime() - it.second }
    /** The clock can be shown: until then it's the time of the last switch-off (owner, 2026-12-29: "I saw the old clock"). */
    fun known(): Boolean = confirmed || real != null || carSetAt > 0

    /**
     * The car counts seconds (raw 0x328) and goes on while it's off: against the real time it moved by under a second in three days. The
     * difference is learned whenever the web gives the time; at the next power-on the first raw message then gives the exact time, in UTC.
     * After a battery change the count starts again: the time would lie before the [saved] one and isn't believed. Pure.
     */
    fun counterTime(counter: Long, offsetMs: Long, saved: Long): Long? {
        if (offsetMs <= 0) return null
        val t = counter * 1000 + offsetMs
        return t.takeIf { it >= maxOf(FLOOR, saved - 120_000) && (saved < FLOOR || it - saved < 183L * 86_400_000) }
    }

    /** Every counter message (about one a second, at speed fewer). */
    fun fromCounter(context: Context, counter: Long) {
        val sp = context.getSharedPreferences("core_dock", Context.MODE_PRIVATE)
        val old = sp.getLong("carCounter", 0)
        if (confirmed) {
            val o = (realNow() ?: return) - counter * 1000
            if (Math.abs(o - old) > 3_000) { sp.edit().putLong("carCounter", o).apply(); DebugLog.log("APP", "car's seconds counter learned${if (old > 0) ", it was ${(o - old) / 1000} s off" else ""}") }
            return
        }
        if (real != null) return
        val t = counterTime(counter, old, sp.getLong("goodTime", 0)) ?: return
        val up = SystemClock.elapsedRealtime()
        real = t to up
        val was = System.currentTimeMillis()
        if (Math.abs(was - t) < 2_000) return
        Thread {
            val ok = Root.run("date @${(realNow() ?: t) / 1000}")
            DebugLog.log("APP", "clock was ${java.util.Date(was)} → set from the car's seconds counter ${java.util.Date(t)} ${if (ok) "✓" else "✗ (no root)"} (${up / 1000} s after the start)")
        }.start()
    }

    fun fromCar(context: Context, car: Long) {
        val now = System.currentTimeMillis()
        val sp = context.getSharedPreferences("core_dock", Context.MODE_PRIVATE)
        if (real != null) return
        val t = carTime(now, sp.getLong("goodTime", 0), car, confirmed)
        DebugLog.change("APP", "car clock", if (t != null) "used" else if (confirmed) "not needed" else "right or not believable", java.util.Date(car).toString())
        val up = SystemClock.elapsedRealtime()
        if (t == null || carSetAt > 0 && up - carSetAt < 60_000) return
        carSetAt = up
        Thread {
            val ok = Root.run("date @${t / 1000}")
            DebugLog.log("APP", "clock was ${java.util.Date(now)} → set from the car's clock ${java.util.Date(t)} ${if (ok) "✓" else "✗ (no root)"} (${up / 1000} s after the start)")
        }.start()
    }

    const val OFF_MS = 30_000L
    const val MAX_TRIP_MS = 5_000L
    @Volatile private var webSetAt = -10 * 60_000L

    /** Every connection check (Wi-Fi doctor, worker thread). Plain HTTP works too, so a clock years out is fixed as well. */
    fun fromWeb(context: Context, header: Long, roundTripMs: Long) {
        val now = System.currentTimeMillis()
        if (header >= FLOOR && roundTripMs in 0..MAX_TRIP_MS) { real = (header + 500 + roundTripMs / 2) to SystemClock.elapsedRealtime(); confirmed = true }
        val t = webTime(now, header, roundTripMs) ?: return
        val up = SystemClock.elapsedRealtime()
        if (up - webSetAt < 60_000) return // at most once a minute
        webSetAt = up
        Thread {
            val ok = Root.run("date @${t / 1000}")
            DebugLog.log("APP", "clock was ${(now - t) / 1000} s ${if (now < t) "behind" else "ahead"} → set from the web's time ${if (ok) "✓" else "✗ (no root)"} (${up / 1000} s after the start)")
            if (ok) save(context.getSharedPreferences("core_dock", Context.MODE_PRIVATE))
        }.start()
    }

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        Thread({ runCatching { loop(app) }.onFailure { DebugLog.log("APP", "upkeep stopped: $it") } }, "upkeep").start()
    }

    private fun loop(app: Context) {
        val sp = app.getSharedPreferences("core_dock", Context.MODE_PRIVATE)
        while (Root.via().startsWith("none")) {
            // Without root the good time can still be remembered.
            save(sp)
            Thread.sleep(500)
        }
        // Root works: start the map area's ScreenHost now, while Car home's screen is still coming up (it took 2–3 s of the start).
        if (SystemClock.elapsedRealtime() < 3 * 60_000L && !CoreLink.screenHostUp()) Thread {
            val t = SystemClock.uptimeMillis(); val ok = CoreLink.startScreenHost(app)
            DebugLog.log("BOOT", "screen host started early: $ok in ${SystemClock.uptimeMillis() - t} ms (at ${com.docunest.dock.home.BootTrace.at()})")
            if (ok && Switches.on("early.waze")) runCatching { com.docunest.dock.home.EarlyZone.start(app) }.onFailure { DebugLog.log("BOOT", "early map app: ${it.javaClass.simpleName} ${it.message}") }
        }.start()
        // FindPenguins off for the first minute: its boot hook is off, but Android's job scheduler still woke it at 32 s
        // (2026-12-26). Switched off as soon as root works (~19 s), on again at 60 s ([late]).
        if (SystemClock.elapsedRealtime() < 55_000) Root.run("pm disable-user --user 0 $FP >/dev/null")
        var bad = System.currentTimeMillis() < FLOOR
        var fpAt = 0L
        var exempted = false
        while (true) {
            val now = System.currentTimeMillis()
            val fix = clockToSet(now, realNow() ?: sp.getLong("goodTime", 0))
            if (fix != null) {
                Root.run("date @${fix / 1000}")
                val ok = System.currentTimeMillis() >= FLOOR
                DebugLog.log("APP", "clock was ${java.util.Date(now)} → ${if (real != null) "the real time" else "last good time"} ${java.util.Date(fix)} ${if (ok) "✓" else "✗"} (${SystemClock.elapsedRealtime() / 1000} s after the start)")
            }
            if (System.currentTimeMillis() < FLOOR) bad = true
            else if (bad) {
                // The clock just became right: a GPS chip still searching must hear about it (never when it has a fix).
                bad = false
                if (Root.output("dumpsys location | grep -c '    gps: Location' || true")?.trim() == "0") {
                    Root.run("setprop ctl.restart gnss_service")
                    DebugLog.log("GPS", "clock is right again, no fix yet → GPS service restarted")
                }
            }
            val up = SystemClock.elapsedRealtime()
            // FindPenguins and Dock not at boot but 1 min after power-on (owner, 2026-12-26): their own boot hooks are switched
            // off; here they're switched on just long enough to start them. FindPenguins took half a core at 24 s while Waze started.
            if (up >= 60_000 && !lateStarted) {
                lateStarted = true
                LATE.forEach { late(it) }
                // Claude on the unit stays open from here on (an answer in seconds instead of ~12 s to start it each time).
                if (Switches.on("claude.resident")) Thread { runCatching { ClaudeCar.startLate(app) } }.start()
            }
            if (up >= 60_000 && up - fpAt >= 60_000) {
                fpAt = up
                save(sp)
                val on = runCatching { app.packageManager.getApplicationInfo(FP, 0).enabled }.getOrDefault(false)
                if (on) {
                    if (!exempted) {
                        exempted = true
                        Root.run("cmd appops set $FP RUN_ANY_IN_BACKGROUND allow", "dumpsys deviceidle whitelist +$FP >/dev/null", "am set-standby-bucket $FP active")
                    }
                    if (Root.output("pidof $FP || echo none")?.trim() == "none") {
                        DebugLog.log("APP", "FindPenguins wasn't running → started in the background")
                        late("$FP/com.findpenguins.events.StartupIntentReceiver")
                    }
                }
            }
            // The unit's own software resets the clock during its start: look often at first.
            Thread.sleep(if (up < 180_000) 3_000 else 30_000)
        }
    }

    /** Started 1 min after power-on instead of at boot (its boot hook is off): FindPenguins. (Dock was removed, 2026-12-26.) */
    private val LATE = listOf("$FP/com.findpenguins.events.StartupIntentReceiver")
    @Volatile private var lateStarted = false

    /** Its boot hook on, the boot message to it alone, and off again 10 s later. */
    private fun late(comp: String) {
        val ok = Root.run("pm enable ${comp.substringBefore('/')} >/dev/null", "pm enable $comp >/dev/null", "am broadcast -a android.intent.action.BOOT_COMPLETED -n $comp >/dev/null")
        DebugLog.log("APP", "started late (${SystemClock.elapsedRealtime() / 1000} s after power-on): ${comp.substringBefore('/')} ${if (ok) "✓" else "✗"}")
        Thread { Thread.sleep(10_000); Root.run("pm disable $comp >/dev/null") }.start()
    }

    private fun save(sp: android.content.SharedPreferences) {
        val now = System.currentTimeMillis()
        if (now >= FLOOR) sp.edit().putLong("goodTime", now).apply()
    }
}
