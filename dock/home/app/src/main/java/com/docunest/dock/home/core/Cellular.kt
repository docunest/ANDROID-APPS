package com.docunest.dock.home.core

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoWcdma
import android.telephony.ServiceState
import android.telephony.TelephonyManager

/**
 * The unit's own 4G modem as a coverage probe (owner, 2026-12-28: "Build no sim probe"). There is no SIM, but the
 * modem still listens for mobile networks (emergency-calls-only camping; seen 2026-12-23: LTE band 7, channel 2959).
 *
 * [coverage]: true = some mobile network is heard here, false = none (a dead spot for the iPhone too),
 * null = can't tell (radio off, no permission, not read yet). It hears every operator, not just the iPhone's,
 * so it's used only to calm the Wi-Fi doctor down in a dead spot, never to act more (dock/README.md).
 */
object Cellular {
    @Volatile var coverage: Boolean? = null; private set
    /** Strongest signal heard, dBm (LTE RSRP or GSM/WCDMA RSSI), or null. */
    @Volatile var dbm: Int? = null; private set
    /** "LTE", "WCDMA", "GSM" or "". */
    @Volatile var rat: String = ""; private set
    @Volatile var cells = 0; private set
    @Volatile var text = "Not read yet"; private set
    /** When [coverage] last changed (elapsedRealtime). */
    @Volatile var since = 0L; private set
    @Volatile var readAt = 0L; private set

    private const val EVERY_MS = 15_000L
    private var handler: Handler? = null

    fun start(app: Context) {
        if (handler != null) return
        val t = HandlerThread("cellular").apply { start() }
        val h = Handler(t.looper); handler = h
        val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        tmRef = tm
        val tick = object : Runnable {
            override fun run() {
                runCatching { read(tm) }.onFailure { DebugLog.change("CELL", "error", it.javaClass.simpleName, it.message ?: "") }
                h.postDelayed(this, EVERY_MS)
            }
        }
        h.postDelayed(tick, 3_000)
    }

    /** Ask again now (the Wi-Fi just dropped). */
    fun readNow() { val tm = tmRef ?: return; handler?.post { runCatching { read(tm) } } }
    @Volatile private var tmRef: TelephonyManager? = null

    private fun read(tm: TelephonyManager) {
        val ss: ServiceState? = runCatching { tm.serviceState }.getOrNull()
        val st = ss?.state
        val emergency = ss?.toString()?.contains("mIsEmergencyOnly=true") == true
        val list: List<CellInfo> = runCatching { tm.allCellInfo }.getOrNull().orEmpty()
        var best: Int? = null; var bestRat = ""
        for (c in list) {
            val (d, r) = when (c) {
                is CellInfoLte -> c.cellSignalStrength.dbm to "LTE"
                is CellInfoWcdma -> c.cellSignalStrength.dbm to "WCDMA"
                is CellInfoGsm -> c.cellSignalStrength.dbm to "GSM"
                else -> null to ""
            }
            if (d != null && d in -150..-30 && (best == null || d > best)) { best = d; bestRat = r }
        }
        if (best == null && Build.VERSION.SDK_INT >= 28) {
            runCatching { tm.signalStrength?.cellSignalStrengths }.getOrNull()?.forEach { s ->
                val d = s.dbm
                if (d in -150..-30 && (best == null || d > best!!)) { best = d; bestRat = s.javaClass.simpleName.removePrefix("CellSignalStrength").uppercase() }
            }
        }
        val cov: Boolean? = when {
            st == ServiceState.STATE_POWER_OFF -> null
            st == ServiceState.STATE_IN_SERVICE || emergency || best != null -> true
            ss != null -> false
            list.isNotEmpty() -> true
            else -> null
        }
        cells = list.size; dbm = best; rat = bestRat; readAt = SystemClock.elapsedRealtime()
        text = when (cov) {
            true -> "Mobile network heard here" + (best?.let { " ($bestRat $it dBm)" } ?: if (emergency) " (emergency only)" else "")
            false -> "No mobile network here (dead spot)"
            null -> if (st == ServiceState.STATE_POWER_OFF) "The unit's 4G radio is off" else "Can't read the unit's 4G radio"
        }
        if (cov != coverage) since = readAt
        coverage = cov
        DebugLog.change("CELL", "coverage", when (cov) { true -> "yes"; false -> "NONE"; null -> "unknown" },
            "${text} · state ${st ?: "?"} · emergency $emergency · ${list.size} cells")
    }
}
