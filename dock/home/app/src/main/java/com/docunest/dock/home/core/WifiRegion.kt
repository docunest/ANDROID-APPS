package com.docunest.dock.home.core

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONObject

/**
 * Wi-Fi region (owner, 2026-12-26: "option to select the region so I can control it as I travel").
 * The region sets which channels and how much transmit power the Wi-Fi chip may use. "auto" follows
 * the country the car is in (Android's geocoder at the last position); a country code is the owner's
 * choice and stays until changed. Applied as root, checked every 10 min and after a change: Android
 * resets it when Wi-Fi restarts. The allowed power per country comes from Linux's rules database
 * (assets/home/wifiregions.json: code → [name, 2.4 GHz mW, 5 GHz max mW]).
 */
object WifiRegion {
    private const val KEY = "wifiRegion"
    private lateinit var app: Context
    private val worker by lazy { Handler(HandlerThread("wifi-region").apply { start() }.looper) }
    private var table: JSONObject? = null

    @Volatile var reported: String? = null; private set
    @Volatile var gpsCountry: String? = null; private set
    @Volatile var lastResult = ""; private set
    @Volatile private var appliedTarget: String? = null
    private var geoCell = ""

    fun start(context: Context) {
        app = context.applicationContext
        gpsCountry = sp().getString("$KEY.gps", null)
        worker.postDelayed(tick, 90_000) // root is ready by then
    }

    private fun sp() = app.getSharedPreferences("core_dock", Context.MODE_PRIVATE)

    /** "auto" or a 2-letter code. */
    var choice: String
        get() = sp().getString(KEY, "auto") ?: "auto"
        private set(v) { sp().edit().putString(KEY, v).apply() }

    fun target(): String? = choice.takeIf { it != "auto" } ?: gpsCountry

    fun choose(v: String) {
        val c = if (v == "auto") "auto" else v.uppercase().takeIf { Regex("[A-Z]{2}").matches(it) } ?: return
        choice = c
        DebugLog.log("WIFI", "region: owner chose $c")
        appliedTarget = null
        worker.removeCallbacks(tick); worker.post(tick)
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            runCatching { step() }.onFailure { DebugLog.log("WIFI", "region: ${it.javaClass.simpleName} ${it.message}") }
            worker.postDelayed(this, 10 * 60_000L)
        }
    }

    private fun step() {
        locate()
        val want = target() ?: return
        val now = root("getcountry")?.removePrefix("country ")?.takeIf { it != "?" }
        reported = now
        if (now.equals(want, true) && appliedTarget == want) return
        if (now.equals(want, true)) { appliedTarget = want; return }
        // 1) Android's own setter (Android 10 and older), 2) the telephony broadcast Android 10 listens to,
        // 3) the newer shell command (Android 11+), 4) the driver and the kernel's regulatory hint.
        val r = root("country $want") ?: "root refused"
        var got = Regex("country (\\S+)").find(r)?.groupValues?.get(1)
        var how = r.substringBefore(" country")
        if (!got.equals(want, true)) {
            Root.run(
                "am broadcast -a android.telephony.action.NETWORK_COUNTRY_CHANGED --es android.telephony.extra.NETWORK_COUNTRY ${want.lowercase()} >/dev/null 2>&1",
                "cmd wifi force-country-code enabled $want >/dev/null 2>&1", "true",
            )
            Thread.sleep(1500)
            got = root("getcountry")?.removePrefix("country ")
            how = "broadcast"
        }
        // The driver itself (Qualcomm prima takes "COUNTRY XX" through wpa_supplicant) and the kernel.
        val drv = Root.output(
            "for s in /data/vendor/wifi/wpa/sockets /data/misc/wifi/sockets; do [ -e \$s/wlan0 ] && wpa_cli -p \$s -i wlan0 DRIVER COUNTRY $want 2>&1 | tail -1; done",
            "iw reg set $want 2>&1 | tail -1", "iw reg get 2>/dev/null | grep -m1 country", "true",
        )?.lines()?.filter { it.isNotBlank() }?.joinToString(" | ")?.take(160) ?: ""
        reported = got?.takeIf { it != "?" }
        appliedTarget = want
        lastResult = if (got.equals(want, true)) "set to $want" else "asked for $want, Android reports ${got ?: "nothing"}"
        DebugLog.log("WIFI", "region: $lastResult ($how) · driver: ${drv.ifEmpty { "–" }}")
    }

    /** The country at the last position, looked up again only when the car moved to another ~20 km cell. */
    private fun locate() {
        val l = Locator.last ?: Locator.lastKnownAny(app) ?: return
        val cell = "%.1f,%.1f".format(java.util.Locale.US, Math.round(l.latitude * 5) / 5.0, Math.round(l.longitude * 5) / 5.0)
        if (cell == geoCell) return
        val cc = runCatching {
            @Suppress("DEPRECATION")
            android.location.Geocoder(app, java.util.Locale.ENGLISH).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull()?.countryCode
        }.getOrNull()?.uppercase() ?: return
        geoCell = cell
        if (cc != gpsCountry) {
            DebugLog.log("WIFI", "region: the car is in $cc (was ${gpsCountry ?: "unknown"})")
            gpsCountry = cc
            sp().edit().putString("$KEY.gps", cc).apply()
        }
    }

    private fun root(args: String): String? =
        Root.output("CLASSPATH=${app.applicationInfo.sourceDir} app_process /system/bin ${RootWifi::class.java.name} $args")
            ?.lines()?.lastOrNull { it.isNotBlank() }?.trim()

    private fun limits(cc: String?): org.json.JSONArray? {
        if (cc == null) return null
        val t = table ?: runCatching { JSONObject(app.assets.open("home/wifiregions.json").bufferedReader().readText()) }.getOrNull()?.also { table = it }
        return t?.optJSONArray(cc)
    }

    /** For the Wi-Fi page. */
    fun json(): JSONObject {
        val t = target()
        val l = limits(t)
        return JSONObject().put("choice", choice).put("target", t ?: "").put("name", l?.optString(0) ?: t ?: "")
            .put("mw24", l?.optInt(1) ?: JSONObject.NULL).put("mw5", l?.optInt(2) ?: JSONObject.NULL)
            .put("gps", gpsCountry ?: "").put("reported", reported ?: "").put("result", lastResult)
    }
}
