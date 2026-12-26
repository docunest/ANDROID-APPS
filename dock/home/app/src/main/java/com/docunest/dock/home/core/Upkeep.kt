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
    const val OFF_MS = 30_000L
    const val MAX_TRIP_MS = 5_000L
    @Volatile private var webSetAt = -10 * 60_000L

    /** Every connection check (Wi-Fi doctor, worker thread). Plain HTTP works too, so a clock years out is fixed as well. */
    fun fromWeb(context: Context, header: Long, roundTripMs: Long) {
        val now = System.currentTimeMillis()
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
        }.start()
        var bad = System.currentTimeMillis() < FLOOR
        var fpAt = 0L
        var exempted = false
        while (true) {
            val now = System.currentTimeMillis()
            val fix = clockToSet(now, sp.getLong("goodTime", 0))
            if (fix != null) {
                Root.run("date @${fix / 1000}")
                val ok = System.currentTimeMillis() >= FLOOR
                DebugLog.log("APP", "clock was ${java.util.Date(now)} → last good time ${java.util.Date(fix)} ${if (ok) "✓" else "✗"} (${SystemClock.elapsedRealtime() / 1000} s after the start)")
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
            // FindPenguins not before 2 min after power-on: at 24 s it took half a core while Waze was starting (2026-12-26).
            if (up >= 120_000 && up - fpAt >= 60_000) {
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
                        Root.run("am broadcast -a android.intent.action.BOOT_COMPLETED -n $FP/com.findpenguins.events.StartupIntentReceiver")
                    }
                }
            }
            // The unit's own software resets the clock during its start: look often at first.
            Thread.sleep(if (up < 180_000) 3_000 else 30_000)
        }
    }

    private fun save(sp: android.content.SharedPreferences) {
        val now = System.currentTimeMillis()
        if (now >= FLOOR) sp.edit().putLong("goodTime", now).apply()
    }
}
