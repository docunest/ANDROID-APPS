package com.docunest.dock

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * The only door between Dock (v1) and Car home (v2, `com.docunest.dock.home`, its own APK in
 * dock/home/). Locked with a signature permission: only apps signed with Dock's key get in.
 * v2 shares no code with Dock; it asks here for what Dock already measures or may do:
 *
 *  - `status`   Wi-Fi and GPS levels as the button's ring sees them (same judges, [WifiDot], [GpsDot]).
 *  - `fixGps` / `fixWifi`  start the doctors' fixing (what tapping the status pills means).
 *  - `openDoctor` (arg gps|wifi|debug)  Dock's own doctor screen.
 *  - `places` / `pois` (arg "<lat> <lng> <km>")  read-only copies of Dock's places sent to the car
 *    and its offline POI index, for Car home's Bookmarks and Explore.
 *  - `log` (arg = one line)  Car home's events in Dock's debug log (uploaded with it).
 *  - `freeform` (arg "<package> <l> <t> <r> <b>")  that app's running task into a freeform window
 *    with these bounds ([RootSplit]), keeping its state (a running route).
 *  - `root` (arg = one of [ROOT_ALLOWED])  a short allowlist of root commands Car home needs
 *    (freeform windows, moving its zone windows, granting its own permissions). Nothing else.
 *
 * If Car home breaks, Dock is untouched: this file only reads state and starts what Dock's own
 * buttons start.
 */
