package com.docunest.dock.home.core

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/**
 * Making a sent link actually land in Waze.
 *
 * What the unit shows (logs 2026-11-17 … 11-28): a Waze that is already running sometimes swallows a
 * link — Android hands it over, Waze's Java side even says "URL to handle", but Waze's engine never
 * applies it, so nothing happens however often the owner taps (4 taps on 2026-11-28 12:56–12:58).
 * Only a Waze restart helps. When Waze does take a link, its engine logs it within 0–2 s
 * ("Url is not valid … Falling back to init" from urlscheme.cc, then "Executing query"); every link
 * that worked on 11-18/11-20 had that line, the stuck ones (11-20 08:30, 09:05) didn't.
 *
 * So after each link ([check]): if Waze's engine logs the link within [RECEIPT_MS] → done, never touch
 * Waze again for it, however long the route planning or the preview takes (that was the old 12 s
 * check's mistake: it waited for the *search/drive*, not for the receipt). If Waze's log keeps going
 * but the link never reaches the engine → Waze is stuck: Car home restarts it and sends again (HomeActivity.restartMap).
 * If Waze's log is silent (can't read it / Waze not up) → leave Waze alone.
 */
object WazeLinkCheck {
    /** Waze's engine logs a link within 0–2 s; the log is read every 2 s. A Waze that is still starting gets longer. */
    const val RECEIPT_MS = 8_000L
    const val COLD_RECEIPT_MS = 25_000L
    @Volatile private var gotAt = 0L
    @Volatile private var linesSince = 0
    @Volatile private var pendingSeq = 0

    /** Every line of Waze's log (from [Police]'s reader, worker thread). */
    fun line(l: String) {
        linesSince++
        val now = System.currentTimeMillis()
        if (reachedEngine(l)) {
            if (gotAt < now - 1_000) DebugLog.log("NAV", "Waze: " + l.substringAfter("] ").take(160))
            gotAt = now
        }
    }

    /** Waze's engine has the link (it may still be planning, or showing the route to confirm). */
    fun reachedEngine(l: String) = l.contains("urlscheme_apply") || l.contains("Url is not valid") ||
        l.contains("Falling back to init") || tookLink(l) || startedNavigation(l) || l.contains("Auto nav to address")
    /** Waze started the search for a link. */
    fun tookLink(l: String) = l.contains("Executing query:")
    /** Waze started driving from a link. */
    fun startedNavigation(l: String) = l.contains("startNavigationFlow") && l.contains("caller=DeepLink")

    /** From "<process start in 1/100 s since power-on> <uptime s>" (empty = Waze not running): still starting? */
    fun coldStart(startAndUptime: String?): Boolean {
        val p = startAndUptime?.split(' ')?.mapNotNull { it.toDoubleOrNull() } ?: return true
        if (p.size < 2) return true
        return p[1] - p[0] / 100.0 < 90
    }

    enum class Verdict { GOT_IT, STUCK, CANT_TELL }
    /** After the wait: Waze's engine logged the link → fine; Waze logged other things but not the link → stuck. */
    fun verdict(gotIt: Boolean, linesSince: Int): Verdict = when {
        gotIt -> Verdict.GOT_IT
        linesSince == 0 -> Verdict.CANT_TELL
        else -> Verdict.STUCK
    }

    /** Car home sent [uri] to Waze: did it reach Waze's engine? Blocks up to [COLD_RECEIPT_MS]. A newer link makes this one CANT_TELL. */
    fun check(uri: String): Verdict {
        val seq = ++pendingSeq
        val sentAt = System.currentTimeMillis()
        linesSince = 0
        DebugLog.log("NAV", "sent to Waze: $uri")
        // Starting = not running, or running for under 90 s (2026-12-26: Waze 3 s old got 8 s, was "stuck", was restarted).
        val age = Root.output("p=\$(pidof com.waze); [ -n \"\$p\" ] && echo \$(cut -d' ' -f22 /proc/\$p/stat) \$(cut -d' ' -f1 /proc/uptime)")?.trim()
        // And the first 3 min after power-on: Waze is starting then, whatever its process says (2026-12-26: "stuck" at 58 s again).
        val cold = coldStart(age) || android.os.SystemClock.elapsedRealtime() < 180_000
        DebugLog.log("NAV", "Waze ${if (cold) "is starting" else "was running"} (${age ?: "no process"}): waiting up to ${(if (cold) COLD_RECEIPT_MS else RECEIPT_MS) / 1000} s for it to take the link")
        val until = sentAt + if (cold) COLD_RECEIPT_MS else RECEIPT_MS
        while (System.currentTimeMillis() < until && gotAt < sentAt && seq == pendingSeq) Thread.sleep(500)
        if (seq != pendingSeq) return Verdict.CANT_TELL
        val v = verdict(gotAt >= sentAt, linesSince)
        DebugLog.log("NAV", when (v) {
            Verdict.GOT_IT -> "Waze got the link after ${(gotAt - sentAt) / 1000} s${if (cold) " (Waze was starting)" else ""}"
            Verdict.CANT_TELL -> "no Waze log lines since the link: can't tell, leaving Waze alone"
            Verdict.STUCK -> "Waze stuck: $linesSince log lines but the link never reached its engine"
        })
        return v
    }
}
