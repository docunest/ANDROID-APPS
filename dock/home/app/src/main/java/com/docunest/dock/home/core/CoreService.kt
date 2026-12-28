package com.docunest.dock.home.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import com.docunest.dock.home.HomeActivity
import com.docunest.dock.home.R
import org.json.JSONObject

/**
 * Car home's background part, always running in a process of its own (":core"): root, Wi-Fi and GPS doctors, trip and route,
 * places from the phones, police alert, updates, logs. Moved from the old Dock app's DockService (owner, 2026-12-23), without
 * its floating button, mini-map and split screen.
 */
class CoreService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var policeFlash: PoliceFlash? = null
    private var card: View? = null
    private var working = false

    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { Sync.pollSoon(); checkUpdate() }
    }
    private val tripLoop = object : Runnable {
        override fun run() { Trip.tick(this@CoreService); main.postDelayed(this, 30_000) }
    }
    private val updateLoop = object : Runnable {
        override fun run() { checkUpdate(); Updater.post { Freezer.tick(applicationContext); runCatching { UnitMusic.quiet() }; runCatching { Calls.ownPage(applicationContext) } }; main.postDelayed(this, Updater.EVERY_MS) }
    }
    private val locationLoop = object : Runnable {
        override fun run() { Locator.current(this@CoreService) { loc -> if (loc != null) Locator.last = loc }; main.postDelayed(this, 2 * 60_000L) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = Prefs(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        if (!working) { Core.takeOver(applicationContext) { work() }; return START_STICKY }
        when (intent?.action) {
            ACTION_WIFI_CHOICE -> WifiDoctor.ownerChoice(intent.getStringExtra(EXTRA_SSID)?.takeIf { it.isNotEmpty() })
            ACTION_POLICE_TEST -> policeFlash?.test()
            ACTION_ZONE_TEST -> policeFlash?.testZone()
            ACTION_CLEAR_SKY -> ClearSky.hint(this)
        }
        Sync.pollSoon()
        return START_STICKY
    }

    /** This side's turn ([Core]): everything starts, once. */
    private fun work() {
        if (working) return
        working = true
        DebugLog.init(this)
        Switches.init(this)
        CoreTrace.started(this)
        AdbShell.init(this)
        AdbShell.warmUp()
        CoreTrace.step("Upkeep.start") { Upkeep.start(this) }
        CoreTrace.step("DebugRemote.start") { DebugRemote.start(this) }
        // No root yet? Still scan what an app may read, a minute after start.
        main.postDelayed({ if (Diagnostics.lastRun == "never" && !Diagnostics.running) Diagnostics.runAsync(this) }, maxOf(60_000L, 3 * 60_000L + 30_000L - android.os.SystemClock.elapsedRealtime()))
        CoreTrace.step("Sync.init") { Sync.init(this) }
        Sync.onNewLinks = { fresh ->
            // Waze auto start (Tests page switch): that place goes straight to Waze; the card only for the rest.
            val auto = runCatching { AutoDrive.maybe(this, fresh, { youTube(it) == null }) { startActivity(drive(it)) } }.getOrNull()
            val rest = fresh.filter { it.id != auto?.id }
            if (rest.isNotEmpty()) { if (Settings.canDrawOverlays(this)) showCard(rest) else notifyNew(rest) }
        }
        CoreTrace.step("Sync.start") { Sync.start(this) }
        registerWakeups()
        Updater.checkSoon(this, force = true)
        main.postDelayed(updateLoop, 30_000) // root isn't there at the very start
        main.postDelayed({ Thread { HomeScreen.watch(applicationContext) }.start() }, 3 * 60_000L)
        main.postDelayed({ Updater.post { Freezer.tick(applicationContext); runCatching { UnitMusic.quiet() }; runCatching { Calls.ownPage(applicationContext) } } }, 45_000L) // the root link needs a moment after a start
        main.post(locationLoop)
        CoreTrace.step("Trip.init") { Trip.init(this) }
        main.postDelayed(tripLoop, 3000)
        // Police reports from Waze's log → flashing screen edges.
        CoreTrace.step("Police.start") { Police.start(this) }
        policeFlash = PoliceFlash(this, wm).also { it.start() }
        FixHistory.resetBrokenStatsOnce(this)
        CoreTrace.step("GpsWatch.start") { GpsWatch.start(this) }
        CoreTrace.step("ParkedPosition.start") { ParkedPosition.start(this) }
        CoreTrace.step("CarFeed.start") { CarFeed.start(this) }
        CoreTrace.step("AutoDoctor.start") { AutoDoctor.start(this) }
        CoreTrace.step("WifiDoctor.start") { WifiDoctor.start(this) }
        runCatching { Cellular.start(this) }
        CoreTrace.step("WifiRegion.start") { WifiRegion.start(this) }
        CoreTrace.step("LoadWatch.start") { if (Switches.on("load.watch")) LoadWatch.start() }
        CoreTrace.step("HomeButton.start") { HomeButton.start(this) }
        CoreTrace.step("Calls.start") { Calls.start(this) }
        main.post(levelLoop)
        // Overlay, location in the background, and the early start at power-on: ours to grant with root.
        Thread({
            for (i in 0 until 60) { if (!Root.via().startsWith("none") && Root.grantAll(this)) { main.post { startInForeground() }; break }; Thread.sleep(5_000) }
        }, "grants").start()
    }

    private var locationService = false
    private fun startInForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Background part", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 2, Intent(this, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_dock).setContentTitle("Car home is on")
            .setContentText("Looks after Wi-Fi, GPS, places and updates.").setContentIntent(open).setOngoing(true).build()
        // Location type only once location is allowed (Android 14+ refuses it otherwise).
        val loc = Locator.hasPermission(this)
        val ok = runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> startForeground(NOTIFICATION_ID, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or (if (loc) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0))
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && loc -> startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                else -> startForeground(NOTIFICATION_ID, n)
            }
        }.onFailure { runCatching { startForeground(NOTIFICATION_ID, n) } }.isSuccess
        locationService = loc && ok
    }

    private fun registerWakeups() {
        registerReceiver(wakeReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_POWER_CONNECTED)
        })
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        netCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = Sync.pollSoon()
        }.also { runCatching { cm.registerDefaultNetworkCallback(it) } }
    }

    private fun checkUpdate() {
        Updater.checkSoon(this)
        OfflinePacks.tick(this)
    }

    // ---- GPS and Wi-Fi levels, once a second, for the pills and the log. On a thread of its own: asking Android's location
    // service can block for many seconds when the GPS loses signal (22.7 s seen at 95 km/h).
    private val levelThread = android.os.HandlerThread("levels").apply { start() }
    private val levelHandler = Handler(levelThread.looper)
    private val levelBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val levelLoop = object : Runnable {
        override fun run() {
            runCatching {
                GpsWatch.start(this@CoreService) // idempotent: may not have started if location was granted later
                if (!locationService && Locator.hasPermission(this@CoreService)) startInForeground()
            }
            if (levelBusy.compareAndSet(false, true)) levelHandler.post { try { runCatching { refreshLevels() } } finally { levelBusy.set(false) } }
            main.postDelayed(this, 1000)
        }
    }

    private fun refreshLevels() {
        val t = android.os.SystemClock.elapsedRealtime()
        val g = gpsLevel()
        val w = wifiLevel()
        CoreLink.Now.gps = g
        CoreLink.Now.wifi = w
        CoreLink.Now.at = t
        val gArc = gpsDebounce.update(t, GpsDot.arc(g))
        val wArc = wifiDebounce.update(t, WifiDot.arc(w))
        DebugLog.change("RING", "gps", if (gArc.fine) "white" else g.name, gpsInputs)
        DebugLog.change("RING", "wifi", if (wArc.fine) "white" else w.name,
            "connected ${WifiDoctor.connected} ${WifiDoctor.ssid ?: ""} · internet ${WifiDoctor.internet} · link ${WifiDoctor.link.text()} via ${WifiDoctor.rttMethod} · rssi ${WifiDoctor.rssi}")
        // Raw levels (before the 8 s debounce) too: blips show here even when the ring stays white.
        DebugLog.change("GPS", "level", g.name, gpsInputs)
        DebugLog.change("WIFI", "level", w.name)
        DebugLog.status["Ring now"] = "GPS ${g.name} (${g.label}) shown ${if (gArc.fine) "white" else "as warning"} · Wi-Fi ${w.name} (${w.label}) shown ${if (wArc.fine) "white" else "as warning"}"
        DebugLog.status["Wi-Fi"] = "connected ${WifiDoctor.connected} ${WifiDoctor.ssid ?: ""} · rssi ${WifiDoctor.rssi} · internet ${WifiDoctor.internet} · link ${WifiDoctor.link.text()} via ${WifiDoctor.rttMethod}" +
            " · checks: ${WifiDoctor.verdict.text}"
        DebugLog.status["Service"] = "location service $locationService · background location " +
            (checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED) +
            " · auto ${AutoDoctor.call?.mode} · parked ${ParkedPosition.logic?.state}"
        DebugLog.status["Root"] = "via ${Root.via()} · adb: ${AdbShell.status}"
        if (t - lastUploadTry > 120_000) {
            lastUploadTry = t
            uploader.execute { runCatching { DebugLog.uploadNow(this) } }
        }
        if (t - lastSnapshot > 60_000) {
            lastSnapshot = t
            DebugLog.log("SNAP", "gps ${g.name} [$gpsInputs] · wifi ${w.name} · ${WifiDoctor.link.text()} · auto ${AutoDoctor.call?.mode} · parked ${ParkedPosition.logic?.state}")
        }
    }

    private val gpsDebounce = Ring.Debounce()
    private val wifiDebounce = Ring.Debounce()
    private var lastSnapshot = 0L
    private var lastUploadTry = 0L
    private val uploader = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** What the last GPS level was computed from, for the debug log. */
    private var gpsInputs = ""

    /** Freshest real fix from the background listener, the GPS doctor's own listener, or Android's last known. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun freshestFix(now: Long): Pair<Long, Float?>? {
        val cands = mutableListOf<Pair<Long, Float?>>()
        val parts = mutableListOf<String>()
        fun note(name: String, at: Long, acc: Float?) {
            cands += at to acc
            parts += "$name ${(now - at) / 1000}s/±${acc?.toInt() ?: "?"}"
        }
        if (GpsWatch.lastFixAt > 0) note("watch", GpsWatch.lastFixAt, GpsWatch.lastAccuracy) else parts += "watch —"
        GpsDoctor.fix?.takeIf { GpsDoctor.fixAt > 0 }?.let { note("doctor", GpsDoctor.fixAt, if (it.hasAccuracy()) it.accuracy else null) } ?: run { parts += "doctor —" }
        if (Locator.hasPermission(this)) runCatching {
            val lm = getSystemService(LOCATION_SERVICE) as android.location.LocationManager
            lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)?.takeIf { !it.isMockFix() }?.let {
                note("system", now - (android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000, if (it.hasAccuracy()) it.accuracy else null)
            } ?: run { parts += "system —" }
        }
        gpsInputs = parts.joinToString(" · ") + " · listening ${GpsDoctor.isWatching} · location service $locationService · sky known ${GpsDoctor.skyKnown()}"
        DebugLog.status["GPS fix sources"] = gpsInputs
        return cands.maxByOrNull { it.first }
    }

    private fun gpsLevel(): GpsDot.Level {
        val now = android.os.SystemClock.elapsedRealtime()
        val mode = AutoDoctor.call?.mode
        val fix = freshestFix(now)
        CoreLink.Now.gpsFixAgeMs = fix?.let { now - it.first }
        CoreLink.Now.gpsAccuracyM = fix?.second
        return GpsDot.level(
            settingsOk = GpsDoctor.settingsOk(this),
            emulated = ParkedPosition.mocking || PositionBackup.mocking,
            fixAgeMs = fix?.let { now - it.first },
            accuracyM = fix?.second,
            noSky = mode == SkyJudge.Mode.TUNNEL || mode == SkyJudge.Mode.COVERED || mode == SkyJudge.Mode.DEAD_ZONE,
            asked = GpsDoctor.isWatching,
        )
    }

    private fun wifiLevel(): WifiDot.Level {
        val w = WifiDoctor
        return WifiDot.level(
            enabled = w.enabled,
            connected = w.connected,
            internet = w.internet,
            oursVisible = android.os.SystemClock.elapsedRealtime() - w.oursSeenAt < 6_000,
            kickPending = BtKick.pendingAt > 0,
            // Pings to the iPhone get lost while the internet works (seen live): with a working web check
            // in the last 90 s, a "bad" ping meter is only "poor".
            link = w.link.level().let { l ->
                if (l == LinkQuality.Level.BAD && w.verdict.internet == true && android.os.SystemClock.elapsedRealtime() - w.checkedAt < 90_000) LinkQuality.Level.POOR else l
            },
        )
    }

    // ---- A place sent from a phone ----
    private fun drive(item: Item) = Intent(this, HomeActivity::class.java).setAction(HomeActivity.ACTION_DRIVE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra("id", item.id).putExtra("title", item.title).putExtra("address", item.address.orEmpty())
        .putExtra("lat", item.lat ?: Double.NaN).putExtra("lng", item.lng ?: Double.NaN)

    /** A YouTube link sent from a phone: played, not driven to. */
    private fun youTube(i: Item) = com.docunest.dock.home.YtLink.parse(i.resolvedUrl) ?: com.docunest.dock.home.YtLink.parse(i.sourceUrl)
    private fun open(item: Item) = youTube(item)?.let { l ->
        Intent(this, HomeActivity::class.java).setAction(HomeActivity.ACTION_PLAY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("id", item.id).putExtra("title", item.title).putExtra("url", l.watch + if (l.id != null && l.startS > 0) "&t=${l.startS}" else "")
    } ?: drive(item)

    /** Stays until it is answered. Drive: Car home comes to the front and gives it to Waze in the map area. */
    private fun showCard(fresh: List<Item>) {
        val item = fresh.firstOrNull() ?: return
        val yt = youTube(item)
        hideCard()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.argb(245, 17, 24, 39), dp(18).toFloat(), Palette.AMBER, dp(2))
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text.addView(label((if (yt == null) "New place from phone" else if (yt.id == null) "YouTube playlist from phone" else "YouTube video from phone") + if (fresh.size > 1) "  (+${fresh.size - 1} more)" else "", 13f, Palette.AMBER))
        text.addView(label(item.title, 20f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        val sub = listOfNotNull(item.address, if (item.approximate) "approximate (found by name)" else null).joinToString(" · ")
        if (sub.isNotEmpty()) text.addView(label(sub, 13f, Palette.MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        root.addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        fun seen() = Sync.patch(item.id, JSONObject().put("seen", true))
        val gap = { LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) } }
        root.addView(bigButton(if (yt != null) "▶ Play" else "Drive", Palette.WAZE) { hideCard(); runCatching { startActivity(open(item)) } }, gap())
        root.addView(bigButton("✕", Palette.CARD, 18f) { hideCard(); seen() }, gap())
        val m = resources.displayMetrics
        val params = WindowManager.LayoutParams(minOf(m.widthPixels - dp(24), dp(640)), WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(12)
        }
        if (runCatching { wm.addView(root, params) }.isFailure) { notifyNew(fresh); return }
        card = root
        main.postDelayed({ if (card === root) seen() }, 15_000L)
    }

    private fun hideCard() { card?.let { runCatching { wm.removeView(it) } }; card = null }

    private fun notifyNew(fresh: List<Item>) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(PLACES_CHANNEL, "New places from phone", NotificationManager.IMPORTANCE_HIGH))
        for (item in fresh.take(3)) {
            val pi = PendingIntent.getActivity(this, item.id.hashCode(), open(item), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = Notification.Builder(this, PLACES_CHANNEL).setSmallIcon(R.drawable.ic_dock).setContentTitle(item.title)
                .setContentText(item.address ?: if (youTube(item) != null) "YouTube from phone. Tap to play." else "New place from phone. Tap to drive there.").setContentIntent(pi).setAutoCancel(true)
            runCatching { nm.notify(item.id.hashCode(), n.build()) }
        }
    }

    override fun onDestroy() {
        policeFlash?.stop()
        Police.stop()
        Sync.stop()
        Sync.onNewLinks = null
        main.removeCallbacksAndMessages(null)
        levelThread.quitSafely()
        runCatching { unregisterReceiver(wakeReceiver) }
        netCallback?.let { cb -> runCatching { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(cb) } }
        hideCard()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "core"
        private const val PLACES_CHANNEL = "places"
        private const val NOTIFICATION_ID = 101
        const val ACTION_CLEAR_SKY = "com.docunest.dock.home.CLEAR_SKY"
        const val ACTION_POLICE_TEST = "com.docunest.dock.home.POLICE_TEST"
        const val ACTION_ZONE_TEST = "com.docunest.dock.home.ZONE_TEST"
        const val ACTION_WIFI_CHOICE = "com.docunest.dock.home.WIFI_CHOICE"
        const val EXTRA_SSID = "ssid"

        fun start(context: Context, action: String? = null) {
            context.startForegroundService(Intent(context, CoreService::class.java).setAction(action))
        }
    }
}