class HomeLink : ContentProvider() {
    /** Written by [DockService] once a second (its ring refresh). */
    object Now {
        @Volatile var gps: GpsDot.Level? = null
        @Volatile var wifi: WifiDot.Level? = null
        @Volatile var gpsAccuracyM: Float? = null
        @Volatile var gpsFixAgeMs: Long? = null
        @Volatile var at = 0L
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val app = ctx.applicationContext
        val out = Bundle()
        when (method) {
            "status" -> {
                val age = android.os.SystemClock.elapsedRealtime() - Now.at
                out.putBoolean("dockRunning", Now.at > 0 && age < 5_000)
                Now.gps?.let { out.putString("gps", it.name); out.putString("gpsLabel", it.label) }
                Now.wifi?.let { out.putString("wifi", it.name); out.putString("wifiLabel", it.label) }
                Now.gpsAccuracyM?.let { out.putFloat("gpsAccuracyM", it) }
                Now.gpsFixAgeMs?.let { out.putLong("gpsFixAgeMs", it) }
                val w = WifiDoctor
                out.putBoolean("wifiConnected", w.connected)
                w.ssid?.let { out.putString("ssid", it) }
                out.putInt("rssi", w.rssi)
                w.internet?.let { out.putBoolean("internet", it) }
                out.putString("link", w.link.text())
                out.putString("verdict", w.verdict.text)
                out.putBoolean("gpsFixing", GpsDoctor.running)
                out.putString("gpsSummary", GpsDoctor.summary)
                out.putString("rootVia", Root.via())
                out.putInt("dockVersion", BuildConfig.VERSION_CODE)
            }
            "fixGps" -> main.post {
                DebugLog.log("HOME", "Car home asked: fix GPS")
                GpsDoctor.watch(app, "home")
                GpsDoctor.fix(app)
                main.postDelayed({ GpsDoctor.unwatch(app, "home") }, 10 * 60_000L)
            }
            "fixWifi" -> main.post {
                DebugLog.log("HOME", "Car home asked: fix Wi-Fi")
                WifiDoctor.checkNow()
            }
            // Places sent to the car (the same list as Dock's panel), read-only, for Car home's Bookmarks.
            "places" -> {
                Store.init(app)
                val arr = org.json.JSONArray()
                Store.all().forEach { i ->
                    arr.put(org.json.JSONObject().put("id", i.id).put("title", i.title).put("lat", i.lat ?: org.json.JSONObject.NULL).put("lng", i.lng ?: org.json.JSONObject.NULL)
                        .put("address", i.address ?: "").put("icon", i.kindIcon).put("pinned", i.pinned).put("new", i.isNew).put("approx", i.approximate)
                        .put("created", i.createdAt).put("opened", i.openedAt ?: 0L).put("kind", i.kind))
                }
                out.putString("json", arr.toString())
            }
            // Dock's offline POI index around "<lat> <lng> <km>", for Car home's Explore.
            "pois" -> {
                val p = arg.orEmpty().split(' ').mapNotNull { it.toDoubleOrNull() }
                if (p.size == 3) {
                    val (lat, lng, km) = p
                    val dLat = km / 111.0
                    val dLng = km / (111.0 * kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.1))
                    val layers = OfflinePois.GROUPS.filter { it.id != "parking" }.flatMap { it.layers }
                    val arr = org.json.JSONArray()
                    OfflinePois.inBox(app, lat - dLat, lat + dLat, lng - dLng, lng + dLng, layers, perLayer = 60).forEach { q ->
                        arr.put(org.json.JSONObject().put("osm", q.osm).put("layer", q.layer).put("lat", q.lat).put("lng", q.lng)
                            .put("title", q.title).put("icon", q.icon).put("info", q.info ?: "").put("label", OfflinePois.LABEL[q.layer] ?: q.layer))
                    }
                    out.putString("json", arr.toString())
                    out.putBoolean("packs", OfflinePois.available(app))
                }
            }
            // Car home's own events (which way the primary app was placed, …) in Dock's debug log.
            "log" -> DebugLog.log("HOME", arg.orEmpty().take(500))
            "openDoctor" -> {
                val cls = when (arg) {
                    "gps" -> GpsDoctorActivity::class.java
                    "wifi" -> WifiDoctorActivity::class.java
                    else -> DebugActivity::class.java
                }
                ctx.startActivity(Intent(ctx, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            // Put <package>'s running task into a freeform window: "<package> <l> <t> <r> <b>".
            "freeform" -> {
                val a = arg.orEmpty()
                if (!Regex("[A-Za-z0-9_.]+ -?\\d+ -?\\d+ -?\\d+ -?\\d+").matches(a)) {
                    out.putString("out", "bad request")
                } else {
                    AdbShell.init(app)
                    val apk = app.applicationInfo.sourceDir
                    val r = Root.output("CLASSPATH=$apk app_process /system/bin ${RootSplit::class.java.name} freeform $a")?.trim()?.lines()?.lastOrNull()
                    DebugLog.log("HOME", "freeform $a → $r")
                    out.putBoolean("ok", r?.startsWith("ok") == true)
                    out.putString("out", r.orEmpty())
                }
            }
            // The app's task fills its display: "<package>" (after it moved onto Car home's display).
            "fullscreen" -> {
                val a = arg.orEmpty()
                if (!Regex("[A-Za-z0-9_.]+").matches(a)) {
                    out.putString("out", "bad request")
                } else {
                    AdbShell.init(app)
                    val apk = app.applicationInfo.sourceDir
                    val r = Root.output("CLASSPATH=$apk app_process /system/bin ${RootSplit::class.java.name} fullscreen $a")?.trim()?.lines()?.lastOrNull()
                    DebugLog.log("HOME", "fullscreen $a → $r")
                    out.putBoolean("ok", r?.startsWith("ok") == true)
                    out.putString("out", r.orEmpty())
                }
            }
            "root" -> {
                val cmd = arg.orEmpty()
                val ok = rootAllowed(cmd)
                DebugLog.log("HOME", "root ${if (ok) "" else "REFUSED "}$cmd")
                if (ok) {
                    AdbShell.init(app) // the provider may be the first thing that woke Dock's process
                    val r = Root.output(cmd)
                    out.putBoolean("ok", r != null)
                    out.putString("out", r.orEmpty().take(64_000))
                } else {
                    out.putBoolean("ok", false)
                    out.putString("out", "not allowed")
                }
            }
            else -> return null
        }
        return out
    }

    // Not a data provider: everything goes through call().
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        private val main by lazy { Handler(Looper.getMainLooper()) }
        const val HOME_PACKAGE = "com.docunest.dock.home"

        private val component = Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+")
        private val ROOT_ALLOWED = listOf(
            // Freeform windows for the primary zone (read at runtime on Android 10+).
            Regex("settings put global (enable_freeform_support|force_resizable_activities) [01]"),
            // ActivityView embedding (phase 2).
            Regex("settings put global hidden_api_policy [0-3]"),
            Regex("pm grant $HOME_PACKAGE android\\.permission\\.[A-Z_]+"),
            Regex("appops set $HOME_PACKAGE [A-Z_]+ allow"),
            // Window state, read-only.
            Regex("dumpsys activity (activities|recents)"),
            Regex("am stack list"),
            // Put an app into the zone: start it freeform, move/resize its task.
            Regex("am start (--windowingMode [15] |--display \\d+ )?-n ${component.pattern}"),
            // Embedding: move a task's stack onto Car home's virtual display (or back to 0), touch it.
            Regex("am display move-stack \\d+ \\d+"),
            Regex("input -d \\d+ (tap \\d+ \\d+|swipe \\d+ \\d+ \\d+ \\d+ \\d+)"),
            Regex("am task resize \\d+ -?\\d+ -?\\d+ -?\\d+ -?\\d+"),
            Regex("am stack move-task \\d+ \\d+ (true|false)"),
        )

        /** Exactly one allowed command: no `;`, pipes or substitutions can sneak through a full match. */
        fun rootAllowed(cmd: String): Boolean = ROOT_ALLOWED.any { it.matches(cmd) }
    }
}
