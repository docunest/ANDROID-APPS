package com.docunest.dock.home

import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import org.json.JSONObject
import java.util.Calendar

/**
 * Wi-Fi data used today and this month, all apps together, from Android's own counters (they survive
 * restarts). Needs usage access, which Car home gets once through Dock's root ([FloatButton]).
 */
object Usage {
    @Volatile private var cached: JSONObject? = null
    @Volatile private var at = 0L

    /** {today, month} in bytes; empty when Android doesn't give the numbers. Asked at most every 30 s. */
    fun wifi(context: Context): JSONObject {
        val now = System.currentTimeMillis()
        cached?.takeIf { now - at in 0..30_000 }?.let { return it }
        val o = JSONObject()
        runCatching {
            val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
            fun used(from: Long): Long {
                @Suppress("DEPRECATION")
                val b = nsm.querySummaryForDevice(ConnectivityManager.TYPE_WIFI, null, from, now)
                return b.rxBytes + b.txBytes
            }
            o.put("today", used(dayStart(now))).put("month", used(monthStart(now)))
        }.onFailure { HomeLog.add("WIFI", "data used: ${it.javaClass.simpleName} ${it.message}") }
        cached = o; at = now
        return o
    }

    fun dayStart(t: Long, c: Calendar = Calendar.getInstance()): Long = c.run {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        timeInMillis
    }

    fun monthStart(t: Long, c: Calendar = Calendar.getInstance()): Long {
        c.timeInMillis = dayStart(t, c)
        c.set(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }
}
