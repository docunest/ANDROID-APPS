package com.docunest.dock.home.core

import com.docunest.dock.home.BuildConfig
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * The door between Car home's screen and its background part (this package, process ":core"): what the old Dock app did until
 * 2026-12-23, moved here whole. A process of its own, so a crash or an update of one doesn't take the other's work down.
 * Callers: Car home's `DockLink`, and the old Dock's "are you there?" (`ping`). Locked with a signature permission.
 * `root` takes only what [ROOT_ALLOWED] and [CarApi] list.
 */
class CoreLink : ContentProvider() {
    /** Written by [CoreService] once a second (its ring refresh). */
    object Now {
        @Volatile var gps: GpsDot.Level? = null
        @Volatile var wifi: WifiDot.Level? = null
        @Volatile var gpsAccuracyM: Float? = null
        @Volatile var gpsFixAgeMs: Long? = null
        @Volatile var at = 0L
        /** Car home asks for the status once a second while it is on screen ("visible"). */
        @Volatile var homeSeenAt = 0L
        val homeOnScreen get() = homeSeenAt > 0 && android.os.SystemClock.elapsedRealtime() - homeSeenAt < 4_000
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val app = ctx.applicationContext
        val out = Bundle()
        // Until the old Dock has handed over, nothing here may run (above all no root with a new key: the unit would ask "Allow?").
        if (method == "ping") { out.putBoolean("ready", Core.ready); out.putBoolean("started", Core.started); out.putInt("build", BuildConfig.VERSION_CODE); return out }
        if (!Core.started) return null
        when (method) {
            // Car home gave Waze a link: "GOT_IT", "STUCK" or "CANT_TELL" (WazeLinkCheck). Takes a while.
            "wazeSent" -> out.putString("verdict", WazeLinkCheck.check(arg.orEmpty()).name)
            "status" -> {
                if (arg == "visible") Now.homeSeenAt = android.os.SystemClock.elapsedRealtime()
                val age = android.os.SystemClock.elapsedRealtime() - Now.at
                out.putBoolean("dockRunning", Now.at > 0 && age < 5_000)
                Now.gps?.let { out.putString("gps", it.name); out.putString("gpsLabel", it.label) }
                Now.wifi?.let { out.putString("wifi", it.name); out.putString("wifiLabel", it.label) }
                Now.gpsAccuracyM?.let { out.putFloat("gpsAccuracyM", it) }
                Now.gpsFixAgeMs?.let { out.putLong("gpsFixAgeMs", it) }
                val w = WifiDoctor
                out.putBoolean("wifiConnected", w.connected)
                Cellular.coverage?.let { out.putBoolean("cell", it) }
                out.putString("cellText", Cellular.text)
                w.ssid?.let { out.putString("ssid", it) }
                out.putInt("rssi", w.rssi)
                w.internet?.let { out.putBoolean("internet", it) }
                out.putString("link", w.link.text())
                out.putString("verdict", w.verdict.text)
                out.putBoolean("gpsFixing", GpsDoctor.running)
                out.putString("gpsSummary", GpsDoctor.summary)
                out.putString("rootVia", Root.via())
                out.putInt("dockVersion", BuildConfig.VERSION_CODE)
                out.putBoolean("wazeGuiding", WazeRoute.guiding())
                out.putInt("claudeSaves", ClaudeCar.saves)
                // The Wi-Fi icon's reasons (owner, 2026-12-26): is the phone on Bluetooth, is a kick running, did it fail.
                val now = android.os.SystemClock.elapsedRealtime()
                out.putBoolean("btModule", GocBt.present())
                out.putBoolean("btPhone", if (GocBt.present()) GocBt.state.phoneConnected else BtKick.phone != null)
                out.putBoolean("btPaused", BtPause.on)
                out.putBoolean("kicking", GocBt.kickAt > 0 && now - GocBt.kickAt < GocBt.BACK_MS && GocBt.backAfterMs == null)
                out.putBoolean("kickNotBack", GocBt.notBack && now - GocBt.kickAt < 10 * 60_000L)
                out.putBoolean("kickWaiting", BtKick.pendingAt > 0)
                out.putLong("downS", if (!w.connected && w.downSince > 0) (now - w.downSince) / 1000 else -1)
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
            // Car home's Wi-Fi page: state, networks in range, what's being fixed; and its buttons.
            "wifi" -> {
                WifiDoctor.pageOpen()
                out.putString("json", WifiPage.json(app))
            }
            "wifiDo" -> out.putBoolean("ok", WifiPage.act(app, arg.orEmpty()))
            // Where the van is going (Waze's destination or the place picked in Dock), the route, what's left.
            "trip" -> {
                Trip.init(app)
                Trip.quick(app)
                val d = Trip.dest
                val o = org.json.JSONObject()
                if (d != null) {
                    o.put("dest", org.json.JSONObject().put("lat", d.lat).put("lng", d.lng).put("title", d.title).put("source", d.source).put("at", d.at))
                    Trip.start?.let { o.put("start", org.json.JSONArray().put(it.first).put(it.second)) }
                    Trip.route?.let { r ->
                        val step = maxOf(1, r.lat.size / 400)
                        val line = org.json.JSONArray()
                        for (i in r.lat.indices) if (i % step == 0 || i == r.lat.size - 1) line.put(org.json.JSONArray().put(r.lat[i]).put(r.lng[i]))
                        // The last 6 km with every point, for Car home's "Last 5 km" map: thinned out, a town's loops are gone.
                        val end = java.util.LinkedList<org.json.JSONArray>(); var back = 0.0
                        for (i in r.lat.indices.reversed()) {
                            if (i < r.lat.size - 1) back += RouteGeo.distM(r.lat[i], r.lng[i], r.lat[i + 1], r.lng[i + 1])
                            if (back > 6_000 || end.size > 1500) break
                            end.addFirst(org.json.JSONArray().put(r.lat[i]).put(r.lng[i]))
                        }
                        o.put("end", org.json.JSONArray(end as Collection<*>))
                        o.put("route", line).put("straight", r.straight).put("lengthM", r.lengthM).put("durationS", r.durationS ?: org.json.JSONObject.NULL)
                    }
                    Trip.here(app)?.let { h -> Trip.progress(h.latitude, h.longitude)?.let { p -> o.put("alongM", p.alongM).put("leftM", p.leftM).put("offM", p.offM) } }
                }
                o.put("status", Trip.status)
                out.putString("json", o.toString())
            }
            // The GPS doctor as data, for Car home's own GPS page (sky plot, table, why, fixing, parked position).
            "gps" -> {
                val g = GpsDoctor
                val now = System.currentTimeMillis()
                val up = android.os.SystemClock.elapsedRealtime() // the doctor's fixAt is on this clock
                val sats = org.json.JSONArray()
                g.sats.forEach { s -> sats.put(org.json.JSONObject().put("sys", s.system).put("id", s.svid).put("cn0", s.cn0).put("used", s.used).put("eph", s.eph).put("az", s.az).put("el", s.el)) }
                val rows = org.json.JSONArray()
                Sky.rows(g.sats).forEach { r -> rows.put(org.json.JSONObject().put("sys", r.system).put("heard", r.heard).put("strong", r.strong).put("orbits", r.withOrbits).put("used", r.used).put("best", r.bestCn0)) }
                val fix = g.fix
                val parked = ParkedPosition.saved(app)
                val o = org.json.JSONObject().put("sats", sats).put("rows", rows)
                    .put("why", org.json.JSONArray(Sky.explain(g.sats, fix != null && up - g.fixAt < 15_000)))
                    .put("heard", g.satsHeard).put("used", g.satsUsed).put("strong", g.strongSats)
                    .put("fixAgeS", if (g.fixAt > 0) (up - g.fixAt) / 1000 else org.json.JSONObject.NULL)
                    .put("acc", fix?.takeIf { it.hasAccuracy() }?.accuracy ?: org.json.JSONObject.NULL)
                    .put("ttffS", g.ttffMs?.let { it / 1000 } ?: org.json.JSONObject.NULL)
                    .put("running", g.running).put("auto", g.auto).put("summary", g.summary)
                    .put("log", org.json.JSONArray(g.logLines().takeLast(10)))
                    .put("mocking", ParkedPosition.mocking).put("parkedHolds", ParkedPosition.holdsGps).put("parkedProblem", ParkedPosition.problem)
                    .put("parkedSavedAgoMin", parked?.let { (now - it.at) / 60_000 } ?: org.json.JSONObject.NULL)
                    .put("autoDoctor", AutoDoctor.call?.mode?.name ?: "")
                out.putString("json", o.toString())
            }
            "fixGpsStop" -> main.post { GpsDoctor.cancel() }
            // Parked position (cold start in a garage): hand back to the real GPS, or use it now.
            "unpark" -> main.post { ParkedPosition.stop("Car home: use the real GPS") }
            "park" -> main.post { ParkedPosition.useNow(app) }
            // The Car page ([CarFeed]): live values, charts, refuels, the awake check.
            "car" -> out.putString("json", CarFeed.json(arg.orEmpty()))
            "carDo" -> out.putBoolean("ok", runCatching { CarFeed.act(org.json.JSONObject(arg ?: "{}")) }.getOrDefault(false))
            // Offline POI packs, for Explore: what's there, and one "Download now".
            "packs" -> {
                val inst = OfflinePacks.installed(app)
                val o = org.json.JSONObject().put("status", OfflinePacks.status).put("busy", OfflinePacks.busy)
                    .put("installed", org.json.JSONArray(inst.keys.toList()))
                    .put("countries", org.json.JSONObject(OfflinePacks.COUNTRIES as Map<*, *>))
                OfflinePacks.progress?.let { (cc, f) -> o.put("progressCc", cc).put("progress", f.toDouble()) }
                out.putString("json", o.toString())
            }
            "packsInstall" -> main.post { DebugLog.log("HOME", "Car home: download offline map data now"); OfflinePacks.install(app, now = true, country = arg) }
            // Places sent to the car (the same list as Dock's panel), read-only, for Car home's Bookmarks.
            "sync" -> { Store.init(app); Sync.pollSoon(); out.putBoolean("ok", true) } // Bookmarks opened or refreshed by hand
            "places" -> {
                Store.init(app)
                out.putString("status", Store.status)
                val arr = org.json.JSONArray()
                Store.all().forEach { i ->
                    arr.put(org.json.JSONObject().put("id", i.id).put("title", i.title).put("lat", i.lat ?: org.json.JSONObject.NULL).put("lng", i.lng ?: org.json.JSONObject.NULL)
                        .put("address", i.address ?: "").put("icon", i.kindIcon).put("pinned", i.pinned).put("new", i.isNew).put("approx", i.approximate)
                        .put("created", i.createdAt).put("opened", i.openedAt ?: 0L).put("kind", i.kind)
                        .put("category", i.category ?: "").put("bigCity", i.bigCity)
                        // The link itself: Car home plays YouTube links and opens web links in a browser.
                        .put("url", i.sourceUrl ?: "").put("resolved", i.resolvedUrl ?: ""))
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
            // Explore: "south north west east perLayer layer,layer…" → places with opening hours (OfflinePois.explore).
            "explore" -> {
                val a = arg.orEmpty().split(' ')
                val b = a.take(4).mapNotNull { it.toDoubleOrNull() }
                if (a.size == 6 && b.size == 4) {
                    val known = a[5].split(',').filter { it in OfflinePois.ICON }
                    out.putString("json", OfflinePois.explore(app, b[0], b[1], b[2], b[3], known, a[4].toIntOrNull() ?: 60).toString())
                    out.putBoolean("packs", OfflinePois.available(app))
                    out.putString("old", OfflinePois.old(app).joinToString(","))
                }
            }
            // MapPal's address and the car's dock token: Car home syncs its radio taste and drives with MapPal.
            "api" -> {
                val p = Prefs(app)
                out.putString("url", p.serverUrl)
                out.putString("token", p.token)
            }
            // Car home's floating button navigated to a sent place: opened (MapPal), and it's the trip's destination.
            "opened" -> {
                Store.init(app)
                Store.all().firstOrNull { it.id == arg }?.let { i ->
                    if (i.lat != null && i.lng != null) Trip.setDockDestination(app, i.lat, i.lng, i.title)
                    Sync.patch(i.id, org.json.JSONObject().put("opened", true))
                    out.putBoolean("ok", true)
                }
            }
            // Car home's Bookmarks: "this is a campsite" / "it isn't" — "<id> <category>", kept as the owner's own in MapPal.
            "category" -> {
                val (id, cat) = arg.orEmpty().split(' ', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                Store.init(app)
                if (cat in Kinds.ORDER && Store.get(id) != null) {
                    Sync.patch(id, org.json.JSONObject().put("category", cat))
                    out.putBoolean("ok", true)
                }
            }
            // A YouTube video bookmarked while it plays: MapPal names it, and it's in the list of links sent to the car.
            "ytMark" -> { Store.init(app); out.putBoolean("ok", Sync.markVideo(app, arg.orEmpty())) }
            "ytUnmark" -> { Store.init(app); Sync.unmarkVideo(arg.orEmpty()); out.putBoolean("ok", true) }
            "log" -> DebugLog.log("HOME", arg.orEmpty().take(500))
            "openDoctor" -> {
                val cls = when (arg) {
                    "gps" -> GpsDoctorActivity::class.java
                    "wifi" -> WifiDoctorActivity::class.java
                    "settings" -> SettingsActivity::class.java
                    "net" -> NetDashActivity::class.java
                    "fix" -> FixReportActivity::class.java
                    "offline" -> OfflineDataActivity::class.java
                    "idrive" -> IDriveLabActivity::class.java
                    else -> DebugActivity::class.java
                }
                ctx.startActivity(Intent(ctx, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(GpsDoctorActivity.BY_USER, true))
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
            // Car home's load indicator and task manager (Tasks).
            "cpu" -> { AdbShell.init(app); out.putString("json", Tasks.cpuJson()) }
            "tasks" -> { AdbShell.init(app); out.putString("json", Tasks.json(app)) }
            "taskStop" -> { AdbShell.init(app); out.putBoolean("ok", Tasks.stop(app, arg.orEmpty())) }
            // Frozen apps: "frozen" lists them, "thaw" = open one for now, "unfreeze" = for good.
            "frozen" -> out.putString("json", Freezer.json(app))
            // Claude on the unit (ClaudeCar): ask, listen / stop, the panel's state.
            "claudeAsk" -> { AdbShell.init(app); val j = org.json.JSONObject(arg ?: "{}"); ClaudeCar.ask(app, j.optString("prompt"), j.optJSONObject("context") ?: org.json.JSONObject()); out.putBoolean("ok", true) }
            "claudeListen" -> { AdbShell.init(app); ClaudeCar.listen(app, runCatching { org.json.JSONObject(arg ?: "{}") }.getOrDefault(org.json.JSONObject())); out.putBoolean("ok", true) }
            "claudeWarm" -> { AdbShell.init(app); ClaudeCar.warm(app); out.putBoolean("ok", true) }
            "claudeStop" -> { ClaudeCar.stopListening(app); out.putBoolean("ok", true) }
            "claudeCancel" -> { ClaudeCar.cancel(); out.putBoolean("ok", true) }
            "claudeState" -> out.putString("json", ClaudeCar.json())
            // The Tests page (Tests.kt): the list with each test's state and last result, the switches; start, stop, switch.
            "tests" -> out.putString("json", Tests.json(app).toString())
            "testRun" -> { AdbShell.init(app); out.putBoolean("ok", Tests.start(app, arg.orEmpty())) }
            "testStop" -> { Tests.stop(arg.orEmpty()); out.putBoolean("ok", true) }
            "switchSet" -> { AdbShell.init(app); val p = arg.orEmpty().split(' '); out.putBoolean("ok", Switches.set(app, p[0], p.getOrNull(1) == "on")) }
            "freeze" -> { AdbShell.init(app); out.putBoolean("ok", Freezer.freeze(app, arg.orEmpty())) }
            "thaw", "unfreeze" -> { AdbShell.init(app); out.putBoolean("ok", Freezer.thaw(app, arg.orEmpty(), method == "unfreeze")) }
            // Car home's Updates page: the owner's own apps, the HOME screen, restarts.
            "ownApps" -> out.putString("json", OwnApps.json(app))
            "ownCheck" -> OwnApps.checkNow(app)
            "ownUpdate" -> { AdbShell.init(app); out.putBoolean("ok", OwnApps.force(app, arg.orEmpty())) }
            "homeScreen" -> { AdbShell.init(app); out.putBoolean("ok", HomeScreen.set(app, arg.orEmpty())) }
            "homeRestart" -> { AdbShell.init(app); DebugLog.log("HOME", "owner: restart Car home"); Thread { OwnApps.restartHome() }.start() }
            "reboot" -> { AdbShell.init(app); DebugLog.log("HOME", "owner: restart the head unit"); out.putBoolean("ok", Root.run("svc power reboot || reboot")) }
            // Car home's ScreenHost: a process of the system user that owns the display Waze runs on. Everything in the command is ours.
            "screenHost" -> out.putBoolean("ok", startScreenHost(app))
            // The window list, without a log line: Car home looks every few seconds whether its map app still has a window.
            "stacks" -> { AdbShell.init(app); out.putString("out", Root.output("am stack list").orEmpty().take(64_000)) }
            "tasksFree" -> { AdbShell.init(app); out.putBoolean("ok", Tasks.free()) }
            // Car home's test page, every 2 s while it's open: not logged.
            "carRead" -> { AdbShell.init(app); out.putString("out", Root.output(CarApi.READ).orEmpty().take(64_000)) }
            "root" -> {
                val cmd = arg.orEmpty()
                val ok = rootAllowed(cmd)
                DebugLog.log("HOME", "root ${if (ok) "" else "REFUSED "}$cmd")
                if (ok) {
                    AdbShell.init(app) // the provider may be the first thing that woke Dock's process
                    val r = Root.output(cmd)
                    if (r != null && "\"subCommand\":609" in cmd) CaravanCamera.dvrOpened(app)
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
        /**
         * Starts Car home's ScreenHost (owner of the map area's display) as the system user. Also called by itself as soon as root
         * works after power-on ([Upkeep]), so Car home doesn't wait for a Java program to start (owner, 2026-12-26: "why does root
         * take 3 s": that step was mostly this start).
         */
        fun startScreenHost(app: android.content.Context): Boolean {
            AdbShell.init(app)
            val a = runCatching { app.packageManager.getApplicationInfo(HOME_PACKAGE, 0) }.getOrNull()
            // HUP ignored and a moment's wait: the shell closing right away could kill it before it had detached (2026-12-22).
            val ok = a != null && Root.run("trap '' HUP; (setsid su 1000 sh -c 'CLASSPATH=${a.sourceDir} exec app_process /system/bin --nice-name=docunest_screen $HOME_PACKAGE.ScreenHost ${a.uid}' </dev/null >/dev/null 2>&1 &); sleep 0.5")
            DebugLog.change("HOME", "screen host started", ok.toString()) // asked several times a second until root is there
            return ok
        }
        /** It's running (only looked up, not attached: attaching is Car home's). */
        fun screenHostUp(): Boolean = runCatching {
            Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, com.docunest.dock.home.ScreenHost.NAME) != null
        }.getOrDefault(false)

        private val main by lazy { Handler(Looper.getMainLooper()) }
        const val HOME_PACKAGE = "com.docunest.dock.home"
        /** The KSW launcher's DVR button (LauncherViewModel.openDvr, DVR_Type 1): the car's camera video on screen. */
        const val DVR_COMMAND = "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":609}'"

        /** Tells the unit "source = music" (wits_pms 1/604, source 1), so it hands Android's sound to the car. Only this source. */
        const val MUSIC_COMMAND = "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":604,\"jsonArg\":\"1\"}'"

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
            // Which sounds play, for Car home's equalizer (read-only).
            Regex("dumpsys media\\.audio_flinger"),
            // Put an app into the zone: start it freeform, move/resize its task.
            Regex("am start (--windowingMode [15] |--display \\d+ )?-n ${component.pattern}"),
            // Embedding: move a task's stack onto Car home's virtual display (or back to 0), touch it.
            Regex("am display move-stack \\d+ \\d+"),
            // Keep Car home's display upright: else a landscape-only app (Waze) turns it 90° and is letterboxed.
            Regex("wm set-fix-to-user-rotation -d \\d+ (enabled|disabled)"),
            Regex("wm set-user-rotation lock -d \\d+ [0-3]"),
            Regex("input -d \\d+ (tap \\d+ \\d+|swipe \\d+ \\d+ \\d+ \\d+ \\d+)"),
            Regex("am task resize \\d+ -?\\d+ -?\\d+ -?\\d+ -?\\d+"),
            // Car home's keyboard (moved from Dock): switch to it, or back to the previous keyboard.
            Regex("ime enable com\\.docunest\\.dock\\.home/\\.keyboard\\.DockKeyboard"),
            Regex("ime set [A-Za-z0-9_.]+/[A-Za-z0-9_.$]+"),
            // Long press on Car home's Home: restart the primary app (only navigation apps).
            Regex("am force-stop (com\\.waze|com\\.google\\.android\\.apps\\.maps|net\\.osmand|net\\.osmand\\.plus|app\\.organicmaps)"),
            Regex("am stack move-task \\d+ \\d+ (true|false)"),
            // Car home's DVR button: exactly what the KSW launcher's DVR sends (wits_pms command 1/609, camera video).
            Regex(Regex.escape(DVR_COMMAND)),
            // Car home's radio starts to play.
            Regex(Regex.escape(MUSIC_COMMAND)),
        )

        /** Exactly one allowed command: no `;`, pipes or substitutions can sneak through a full match. */
        fun rootAllowed(cmd: String): Boolean = ROOT_ALLOWED.any { it.matches(cmd) } || CarApi.allowed(cmd)
    }
}
