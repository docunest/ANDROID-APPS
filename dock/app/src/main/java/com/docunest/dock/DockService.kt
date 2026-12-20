package com.docunest.dock

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs

/**
 * The floating dock button, always on top.
 *  - tap: open the dock panel (apps + places); tap again to close it
 *  - drag: move it anywhere
 *  - press and hold: the slide menu (apps + recent places) — slide onto one
 *    and lift to open it, without lifting in between
 * Also runs the sync loop and shows a card when a new place arrives.
 */
class DockService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private var bubble: BubbleView? = null
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private var fan: FanView? = null
    private var card: View? = null
    private val main = Handler(Looper.getMainLooper())
    private val storeListener: () -> Unit = { refreshBadge(); prefetchThumbs() }
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var syncing = false

    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Sync.pollSoon()
            checkUpdate()
        }
    }

    private var miniMap: MiniMap? = null
    private var policeFlash: PoliceFlash? = null
    // Mini-map shown/hidden (dock map open?) every 2 s; trip (Waze destination, arrival, route) every 30 s.
    private var tripTicks = 0
    private val roadLoop = object : Runnable {
        override fun run() {
            if (DockMode.ui(this@DockService)) {
                if (miniMap == null) miniMap = MiniMap(this@DockService, wm).also { it.onNearby = { showDetours() } }
                miniMap?.sync()
            } else if (miniMap != null) { miniMap?.hide(); miniMap = null } // v2 in front: no v1 mini-map
            if (tripTicks++ % 15 == 0) Trip.tick(this@DockService)
            main.postDelayed(this, 2000)
        }
    }

    private val updateLoop = object : Runnable {
        override fun run() {
            checkUpdate()
            main.postDelayed(this, Updater.EVERY_MS)
        }
    }

    // Where the car is, for distances in the slide menu (the panel refreshes it too).
    private val locationLoop = object : Runnable {
        override fun run() {
            Locator.current(this@DockService) { loc -> if (loc != null) DockActivity.lastLocation = loc }
            main.postDelayed(this, 2 * 60_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DebugLog.init(this)
        AdbShell.init(this)
        AdbShell.warmUp()
        // Remote debugging: Claude's queued root commands / screenshots (MapPal /api/dock/debug).
        DebugRemote.start(this)
        // Car home as HOME: if it doesn't come up after this start, the old launcher goes back.
        android.os.Handler(mainLooper).postDelayed({ Thread { runCatching { HomeScreen.watch(this) } }.start() }, 180_000)
        // No root yet? Still scan what an app may read, a minute after start.
        android.os.Handler(mainLooper).postDelayed({ if (Diagnostics.lastRun == "never") Diagnostics.runAsync(this) }, 60_000)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = Prefs(this)
        Sync.init(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs(this).userStoppedAt = System.currentTimeMillis()
            stopSelf()
            return START_NOT_STICKY
        }
        // A wake-up (Car home, quick power-on) after the owner stopped Dock: stay stopped.
        if (intent?.action == ACTION_KICK && Prefs(this).userStopped) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_KICK) Prefs(this).userStoppedAt = 0L
        when (intent?.action) {
            ACTION_V1_ON -> { DockMode.v1On = true; DebugLog.log("APP", "v1 opened (floating button, cards, mini-map)") }
            ACTION_V1_OFF -> if (DockMode.v1On) { DockMode.v1On = false; hideV1(); DebugLog.log("APP", "v1 closed: Car home in front") }
        }
        startInForeground()
        // Polling runs whether or not the button can be drawn — a phone without
        // "display over other apps" still gets new places (as a notification).
        if (!syncing) {
            syncing = true
            Store.addListener(storeListener)
            prefetchThumbs()
            // v2 (Car home) shows new places itself; v1's card or notification only when v1 is open.
            Sync.onNewLinks = { if (!DockMode.ui(this)) Unit else if (bubble != null) showCard(it) else notifyNew(it) }
            Sync.start(this)
            registerWakeups()
            // Car just started: look for a new build right away.
            Updater.checkSoon(this, force = true)
            main.postDelayed(updateLoop, Updater.EVERY_MS)
            main.post(locationLoop)
            Trip.init(this)
            main.postDelayed(roadLoop, 3000)
            // Police reports from Waze's log → flashing screen edges.
            Police.start(this)
            policeFlash = PoliceFlash(this, wm).also { it.start() }
            FixHistory.resetBrokenStatsOnce(this)
            GpsWatch.start(this)
            ParkedPosition.start(this)
            AutoDoctor.start(this)
            WifiDoctor.start(this)
            // Background location: Wi-Fi names and GPS glitches while another app is in front.
            if (checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Thread { Root.run("pm grant $packageName android.permission.ACCESS_BACKGROUND_LOCATION") }.start()
            }
        }
        if (!Settings.canDrawOverlays(this)) {
            if (!rootTried) {
                rootTried = true
                // Rooted head unit: grant ourselves (off the main thread — su can take a while), then retry.
                Thread {
                    if (Root.grantAll(this)) {
                        prefs.rootGranted = true
                        main.post { start(this) }
                    }
                }.start()
            }
        } else if (bubble == null && DockMode.ui(this)) {
            addBubble()
        } else if (intent?.action == ACTION_RELAYOUT) {
            if (bubble != null) relayoutBubble()
        } else if (intent?.action == ACTION_WIFI_CHOICE) {
            WifiDoctor.ownerChoice(intent.getStringExtra(EXTRA_SSID)?.takeIf { it.isNotEmpty() })
        } else if (intent?.action == ACTION_POLICE_TEST) {
            policeFlash?.test()
        } else if (intent?.action == ACTION_ZONE_TEST) {
            policeFlash?.testZone()
        } else if (intent?.action == ACTION_MINIMAP) {
            miniMap?.relayout() ?: miniMap?.sync()
        } else if (intent?.action == ACTION_CLEAR_SKY) {
            ClearSky.hint(this)
        } else if (intent?.action == ACTION_RESET_POSITION) {
            prefs.bubbleX = -1
            prefs.bubbleY = -1
            relayoutBubble()
            DebugLog.log("APP", "button position reset")
        }
        Sync.pollSoon()
        return START_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Dock button", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 2, Intent(this, DockActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_dock)
            .setContentTitle("Dock is on")
            .setContentText("Tap the floating button for apps and places.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        // Location type only once location is allowed (Android 14+ refuses it otherwise).
        val loc = Locator.hasPermission(this)
        val ok = runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> startForeground(
                    NOTIFICATION_ID, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or (if (loc) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0),
                )
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && loc -> startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                else -> startForeground(NOTIFICATION_ID, n)
            }
        }.onFailure { startForeground(NOTIFICATION_ID, n) }.isSuccess
        locationService = loc && ok
        DebugLog.log("APP", "foreground service: " + (if (locationService) "location ✓ (GPS keeps coming while Waze is in front)" else "no location type — location not allowed yet") +
            " · background location " + (if (checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED) "granted" else "NOT granted"))
    }

    /** The service runs as a location service (fixes reach us while another app is in front). */
    private var locationService = false

    private fun registerWakeups() {
        registerReceiver(wakeReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_POWER_CONNECTED)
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

    private fun screen(): DisplayMetrics = DisplayMetrics().also {
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(it)
    }

    private fun overlayParams(w: Int, h: Int, extraFlags: Int = 0) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or extraFlags,
        PixelFormat.TRANSLUCENT,
    )

    private fun idleAlpha() = prefs.bubbleAlpha.coerceIn(15, 100) / 100f

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble() {
        val size = dp(prefs.bubbleSizeDp.coerceIn(32, 96))
        val view = BubbleView(this).apply {
            fade = idleAlpha()
            contentDescription = "Dock"
        }
        bubbleParams = overlayParams(size, size).apply {
            gravity = Gravity.TOP or Gravity.START
            // Never outside the screen (that's how it ended up under the status bar, untouchable).
            flags = flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv()
            val (sx, sy) = savedPos(size)
            x = sx
            y = sy
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop * 1.5f
        val holdMs = 280L
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        val openFan = Runnable {
            if (!dragging) {
                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                showFan(view)
            }
        }

        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = bubbleParams.x; startY = bubbleParams.y
                    dragging = false
                    view.fade = 1f
                    view.pressedLook = true
                    v.postDelayed(openFan, holdMs)
                }
                MotionEvent.ACTION_MOVE -> {
                    val f = fan
                    if (f != null) {
                        f.hover(e.rawX, e.rawY)
                    } else {
                        val dx = e.rawX - downX
                        val dy = e.rawY - downY
                        if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                            dragging = true
                            v.removeCallbacks(openFan)
                        }
                        if (dragging) {
                            val (cx, cy) = BubblePlace.clamp(startX + dx.toInt(), startY + dy.toInt(), bubbleParams.width, safeArea())
                            bubbleParams.x = cx
                            bubbleParams.y = cy
                            wm.updateViewLayout(v, bubbleParams)
                            SplitService.bubble = Rect(cx, cy, cx + bubbleParams.width, cy + bubbleParams.height)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(openFan)
                    view.pressedLook = false
                    view.fade = idleAlpha()
                    val f = fan
                    when {
                        f != null -> {
                            val chosen = if (e.actionMasked == MotionEvent.ACTION_UP) f.selectedAction() else null
                            hideFan()
                            chosen?.invoke()
                        }
                        dragging -> {
                            // Saved already clamped: it can't be left anywhere untouchable.
                            prefs.bubbleX = bubbleParams.x
                            prefs.bubbleY = bubbleParams.y
                        }
                        e.actionMasked == MotionEvent.ACTION_UP -> togglePanel()
                    }
                }
            }
            true
        }
        wm.addView(view, bubbleParams)
        bubble = view
        placeBubble()
        watchWindows()
        refreshBadge()
        main.removeCallbacks(gpsDotLoop)
        main.post(gpsDotLoop)
    }

    private fun relayoutBubble() {
        val b = bubble ?: return
        val size = dp(prefs.bubbleSizeDp.coerceIn(32, 96))
        bubbleParams.width = size
        bubbleParams.height = size
        b.fade = idleAlpha()
        placeBubble()
    }

    // --- Where the button may be ---------------------------------------------------------------

    /** Keyboard bounds while one is showing (from the accessibility helper), else null. */
    private var keyboard: BubblePlace.Area? = null
    private var lastRaise = 0L
    private var raiseStreak = 0

    /** Below the status bar, above the navigation bar, inside the sides — where it can always be touched. */
    private fun safeArea(): BubblePlace.Area {
        val m = DisplayMetrics().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(it) }
        fun dimen(name: String) = resources.getIdentifier(name, "dimen", "android").takeIf { it > 0 }?.let { resources.getDimensionPixelSize(it) } ?: 0
        val top = maxOf(dimen("status_bar_height"), dp(32)) + dp(8)
        val bottom = m.heightPixels - dimen("navigation_bar_height").coerceAtMost(m.heightPixels / 4) - dp(4)
        return BubblePlace.Area(dp(4), top, m.widthPixels - dp(4), bottom)
    }

    /** The saved position, made safe (a position saved under the status bar is pulled back). Reset = left, mid-height. */
    private fun savedPos(size: Int): Pair<Int, Int> {
        val a = safeArea()
        if (prefs.bubbleX < 0 || prefs.bubbleY < 0) return BubblePlace.default(size, a)
        return BubblePlace.clamp(prefs.bubbleX, prefs.bubbleY, size, a)
    }

    /** Put the button where it belongs now: its saved place, out of the keyboard's way (or hidden). */
    private fun placeBubble() {
        val b = bubble ?: return
        val size = bubbleParams.width
        val (x, y) = savedPos(size)
        val pos = BubblePlace.avoidKeyboard(x, y, size, keyboard, safeArea(), dp(8))
        if (pos == null) {
            b.visibility = View.GONE // keyboard up and no room above it: out of the way until it closes
            return
        }
        b.visibility = View.VISIBLE
        if (bubbleParams.x != pos.first || bubbleParams.y != pos.second) {
            bubbleParams.x = pos.first
            bubbleParams.y = pos.second
            runCatching { wm.updateViewLayout(b, bubbleParams) }
        }
        SplitService.bubble = Rect(pos.first, pos.second, pos.first + size, pos.second + size)
    }

    /** Car home's keyboard (moved there from Dock) is the current keyboard: its window spans the screen, transparent. */
    private fun ourKeyboard() = runCatching {
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty().startsWith("${HomeLink.HOME_PACKAGE}/")
    }.getOrDefault(false)

    /** Keyboard and other apps' overlays, from the accessibility helper's window list. */
    private fun watchWindows() {
        SplitService.onWindows = { w ->
            main.post {
                // Our own keyboard's window spans the screen (transparent): avoid only its panel.
                // Car home's keyboard window spans the screen (transparent): don't treat it as covering everything.
                val kb = w.keyboard.takeIf { !ourKeyboard() }
                    ?.let { BubblePlace.Area(it.left, it.top, it.right, it.bottom) }
                if (kb != keyboard) {
                    keyboard = kb
                    DebugLog.log("APP", if (kb == null) "keyboard closed — button back" else "keyboard open (top ${kb.top}) — button moved out of its way")
                    placeBubble()
                }
                w.coveredBy?.let { raiseBubble(it) }
            }
        }
        // The helper is how we see the keyboard: switch it on (root / the unit's adb) if it isn't.
        main.postDelayed({
            if (SplitService.instance == null) Thread { Root.enableSplitService(this) }.start()
        }, 10_000)
    }

    /** Another app's overlay landed on top of the button: add the button again — the newest overlay is on top. */
    private fun raiseBubble(by: String) {
        val b = bubble ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        // At most every 5 s, and not more than 6 times in a row without a pause (never a loop).
        if (now - lastRaise < 5_000 || fan != null || b.pressedLook) return
        if (now - lastRaise < 20_000) raiseStreak++ else raiseStreak = 0
        if (raiseStreak > 6) return
        lastRaise = now
        runCatching {
            wm.removeView(b)
            wm.addView(b, bubbleParams)
        }.onSuccess { DebugLog.log("APP", "button was covered by $by — raised to the top") }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        main.post { placeBubble() } // rotation / screen size: stay on screen
    }

    private fun togglePanel() {
        val open = DockActivity.current
        if (open != null) open.finish()
        else startActivity(Intent(this, DockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun refreshBadge() {
        bubble?.badge = Store.all().count { it.isNew }
    }

    // Status ring on the button (GPS left, Wi-Fi right), once a second — redrawn only when it changes.
    // Measured on its own thread: asking Android's location service can block for many seconds when
    // the GPS loses signal (22.7 s seen at 95 km/h), and on the main thread that froze the button and
    // the Dock keyboard (both drawn there).
    private val ringThread = android.os.HandlerThread("ring").apply { start() }
    private val ringHandler = Handler(ringThread.looper)
    private val ringBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val gpsDotLoop = object : Runnable {
        override fun run() {
            runCatching {
                GpsWatch.start(this@DockService) // idempotent: may not have started if location was granted after the dock
                if (!locationService && Locator.hasPermission(this@DockService)) startInForeground() // granted since: become a location service
            }
            if (ringBusy.compareAndSet(false, true)) ringHandler.post {
                try { runCatching { refreshRing() } } finally { ringBusy.set(false) }
            }
            main.postDelayed(this, 1000)
        }
    }

    /** On the ring thread; only the drawing goes back to the main thread. */
    private fun refreshRing() {
        val b = bubble // null while the button is hidden: the levels still go to Car home and the log
        val t = android.os.SystemClock.elapsedRealtime()
        val g = gpsLevel()
        val w = wifiLevel()
        // Car home (v2) reads these through HomeLink.
        HomeLink.Now.gps = g
        HomeLink.Now.wifi = w
        HomeLink.Now.at = t
        val gArc = gpsDebounce.update(t, if (prefs.gpsDot) GpsDot.arc(g) else Ring.FINE)
        val wArc = wifiDebounce.update(t, if (prefs.wifiDot) WifiDot.arc(w) else Ring.FINE)
        if (b != null) main.post {
            b.gpsArc = gArc
            b.wifiArc = wArc
            b.contentDescription = "Dock · GPS ${g.label} · Wi-Fi ${w.label}"
        }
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
    /** What the last GPS level was computed from — for the debug log. */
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
        HomeLink.Now.gpsFixAgeMs = fix?.let { now - it.first }
        HomeLink.Now.gpsAccuracyM = fix?.second
        return GpsDot.level(
            settingsOk = GpsDoctor.settingsOk(this),
            emulated = ParkedPosition.mocking,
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

    // --- Press-and-slide menu -------------------------------------------

    /** Area maps for what the menu and list show first — made while there's signal, shown offline. */
    private fun prefetchThumbs() {
        val here = Near.here(this)
        val top = Store.sorted().filter { Near.isMain(here, it) }.take(20)
        Thumbs.prefetch(this, top)
        Photos.prefetch(this, top)
    }

    private fun fanTargets(): List<FanTarget> {
        val t = mutableListOf<FanTarget>()
        val pkgs = (prefs.fanApps + listOfNotNull(prefs.dvrPackage.takeIf { it.isNotBlank() })).distinct()
        for (pkg in pkgs) {
            val app = Apps.entry(this, pkg) ?: continue
            // Google Maps always beside Waze (split screen) — Waze keeps the route.
            val open: () -> Unit = if (pkg == Apps.GMAPS) ({ Split.openMaps(this) }) else ({ Apps.launch(this, pkg) })
            t += FanTarget(app.label, app.icon, Palette.CARD, pill = false, action = open)
        }
        if (prefs.fanNearby) {
            t += FanTarget("🔎 Nearby", null, Palette.GMAPS, pill = false) { showDetours() }
        }
        if (prefs.fanBookmarkHere) {
            t += FanTarget("★ Save spot", null, Palette.AMBER, pill = false) { Actions.bookmarkHere(this) }
        }
        val nav = if (prefs.defaultNav == Prefs.NAV_GMAPS) "Google Maps" else "Waze"
        val here = Near.here(this)
        val (main, more) = Store.sorted().partition { Near.isMain(here, it) }
        val shown = main.take(prefs.fanLinks.coerceIn(0, 8))
        for (item in shown) {
            // Recognisable at a glance: direction + distance, town, how long ago — plus the area map.
            val bits = mutableListOf<String>()
            if (item.isNew) bits += "NEW"
            item.kindIcon.takeIf { it.isNotEmpty() }?.let { bits += it }
            Near.label(here, item)?.let { bits += it }
            Near.town(item.address, item.title)?.let { bits += it }
            bits += if (item.kind == "bookmark") "★ ${ago(item.recency)}" else ago(item.recency)
            if (item.approximate) bits += "approx."
            t += FanTarget(
                item.title, null,
                if (item.isNew) Color.parseColor("#92400E") else Color.argb(240, 31, 41, 55),
                pill = true, subtitle = bits.joinToString(" · ") + " → $nav", image = Photos.get(this, item) ?: Thumbs.get(this, item),
                // Side quests (a café a passenger sent): the place in Google Maps beside Waze — the route stays.
                altLabel = "G", alt = { Split.preview(this, item) },
            ) { Nav.go(this, item) }
        }
        // Always last: the full history (far & older places included).
        val hidden = (main.size - shown.size) + more.size
        t += FanTarget(
            "Show more…", null, Color.argb(240, 55, 65, 81), pill = true,
            subtitle = if (hidden > 0) "$hidden more places · history" else "all places · map",
        ) {
            startActivity(
                Intent(this, DockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(DockActivity.EXTRA_SHOW_MORE, true),
            )
        }
        return t
    }

    private fun showFan(anchor: View) {
        if (fan != null) return
        val targets = fanTargets()
        if (targets.isEmpty()) return
        val m = screen()
        val view = FanView(this, targets)
        val params = overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        )
        wm.addView(view, params)
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        view.layoutAround(loc[0] + anchor.width / 2f, loc[1] + anchor.height / 2f, m.widthPixels, m.heightPixels)
        // The gesture stays with the button's window (the fan is touch-through),
        // so the finger keeps steering without lifting.
        fan = view
    }

    private fun hideFan() {
        fan?.let { runCatching { wm.removeView(it) } }
        fan = null
    }

    // --- New place card ---------------------------------------------------

    private fun showCard(fresh: List<Item>) {
        if (bubble == null) return
        hideCard()
        val item = fresh.first()
        val nav = prefs.defaultNav
        val alt = if (nav == Prefs.NAV_GMAPS) Prefs.NAV_WAZE else Prefs.NAV_GMAPS
        val more = Store.all().count { it.isNew } - 1

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.argb(245, 17, 24, 39), dp(18).toFloat(), Palette.AMBER, dp(2))
            setPadding(dp(14), dp(10), dp(10), dp(10))
            elevation = dp(10).toFloat()
        }
        val text = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setOnClickListener { hideCard(); Nav.go(this@DockService, item) }
        }
        text.addView(label("📍 New place from phone" + if (more > 0) "  (+$more more)" else "", 13f, Palette.AMBER))
        text.addView(label(item.title, 20f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(420) })
        val sub = listOfNotNull(item.address, if (item.approximate) "approximate (found by name)" else null, if (!item.hasPoint) "no map pin — opens the link" else null)
        if (sub.isNotEmpty()) text.addView(label(sub.joinToString(" · "), 13f, Palette.MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(420) })
        root.addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        fun gap() = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) }
        root.addView(gap())
        root.addView(bigButton(if (nav == Prefs.NAV_GMAPS) "Drive · Maps" else "Drive · Waze", if (nav == Prefs.NAV_GMAPS) Palette.GMAPS else Palette.WAZE) {
            hideCard(); Nav.go(this, item, nav)
        }.apply { if (nav == Prefs.NAV_WAZE) WazeHold.attach(this, { hideCard(); Nav.go(this@DockService, item, nav) }, { hideCard(); Nav.go(this@DockService, item, nav, restart = true) }) })
        root.addView(gap())
        // Look at it in Google Maps beside Waze, without touching the current route.
        root.addView(bigButton("Preview", Palette.GMAPS, 15f) {
            hideCard()
            Sync.patch(item.id, JSONObject().put("seen", true))
            Split.preview(this, item)
        })
        root.addView(gap())
        root.addView(bigButton(if (alt == Prefs.NAV_GMAPS) "Maps" else "Waze", Palette.CARD_HI, 15f) {
            hideCard(); Nav.go(this, item, alt)
        }.apply { if (alt == Prefs.NAV_WAZE) WazeHold.attach(this, { hideCard(); Nav.go(this@DockService, item, alt) }, { hideCard(); Nav.go(this@DockService, item, alt, restart = true) }) })
        if (more > 0) {
            root.addView(gap())
            root.addView(bigButton("All", Palette.CARD_HI, 15f) {
                hideCard(); startActivity(Intent(this, DockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        }
        root.addView(gap())
        root.addView(bigButton("✕", Palette.CARD, 18f) {
            hideCard()
            Sync.patch(item.id, JSONObject().put("seen", true))
        })

        val m = screen()
        val params = overlayParams(minOf(m.widthPixels - dp(24), dp(760)), WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(12)
        }
        wm.addView(root, params)
        card = root
        // Seen once it has been on screen a while; card itself stays until handled.
        main.postDelayed({ Sync.patch(item.id, JSONObject().put("seen", true)) }, 15_000L)
    }

    /** No overlay (e.g. a phone): new places as a heads-up notification with one-tap Drive. */
    private fun notifyNew(fresh: List<Item>) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(PLACES_CHANNEL, "New places from phone", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            this, 3, Intent(this, DockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        for (item in fresh.take(3)) {
            val n = Notification.Builder(this, PLACES_CHANNEL)
                .setSmallIcon(R.drawable.ic_dock)
                .setContentTitle("📍 " + item.title)
                .setContentText(listOfNotNull(item.address, if (item.approximate) "approximate" else null).joinToString(" · ").ifBlank { "New place from phone" })
                .setContentIntent(open)
                .setAutoCancel(true)
            Nav.intentFor(this, item)?.let { drive ->
                val pi = PendingIntent.getActivity(this, item.id.hashCode(), drive, PendingIntent.FLAG_IMMUTABLE)
                n.addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_dock), "Drive", pi).build())
            }
            runCatching { nm.notify(item.id.hashCode(), n.build()) }
        }
    }

    // --- Nearby sheet: the nearest places, offline --------------------------
    private var detours: View? = null
    private val closeDetours = Runnable { hideDetours() }

    /**
     * 🎯 Nearest (owner 2026-12-18, driving with no internet: "I would love an option to just see the nearest
     * locations"): one kind at a time — ⛽ diesel first — nearest first from the offline packs, widening
     * 5 → 15 → 40 → 100 km until something is found, with direction from the van and distance. Tap a row =
     * Waze. The Google Maps search (needs internet) is one small button at the bottom. An overlay on the
     * left, not an activity, so Waze stays in front.
     */
    private fun showDetours() {
        hideDetours()
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.argb(245, 17, 24, 39), dp(18).toFloat(), Palette.BLUE, dp(2))
            setPadding(dp(12), dp(10), dp(12), dp(12))
            elevation = dp(10).toFloat()
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val status = label("", 13f, Palette.MUTED).apply { maxLines = 2 }
        head.addView(label("🎯 Nearest", 18f, bold = true))
        head.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        head.addView(bigButton("✕", Palette.CARD, 18f) { hideDetours() }, LinearLayout.LayoutParams(dp(56), dp(48)))
        sheet.addView(head)
        val kindsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sheet.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(kindsRow) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sheet.addView(rows, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        val search = bigButton("", Palette.CARD, 13f) {}
        sheet.addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })

        fun touched() { main.removeCallbacks(closeDetours); main.postDelayed(closeDetours, 90_000L) }

        lateinit var load: (Nearest.Kind) -> Unit
        fun renderKinds(sel: Nearest.Kind) {
            kindsRow.removeAllViews()
            for (k in Nearest.KINDS) kindsRow.addView(bigButton("${k.icon}\n${k.name}", if (k == sel) Palette.BLUE else Palette.CARD_HI, 13f) {
                touched(); load(k)
            }.apply { setPadding(dp(4), dp(2), dp(4), dp(2)) }, LinearLayout.LayoutParams(dp(84), dp(64)).apply { marginEnd = dp(6) })
        }
        load = { kind ->
            prefs.nearKind = kind.id
            renderKinds(kind)
            search.text = "🔎 Search Google Maps for “${kind.search}” (needs internet)"
            search.setOnClickListener { hideDetours(); Split.nearby(this, kind.search) }
            rows.removeAllViews()
            val here = Trip.here(this)
            when {
                !OfflinePois.available(this) -> {
                    status.text = "No offline places installed (⚙ → Offline map data, over Starlink)."
                }
                here == null -> status.text = "Waiting for a GPS position…"
                else -> {
                    status.text = "Looking…"
                    val heading = here.bearing.takeIf { here.hasBearing() && here.hasSpeed() && here.speed > 2.5f }
                    Thread {
                        val (found, radius) = runCatching { Nearest.find(this, here.latitude, here.longitude, kind) }
                            .getOrElse { DebugLog.log("NEAR", "lookup failed: ${it.message}"); emptyList<OfflinePois.Poi>() to 0.0 }
                        main.post {
                            if (detours !== sheet || prefs.nearKind != kind.id) return@post
                            status.text = if (found.isEmpty()) "No ${kind.name.lowercase()} within ${km(radius.toFloat())} in the offline data."
                            else "Offline map data · nearest first" + if (heading != null) " · ↑ = ahead" else " · ↑ = north"
                            rows.removeAllViews()
                            found.forEach { p -> rows.addView(nearRow(p, here, heading)) }
                            DebugLog.log("NEAR", "${kind.id}: ${found.size} within ${km(radius.toFloat())}")
                        }
                    }.start()
                }
            }
        }
        load(Nearest.kind(prefs.nearKind))

        val params = overlayParams(minOf(dp(620), (resources.displayMetrics.widthPixels * 0.55).toInt()), WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            x = dp(10)
        }
        wm.addView(sheet, params)
        detours = sheet
        touched()
    }

    /** One place: icon · name · "↗ 4.2 km · ahead right · diesel ✓ · 24/7". Tap = Waze, hold 3 s = restart Waze + send. */
    private fun nearRow(p: OfflinePois.Poi, here: android.location.Location, heading: Float?): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(Palette.CARD, dp(12).toFloat())
        setPadding(dp(10), dp(6), dp(10), dp(6))
        minimumHeight = dp(56)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) }
        addView(label(p.icon, 22f), LinearLayout.LayoutParams(dp(38), LinearLayout.LayoutParams.WRAP_CONTENT))
        val col = LinearLayout(this@DockService).apply { orientation = LinearLayout.VERTICAL }
        val b = Nearest.bearing(here.latitude, here.longitude, p.lat, p.lng)
        col.addView(label(p.title, 16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        col.addView(label(listOfNotNull(Nearest.where(p.distM, b, heading), p.brand?.takeIf { it != p.title }, p.info).joinToString(" · "), 14f, Palette.MUTED)
            .apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(label("Waze ›", 15f, Palette.WAZE, bold = true))
        isClickable = true
        WazeHold.attach(this, {
            hideDetours()
            Trip.setDockDestination(this@DockService, p.lat, p.lng, p.title)
            Nav.goTo(this@DockService, p.lat, p.lng, Prefs.NAV_WAZE)
        }, { hideDetours(); Nav.goTo(this@DockService, p.lat, p.lng, Prefs.NAV_WAZE, restart = true, title = p.title) })
    }

    private fun hideDetours() {
        main.removeCallbacks(closeDetours)
        detours?.let { runCatching { wm.removeView(it) } }
        detours = null
    }

    private fun hideCard() {
        card?.let { runCatching { wm.removeView(it) } }
        card = null
    }

    /** v1's own screens away (Car home is in front again); the backend keeps running. */
    private fun hideV1() {
        hideFan()
        hideCard()
        hideDetours()
        miniMap?.hide(); miniMap = null
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
    }

    override fun onDestroy() {
        miniMap?.hide()
        policeFlash?.stop()
        Police.stop()
        Sync.stop()
        Sync.onNewLinks = null
        Store.removeListener(storeListener)
        main.removeCallbacksAndMessages(null)
        ringThread.quitSafely()
        runCatching { unregisterReceiver(wakeReceiver) }
        netCallback?.let { cb -> runCatching { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(cb) } }
        hideFan()
        hideCard()
        hideDetours()
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "dock"
        private const val PLACES_CHANNEL = "places"
        private const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "com.docunest.dock.STOP"
        /** The owner opened v1 (its floating button, cards, mini-map) / Car home came back to the front. */
        const val ACTION_V1_ON = "com.docunest.dock.V1_ON"
        const val ACTION_V1_OFF = "com.docunest.dock.V1_OFF"
        /** Started by a wake-up, not by the owner: ignored for a while after the owner stopped Dock. */
        const val ACTION_KICK = "com.docunest.dock.KICK"
        const val ACTION_RELAYOUT = "com.docunest.dock.RELAYOUT"
        const val ACTION_RESET_POSITION = "com.docunest.dock.RESET_POSITION"
        const val ACTION_CLEAR_SKY = "com.docunest.dock.CLEAR_SKY"
        const val ACTION_MINIMAP = "com.docunest.dock.MINIMAP"
        const val ACTION_POLICE_TEST = "com.docunest.dock.POLICE_TEST"
        const val ACTION_ZONE_TEST = "com.docunest.dock.ZONE_TEST"
        const val ACTION_WIFI_CHOICE = "com.docunest.dock.WIFI_CHOICE"
        const val EXTRA_SSID = "ssid"
        private var rootTried = false

        fun start(context: Context, action: String? = null) {
            context.startForegroundService(Intent(context, DockService::class.java).setAction(action))
        }

        fun stop(context: Context) =
            context.startService(Intent(context, DockService::class.java).setAction(ACTION_STOP))
    }
}
