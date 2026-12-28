package com.docunest.dock.home.core

import com.docunest.dock.home.R
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.util.concurrent.Future
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Wi-Fi watchdog for the iPhone hotspot. Runs all the time inside the dock
 * service:
 *  - notices at once when Wi-Fi drops, works out why (iPhone ended it, the
 *    hotspot vanished, weak signal, or Android itself hung up — from
 *    wpa_supplicant's disconnect reason with root) and records it;
 *  - while connected, tells "no internet behind the hotspot" (iPhone has no
 *    mobile data — tunnel) apart from a broken Wi-Fi link by pinging the
 *    hotspot itself and probing the internet;
 *  - when lost, scans every few seconds and, if the hotspot is visible but
 *    Android doesn't rejoin, makes it rejoin (root): first a "user" connect
 *    through [RootWifi] — that also clears Android 10's no-internet block,
 *    which otherwise keeps it off the hotspot for good after a tunnel —
 *    then Wi-Fi off/on + connect — retried fast, no give-up ([WifiPlan]). If the hotspot isn't visible there's nothing
 *    to join: it says so (open Personal Hotspot on the iPhone) and keeps
 *    scanning.
 *  - with root, stops Android hanging up when the hotspot misses a few
 *    ARP replies (`cmd wifi set-ipreach-disconnect disabled`).
 *
 * Aggressive since 2026-11-08 (owner: only the iPhone hotspots + Starlink
 * are used, battery doesn't matter): "ours" = every saved network (root) +
 * every one we've been on; scans every 2 s while down and joins whichever
 * of ours shows up, retrying fast ([WifiPlan]); none visible but an iPhone
 * on the car's Bluetooth → [BtKick] (Bluetooth off/on fires the iPhone's
 * "turn hotspot on" automation).
 */
object WifiDoctor {
    private const val KEEP = 60
    private const val WEAK_RSSI = -80
    private const val NOTIFY_ID = 107 // the radio has 7
    /** "Ours" seen this recently counts as visible. */
    /** 15 s: the iPhone is sometimes missing from one scan. */
    private const val VISIBLE_MS = 15_000L
    /** The hotspot silent this long (and a fresh check failing) before a forced reconnect. */
    private const val STALL_MS = 60_000L
    @Volatile private var lastStallFixAt = 0L
    /** Automatic network switches per session before Dock stops and asks. */
    private const val MAX_JUMPS = 3
    /** Stay on a network this long after switching to it (unless it doesn't work). */
    private const val DWELL_MS = 2 * 60_000L
    private const val ASK_ID = 108
    private const val CHANNEL = "wifi"

    enum class Fault(val label: String) {
        IPHONE("iPhone"), ANDROID("Android"), SIGNAL("weak signal / range"), NO_DATA("no mobile data (tunnel?)"), UNKNOWN("unclear")
    }

    // --- Live state (worker thread writes, UI reads) -------------------------
    @Volatile var enabled = true
    @Volatile var connected = false
    @Volatile var ssid: String? = null
    @Volatile var rssi = 0
    @Volatile var linkMbps = 0
    @Volatile var freqMhz = 0
    @Volatile var gateway: String? = null
    /** Hotspot answers a ping (ms), null = no answer / not checked. */
    @Volatile var gatewayPingMs: Int? = null
    private var gatewayIface: String? = null
    /** Internet through Wi-Fi: true/false, null = not checked yet. */
    @Volatile var internet: Boolean? = null
    @Volatile var validated = false
    /** elapsedRealtime the target was last seen in a scan, and how strong. */
    @Volatile var targetSeenAt = 0L
    @Volatile var targetSeenRssi = 0
    @Volatile var downSince = 0L
    @Volatile var upSince = 0L
    @Volatile var noInternetSince = 0L
    /** Rejoin attempts during this drop. */
    @Volatile var restarts = 0
    /** Our networks: every saved one (root) + every one we've been on. */
    @Volatile var ours: Set<String> = emptySet()
    /** Ours seen in scans: SSID → dBm, and when any of them was last seen. */
    @Volatile var oursVisible: Map<String, Int> = emptyMap()
    @Volatile var oursSeenAt = 0L
    private val plan = WifiPlan()
    /** Rolling ping meter to the hotspot (every 2 s while connected) — the "about to drop" hint. */
    val link = LinkQuality()
    /** What the link looked like just before the last drop (for the toast and the event). */
    @Volatile var beforeLastDrop: String? = null
    private val pingThread = HandlerThread("wifi-ping").apply { start() }
    private val pinger = Handler(pingThread.looper)
    private val pingLoop = object : Runnable {
        override fun run() {
            val gw = gateway
            var pingMs = -2
            if (connected && gw != null) {
                val ms = ping(gw, waitSec = 1)
                if (ms != null) lastGatewayAnswerAt = now()
                link.add(ms)
                pingMs = ms ?: -1
                DebugLog.change("WIFI", "link", link.level().name, "${link.text()} · via $rttMethod to $gw")
            }
            // History for the drop card and the dashboard.
            if (::app.isInitialized) runCatching {
                val state = when { !enabled -> 2; !connected -> 0; internet == false -> 3; else -> 1 }
                NetHistory.sample(app, state, if (connected) ssid else null, if (connected) rssi else 0, pingMs, if (connected) linkMbps else 0)
            }
            pinger.postDelayed(this, 2_000L)
        }
    }
    // --- Parallel checks: the iPhone link and the real internet, every 30 s and on demand ---------------
    /** Last result of the three checks and what they mean ([NetVerdict]). */
    @Volatile var checks: NetVerdict.Checks? = null
    @Volatile var verdict = NetVerdict.Verdict(NetVerdict.Level.UNKNOWN, "Not checked yet")
    @Volatile var checkedAt = 0L
    @Volatile var lastGatewayAnswerAt = 0L
    /** Internet checks failed in a row (each 30 s apart, or sooner on demand). */
    @Volatile var failedChecks = 0
    @Volatile var firstFailedAt = 0L
    private val checkPool = java.util.concurrent.Executors.newFixedThreadPool(3)
    private val checker = Handler(HandlerThread("wifi-checks").apply { start() }.looper)
    private const val CHECK_EVERY_MS = 30_000L
    private val checkLoop = object : Runnable {
        override fun run() {
            runCatching { runChecks() }
            checker.removeCallbacks(this)
            checker.postDelayed(this, CHECK_EVERY_MS)
        }
    }

    /** Check now (doctor opened, "Check now", just connected). */
    fun checkNow() {
        if (!::app.isInitialized) return
        checker.removeCallbacks(checkLoop)
        checker.post(checkLoop)
    }

    /** iPhone ping, fresh DNS lookup and a real web request — all three at the same time, ~5 s at most. */
    private fun runChecks() {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = wifiNetwork(cm)
        if (!connected || net == null) return
        val gw = gateway
        val dnsServer = cm.getLinkProperties(net)?.dnsServers?.firstOrNull { it is java.net.Inet4Address } ?: cm.getLinkProperties(net)?.dnsServers?.firstOrNull()
        val fHot = checkPool.submit<Int?> { gw?.let { ping(it, waitSec = 2) } }
        val fDns = checkPool.submit<Int?> { dnsServer?.let { dnsCheck(net, it) } }
        val fHttp = checkPool.submit<Pair<Int?, Int?>> { httpCheck(net) }
        // Wait as long as each check's own timeouts allow (they run at the same time): a slow answer isn't "none".
        fun <T> Future<T>.within(sec: Long): T? = runCatching { get(sec, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()
        val hotMs = fHot.within(5)
        val dnsMs = fDns.within(9)
        val (httpCode, httpMs) = fHttp.within(26) ?: (null to null)
        if (hotMs != null) lastGatewayAnswerAt = now()
        // The 2 s pinger counts too: one lost ping isn't "the iPhone isn't answering".
        val hotOk = if (gw == null) null else hotMs != null || now() - lastGatewayAnswerAt < 6_000
        val c = NetVerdict.Checks(hotMs, hotOk, dnsMs, if (dnsServer == null) null else dnsMs != null, httpMs, httpCode)
        val v = NetVerdict.classify(c)
        checks = c
        verdict = v
        checkedAt = now()
        if (v.internet == false) { if (failedChecks == 0) firstFailedAt = now(); failedChecks++ } else failedChecks = 0
        NetHistory.check(hotMs, dnsMs, httpMs, httpCode, v.level.name)
        DebugLog.change("WIFI", "verdict", v.level.name,
            "${v.text} · iPhone ${hotMs ?: "—"} ms · DNS ${dnsMs ?: "—"} ms · web ${httpCode ?: "—"} in ${httpMs ?: "—"} ms")
        worker.post { applyProbe(v.internet != false) }
    }

    /** A random, never-cached name straight to the hotspot's DNS server over Wi-Fi: answered only through the iPhone's data. */
    /** A fresh DNS lookup through the hotspot: two queries (3 s, then 4 s) — one lost UDP packet isn't "no internet". */
    private fun dnsCheck(net: Network, server: java.net.InetAddress): Int? =
        dnsOnce(net, server, 3_000) ?: dnsOnce(net, server, 4_000)

    private fun dnsOnce(net: Network, server: java.net.InetAddress, timeoutMs: Int): Int? = runCatching {
        val id = (Math.random() * 65535).toInt()
        val name = "dock" + java.lang.Long.toString((Math.random() * 1e12).toLong(), 36) + ".connectivitycheck.gstatic.com"
        val q = NetVerdict.dnsQuery(id, name)
        java.net.DatagramSocket().use { s ->
            net.bindSocket(s)
            s.soTimeout = timeoutMs
            val start = System.nanoTime()
            s.send(java.net.DatagramPacket(q, q.size, server, 53))
            val buf = ByteArray(512)
            val reply = java.net.DatagramPacket(buf, buf.size)
            while (true) {
                s.receive(reply)
                if (NetVerdict.dnsAnswered(id, buf, reply.length)) return@runCatching ((System.nanoTime() - start) / 1_000_000).toInt()
                if (reply.length >= 2 && ((buf[0].toInt() and 0xff shl 8) or (buf[1].toInt() and 0xff)) == id) return@runCatching null // SERVFAIL etc.
            }
            @Suppress("UNREACHABLE_CODE") null
        }
    }.getOrNull()

    /**
     * generate_204 over Wi-Fi: (HTTP code, ms from the first try). HTTPS first; if that fails, plain HTTP to a
     * second Google host (no TLS handshake) — one slow or lost request isn't "no internet". ≤ 12 s each.
     */
    private fun httpCheck(net: Network): Pair<Int?, Int?> {
        val start = System.nanoTime()
        val a = httpOnce(net, "https://www.google.com/generate_204")
        val code = if (a == 204) a else httpOnce(net, "http://connectivitycheck.gstatic.com/generate_204") ?: a
        return code to ((System.nanoTime() - start) / 1_000_000).toInt()
    }

    private fun httpOnce(net: Network, url: String): Int? = runCatching {
        val c = net.openConnection(URL(url)) as HttpURLConnection
        c.connectTimeout = 6_000
        c.readTimeout = 6_000
        c.instanceFollowRedirects = false
        c.useCaches = false
        val t = SystemClock.elapsedRealtime()
        try {
            c.responseCode.also { val d = c.date; if (d > 0) Upkeep.fromWeb(app, d, SystemClock.elapsedRealtime() - t) }
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    /** Android's auto-join state for the hotspot (root), e.g. "PERMANENTLY_DISABLED NO_INTERNET_PERMANENT". */
    @Volatile var joinStatus: String? = null
    @Volatile var lastAction = ""
    @Volatile var hasRoot: Boolean? = null

    private val thread = HandlerThread("wifi-doctor").apply { start() }
    /** Fast: reads the Wi-Fi state every 2 s / on every Android event. Never blocks on network or root. */
    private val worker = Handler(thread.looper)
    /** Slow work (internet check, joins, Bluetooth kicks, root calls) — so the state above never lags behind it. */
    private val actions = Handler(HandlerThread("wifi-actions").apply { start() }.looper)
    @Volatile private var acting = false
    private var lastRootCheck = 0L
    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var started = false
    @Volatile private var lastRestartAt = 0L
    /** When Dock itself last switched Wi-Fi off/on (so an off we didn't do is noticed and traced). */
    @Volatile private var ourToggleAt = 0L
    private var lastRssis = ArrayDeque<Int>()
    private var notified = false
    /** A drop is waiting for its reason; a quick comeback is noted here until it's written. */
    private var dropPending = false
    private var pendingAfter: String? = null
    private val listeners = mutableSetOf<() -> Unit>()
    fun addListener(l: () -> Unit) = synchronized(listeners) { listeners += l }
    fun removeListener(l: () -> Unit) = synchronized(listeners) { listeners -= l }
    private fun changed() {
        val ls = synchronized(listeners) { listeners.toList() }
        main.post { ls.forEach { it() } }
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun sp() = app.getSharedPreferences("core_dock", Context.MODE_PRIVATE)

    /** The network to keep: the last one we were connected to (the hotspot). */
    val target: String? get() = if (::app.isInitialized) sp().getString("wifiTarget", null) else null
    var autoFix: Boolean
        get() = sp().getBoolean("wifiAutoFix", true)
        set(v) { sp().edit().putBoolean("wifiAutoFix", v).apply(); changed() }
    var keepAlive: Boolean
        get() = sp().getBoolean("wifiKeepAlive", true)
        set(v) { sp().edit().putBoolean("wifiKeepAlive", v).apply(); changed() }
    var btKick: Boolean
        get() = sp().getBoolean("wifiBtKick", true)
        set(v) { sp().edit().putBoolean("wifiBtKick", v).apply(); changed() }

    private fun learned(): Set<String> = sp().getString("wifiKnown", "")!!.split('\n').filter { it.isNotBlank() }.toSet()

    @Volatile private var oursLoadedAt = 0L

    /** Saved networks (root) + learned ones. Worker thread. */
    private fun loadOurs() {
        val saved = if (hasRoot == true) {
            val apk = app.applicationInfo.sourceDir
            Root.output("CLASSPATH=$apk app_process /system/bin ${RootWifi::class.java.name} list")
                ?.lines()?.lastOrNull { it.startsWith("list") }?.removePrefix("list")?.trim()
                ?.split(',')?.filter { it.isNotBlank() }
                ?.mapNotNull { h -> runCatching { String(h.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), Charsets.UTF_8) }.getOrNull() }
                .orEmpty()
        } else emptyList()
        ours = saved.toSet() + learned() + listOfNotNull(target)
        oursLoadedAt = now()
    }

    private val tick = object : Runnable {
        override fun run() {
            runCatching { check() }
            worker.removeCallbacks(this)
            // Every 2 s: reading the state is cheap now that the slow work runs on [actions].
            worker.postDelayed(this, 2_000L)
        }
    }

    /** From the dock service (idempotent). */
    fun start(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        BtKick.start(app)
        val kick = { worker.removeCallbacks(tick); worker.post(tick) }
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) worker.post { runCatching { readScan() } } else kick()
            }
        }, IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        })
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        runCatching {
            cm.registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { kick() }
                    override fun onLost(network: Network) { kick() }
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { kick() }
                },
            )
        }
        actions.post { rootSetup() }
        worker.post(tick)
        pinger.post(pingLoop)
        checker.postDelayed(checkLoop, 5_000)
    }

    /**
     * Root (su or the head unit's own adb — [Root]) and what needs it once per boot. Re-run every minute
     * until it works: adb may only be ready (or allowed) a little after the dock starts.
     */
    private fun rootSetup() {
        val was = hasRoot
        hasRoot = Root.run("id")
        if (hasRoot == was) return
        DebugLog.log("WIFI", "root: ${if (hasRoot == true) "yes, via ${Root.via()}" else "NO (${Root.via()}) — forced rejoin, Wi-Fi restart and Bluetooth kick won't work"}")
        if (hasRoot == true) {
            // Once root works: the full scan into the debug log — but not while Waze starts after power-on: its dozens of root
            // commands competed with Waze for the disk (2026-12-26, Waze waiting on it at 39 s). 3 min after power-on at the earliest.
            val wait = (3 * 60_000L - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)
            Thread { Thread.sleep(wait); Diagnostics.runAsync(app) }.start()
            // Scans more often than 4 per 2 min (Android's default throttle).
            val ok = Root.run(
                "settings put global wifi_scan_throttle_enabled 0",
                // Android 10 drops Wi-Fi when the gateway misses ARP replies — iPhones in power save / dead spots do. Not kept across reboots.
                "cmd wifi set-ipreach-disconnect disabled",
            )
            DebugLog.log("WIFI", "Android's 'drop Wi-Fi when the iPhone misses ARP replies': " + if (ok) "switched off" else "couldn't switch off")
        }
        loadOurs()
    }

    /** Re-read the state now (a doctor / debug screen just opened) and run the internet checks. */
    fun refreshNow() {
        if (::app.isInitialized) worker.post { runCatching { check() } }
        checkNow()
    }

    /**
     * Wi-Fi still says "connected" but the iPhone hasn't answered for [STALL_MS] AND the internet check
     * failed twice in a row: ASK the owner whether to reconnect ([WifiAsk], owner 2026-11-20 — never
     * by itself any more). Lost pings or one failed check (tunnel, slow web) are not enough.
     */
    private fun recoverStall() {
        val gw = gateway ?: return
        val silent = now() - maxOf(lastGatewayAnswerAt, upSince)
        // 12 s quiet: get a fresh verdict from the parallel checks before deciding anything.
        if (silent >= 12_000 && now() - checkedAt > 10_000) checkNow()
        if (silent < STALL_MS || hasRoot != true) return
        // Pings can be lost while the internet works: two failed checks in a row, the last one fresh.
        if (now() - checkedAt > 15_000 || verdict.internet != false || failedChecks < 2 || now() - firstFailedAt < 20_000) return
        val name = ssid ?: return
        // A dead spot (the unit's 4G hears no network): the iPhone has no data, reconnecting can't help.
        if (Cellular.coverage == false) { DebugLog.change("WIFI", "stall", "dead spot — not reconnecting", Cellular.text); return }
        // Owner 2026-12-28: fix it by itself (the 2026-11-20 "ask first" rule is replaced). At most once every 3 min.
        if (now() - lastStallFixAt < 3 * 60_000L) return
        lastStallFixAt = now()
        run {
            DebugLog.log("WIFI", "stall: reconnecting by itself — $name, $gw silent ${silent / 1000} s, internet check failed $failedChecks×")
            lastAction = "Reconnecting to $name (silent hotspot)"
            record("Hotspot stalled", "Wi-Fi stayed connected but the iPhone didn't answer — reconnected by itself.", Fault.IPHONE, silent)
            actions.post {
                val r = rootWifi("switch", name)
                DebugLog.log("WIFI", "stall: rejoin $name → ${r ?: "root refused"}")
                Thread.sleep(10_000)
                if (now() - lastGatewayAnswerAt > 60_000) {
                    DebugLog.log("WIFI", "stall: still silent — Wi-Fi off/on, then join $name")
                    ourToggleAt = now(); Root.run("svc wifi disable", "sleep 2", "svc wifi enable", "sleep 5")
                    rootWifi("switch", name)
                }
                refreshNow()
            }
        }
    }

    /** "Reconnect now" on the doctor screen: skip the waiting. */
    fun reconnectNow() = actions.post {
        runCatching { act(force = true) }
        refreshNow()
    }

    // --- Buttons (Car home's Wi-Fi page and the doctor screen) -------------------------------

    /** Something the owner (or the plan) started is running: what, and since when (elapsedRealtime). */
    class Busy(val what: String, val at: Long)
    @Volatile var busy: Busy? = null
        private set
    /** How the last button ended. */
    class Note(val text: String, val at: Long)
    @Volatile var note: Note? = null
        private set
    /** The last Bluetooth kick, by hand or automatic (elapsedRealtime), 0 = none. */
    @Volatile var kickedAt = 0L
        private set
    /** The plan's last decision and when it was made: what it's waiting for. */
    @Volatile var step: WifiPlan.Step? = null
        private set
    @Volatile var stepAt = 0L
        private set

    /** One button at a time: a second tap while one runs is ignored (the page shows what's running). */
    private fun manual(what: String, block: () -> String) {
        synchronized(this) {
            if (busy != null) return
            busy = Busy(what, now())
        }
        changed()
        actions.post {
            val end = runCatching(block).getOrElse { "$what failed: ${it.message ?: it.javaClass.simpleName}" }
            DebugLog.log("WIFI", "button “$what”: $end")
            lastAction = end
            note = Note(end, now())
            busy = null
            changed()
            refreshNow()
        }
    }

    private fun waitFor(ms: Long, ok: () -> Boolean): Boolean {
        val until = now() + ms
        while (now() < until) { if (ok()) return true; SystemClock.sleep(400) }
        return ok()
    }

    /** "Kick Bluetooth": off, 5 s, on. Also ends the plan's wait: its next automatic kick counts from now. */
    fun kickNow() = manual("Switching Bluetooth off and on") {
        if (BtKick.inCall(app)) return@manual "You're in a call: Bluetooth left alone"
        kickedAt = now()
        synchronized(plan) { plan.kickedByHand(now()) }
        val r = BtKick.kick(offS = 5, judged = !connected)
        "Bluetooth kick: $r"
    }

    /**
     * "Reset Wi-Fi": the Wi-Fi chip really off and on. With "scanning always available" on, Android keeps the
     * chip and its driver running while Wi-Fi is "off", so that is switched off meanwhile (one shell command:
     * the old value comes back even if Dock dies half-way).
     */
    fun resetNow() = manual("Resetting Wi-Fi") {
        if (hasRoot != true) return@manual "No root: Wi-Fi can't be reset from here"
        val was = if (connected) ssid else null
        ourToggleAt = now()
        val ok = Root.run(
            "v=\$(settings get global wifi_scan_always_enabled)", "settings put global wifi_scan_always_enabled 0",
            "svc wifi disable", "sleep 4", "svc wifi enable",
            "if [ \"\$v\" = null ]; then settings delete global wifi_scan_always_enabled; else settings put global wifi_scan_always_enabled \$v; fi",
        )
        if (!ok) { Root.run("svc wifi enable"); return@manual "Wi-Fi couldn't be reset (root refused)" }
        // Android usually rejoins by itself; if not after 8 s, join what's in range.
        SystemClock.sleep(2_000)
        val up = { enabled && connected }
        if (!waitFor(8_000, up)) {
            (was?.takeIf { it in oursVisible } ?: best() ?: was ?: target)?.let { rootWifi("enable", it) }
            waitFor(12_000, up)
        }
        if (up()) "Wi-Fi was reset, back on ${ssid ?: "Wi-Fi"}" else "Wi-Fi was reset, none of your networks joined yet"
    }

    /** The owner picked a network: go there now and stay on it for this session ("Auto" lets go again). */
    fun joinNow(name: String) = manual("Joining $name") {
        if (hasRoot != true) return@manual "No root: use + to pick $name in Android's Wi-Fi settings"
        ownerChoice(name)
        val r = rootWifi("switch", name)
        DebugLog.log("WIFI", "owner picked $name → ${r ?: "root refused"}")
        if (r?.startsWith("ok") == true && waitFor(20_000) { connected && ssid == name }) return@manual "On $name"
        ownerChoice(null)
        if (r?.startsWith("missing") == true) "$name isn't saved on this unit: use + to add it" else "$name didn't connect, choosing automatically again"
    }

    /**
     * "Auto": the doctor's own flow, now. Down: its next step without the wait. Connected: check first, and
     * only a hotspot that stopped answering is reconnected (no mobile data can't be fixed from the car).
     */
    fun autoNow() = manual("Checking and fixing") {
        ownerChoice(null)
        if (!autoFix) autoFix = true
        if (!connected) {
            act(force = true)
            waitFor(20_000) { connected }
            return@manual if (connected) "Connected to ${ssid ?: "Wi-Fi"}" else lastAction
        }
        val asked = now()
        checkNow()
        waitFor(28_000) { checkedAt >= asked || !connected }
        val v = verdict
        if (v.level != NetVerdict.Level.STALLED) return@manual if (v.internet == true) "Nothing to fix. ${v.text}" else v.text
        val name = ssid ?: return@manual v.text
        rootWifi("switch", name)
        val from = now()
        SystemClock.sleep(3_000)
        if (waitFor(12_000) { connected && lastGatewayAnswerAt > from }) "Reconnected to $name, it answers again"
        else "$name still doesn't answer. Try Reset Wi-Fi, or toggle the hotspot on the iPhone"
    }

    // --- Our networks in range, for the page ---------------------------------------------------

    class Seen(val ssid: String, val rssi: Int, val freqMhz: Int, val at: Long)
    private val nearby = java.util.concurrent.ConcurrentHashMap<String, Seen>()
    @Volatile private var pageScanAt = 0L

    /** Saved networks seen in the last 75 s, the connected one first, then the strongest. */
    fun nearbyNow(): List<Seen> {
        val fresh = nearby.values.filter { now() - it.at < 75_000 && !(connected && it.ssid == ssid) }.sortedByDescending { it.rssi }
        val on = if (connected) ssid?.let { Seen(it, rssi, freqMhz, now()) } else null
        return listOfNotNull(on) + fresh
    }

    /** The page is open: keep the list fresh. Every 20 s only — a scan takes the radio off the hotspot's channel. */
    fun pageOpen() {
        if (!::app.isInitialized || busy != null || now() - pageScanAt < 20_000) return
        pageScanAt = now()
        worker.post {
            if (hasRoot == true && now() - oursLoadedAt > 60_000) actions.post { runCatching { loadOurs() } }
            @Suppress("DEPRECATION") runCatching { (app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).startScan() }
        }
    }

    // --- The check ------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun wifiNetwork(cm: ConnectivityManager): Network? =
        cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    @SuppressLint("MissingPermission")
    private fun check() {
        if (hasRoot != true && now() - lastRootCheck > 60_000) {
            lastRootCheck = now()
            actions.post { rootSetup() }
        }
        val wm = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wasConnected = connected
        val wasEnabled = enabled
        enabled = wm.isWifiEnabled
        if (wasEnabled && !enabled && now() - ourToggleAt > 15_000) {
            // Seen 2026-11-17/18/20: Wi-Fi switched OFF ~65 s into a drop and every ~65 s after — not by Dock.
            // Find out who: Android logs every setWifiEnabled with the calling package.
            actions.post {
                // setWifiEnabled names the caller (2026-11-23: package=com.android.shell uid=0 = a root shell command, every ~65 s).
                // The shell processes alive now show which script runs it (its `sleep` and parent).
                val who = Root.output(
                    "logcat -b main,system -d -t 3000 | grep -E 'setWifiEnabled|SelfRecovery|WifiController.*(recover|disable)' | grep -v getWifi | tail -n 6",
                    "echo PROCESSES:",
                    "ps -A -o PID,PPID,USER,ETIME,ARGS 2>/dev/null | grep -E ' (sh|/system/bin/sh|sleep|svc|nohup|busybox)( |$)' | grep -v grep | head -n 25",
                    "true",
                )
                NetHistory.event("off", "Wi-Fi switched off — not by Car home")
                DebugLog.log("WIFI", "Wi-Fi switched OFF — not by Car home. Android's log: " + (who?.trim()?.lines()?.joinToString(" ⏎ ")?.take(2500)?.ifEmpty { "(nothing matching)" } ?: "(log not readable)"))
            }
        }
        val net = wifiNetwork(cm)
        @Suppress("DEPRECATION") val info = wm.connectionInfo
        connected = net != null || (info != null && info.supplicantState == SupplicantState.COMPLETED && info.networkId != -1)
        if (connected) {
            val name = info?.ssid?.trim('"')?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
            if (name != null) {
                ssid = name
                if (name != target) sp().edit().putString("wifiTarget", name).apply()
                if (name !in learned()) {
                    sp().edit().putString("wifiKnown", (learned() + name).joinToString("\n")).apply()
                    ours = ours + name
                }
            }
            // -127 is Android's "no reading" (the link is already going down), not a signal: keep the last real one.
            // (2026-11-27 on the unit: the drop card said "Signal too weak (-127 dBm)" while the signal was -42.)
            val r = info?.rssi ?: 0
            if (r in -120..-1) {
                rssi = r
                lastRssis.addLast(r)
                while (lastRssis.size > 6) lastRssis.removeFirst()
            }
            linkMbps = info?.linkSpeed ?: 0
            freqMhz = info?.frequency ?: 0
            validated = net?.let { cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) } == true
            // IPv4 first (iPhone: 172.20.10.1); an IPv6 link-local gateway needs ping6 with the interface.
            val lp = net?.let { cm.getLinkProperties(it) }
            val gws = lp?.routes?.filter { it.isDefaultRoute && it.gateway != null && !it.gateway!!.isAnyLocalAddress }?.mapNotNull { it.gateway }.orEmpty()
            val gw = gws.firstOrNull { it is java.net.Inet4Address } ?: gws.firstOrNull()
            if (gw != null) {
                gateway = gw.hostAddress?.substringBefore('%')
                gatewayIface = if (gw is java.net.Inet6Address) lp?.interfaceName else null
            }
        }

        val lastSsid = lastConnectedSsid
        if (connected) lastConnectedSsid = ssid
        DebugLog.change("WIFI", "connection", if (!enabled) "OFF" else if (connected) "connected ${ssid ?: "?"}" else "DOWN",
            "rssi $rssi · ours visible ${oursVisible.keys} · bt ${BtKick.phoneConnected()} ${BtKick.phone ?: ""}")
        when {
            connected && !wasConnected -> back()
            connected && wasConnected && ssid != lastSsid && lastSsid != null -> DebugLog.log("WIFI", "switched network: $lastSsid → $ssid")
            !connected && wasConnected -> lost()
            !connected && downSince == 0L -> downSince = now() // started while down
        }

        BtKick.judge(oursSeenAt, connected)
        if (connected) {
            preferIPhone(wm)
            synchronized(plan) { plan.next(WifiPlan.Input(now(), true, false, false, null, -1, false, enabled)) } // resets the plan
            gatewayPingMs = link.avgMs() // the 2 s pinger keeps this current
            // Internet: the parallel checks run every 30 s on their own thread ([runChecks]).
            recoverStall()
        } else {
            gatewayPingMs = null
            internet = null
            // Scan without a break (owner, 2026-12-22): the next one starts when one ends ([readScan]); this is the first, and
            // the one after a scan that brought no answer. Never while Android is mid-join or right after our own join:
            // a scan takes the radio off-channel and can abort the association.
            @Suppress("DEPRECATION") val sup = runCatching { wm.connectionInfo?.supplicantState }.getOrNull()
            val joiningNow = sup in setOf(SupplicantState.ASSOCIATING, SupplicantState.ASSOCIATED, SupplicantState.AUTHENTICATING,
                SupplicantState.FOUR_WAY_HANDSHAKE, SupplicantState.GROUP_HANDSHAKE, SupplicantState.COMPLETED)
            if (!joiningNow && now() - lastDownScan > 4_000 && now() - lastRestartAt > JOIN_QUIET_MS) {
                lastDownScan = now()
                @Suppress("DEPRECATION") runCatching { wm.startScan() }
            }
            if (autoFix && !acting) {
                acting = true
                actions.post { try { runCatching { act(force = false) } } finally { acting = false } }
            }
            notifyLost()
        }
        changed()
    }

    private var lastConnectedSsid: String? = null
    private var lastPreferScan = 0L
    @Volatile private var lastDownScan = 0L
    /** After our own join: no scan while the radio is getting on the network. */
    private const val JOIN_QUIET_MS = 4_000L
    private var lastPreferSwitch = 0L
    private var preferTries = 0
    /** Automatic network switches this session (since the dock started or the owner last answered). */
    private val jumps = mutableListOf<Long>()
    /** After [MAX_JUMPS] switches: no more automatic ones until the owner answers. */
    @Volatile private var held = false
    /** The owner's choice for this session (null = automatic). */
    @Volatile var pinned: String? = null
        private set

    /** The owner answered "which network?": [ssid] to stay on it this session, null to keep switching automatically. */
    fun ownerChoice(ssid: String?) {
        held = false
        jumps.clear()
        pinned = ssid
        DebugLog.log("WIFI", if (ssid == null) "owner: keep switching automatically (counter reset)" else "owner: stay on $ssid this session")
        lastAction = if (ssid == null) "Switching networks automatically" else "Staying on $ssid (your choice)"
        if (::app.isInitialized) runCatching { (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ASK_ID) }
        refreshNow()
    }

    /** "Wi-Fi switched 3 times — which network?" with one button per answer. */
    private fun askOwner(current: String?, other: String) {
        DebugLog.log("WIFI", "prefer: ${jumps.size} switches this session — holding on ${current ?: "—"}, asking the owner (other: $other)")
        lastAction = "Switched ${jumps.size}× — holding on ${current ?: "this network"}, waiting for your choice"
        runCatching {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Wi-Fi lost", NotificationManager.IMPORTANCE_LOW))
            fun choice(code: Int, ssid: String?, label: String) = Notification.Action.Builder(
                null as android.graphics.drawable.Icon?, label,
                PendingIntent.getService(app, code, Intent(app, CoreService::class.java).setAction(CoreService.ACTION_WIFI_CHOICE)
                    .putExtra(CoreService.EXTRA_SSID, ssid ?: ""), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            ).build()
            val b = Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_dock)
                .setContentTitle("Wi-Fi switched ${jumps.size}× — which network?")
                .setStyle(Notification.BigTextStyle().bigText("${current ?: "This network"} and $other keep trading places. Car home stays where it is until you choose."))
                .setContentIntent(PendingIntent.getActivity(app, 21, Intent(app, WifiDoctorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            current?.let { b.addAction(choice(22, it, "Stay on $it")) }
            b.addAction(choice(23, other, "Use $other"))
            b.addAction(choice(24, null, "Keep switching"))
            nm.notify(ASK_ID, b.build())
        }
    }
    /** Networks whose internet just failed (a Starlink with no internet): not switched to for 10 min. */
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Owner's rule ([WifiPrefer], 2026-11-15): a working Starlink with a decent signal first, the iPhone
     * hotspot when Starlink is away, weak or without internet. Scans every 6 s; retries every 20 s, every
     * 60 s after 3 tries that didn't stick. Uses the root join ([RootWifi] "enable": user-connect, others off).
     */
    private fun preferIPhone(wm: WifiManager) {
        val current = ssid
        // Once a minute while connected (was every 6 s): each scan takes the radio off the iPhone's channel —
        // the regular ping spikes on the owner's drop card (2026-11-27), worst when the iPhone already struggles.
        if (now() - lastPreferScan > 60_000) {
            lastPreferScan = now()
            @Suppress("DEPRECATION") runCatching { wm.startScan() }
        }
        val visible = if (now() - oursSeenAt < 75_000) oursVisible else emptyMap()
        // What we're on: its signal, and whether its internet worked at the last check (≤ 90 s old).
        val works = if (connected && now() - checkedAt < 90_000) verdict.internet else null
        if (connected && current != null && works == false) failedAt[current] = now()
        val avoid = failedAt.filterValues { now() - it < 10 * 60_000L }.keys
        val auto = WifiPrefer.switchTo(current, visible, if (connected) rssi else null, works, avoid)
        // The owner chose a network for this session: only ever go back to it.
        val p = pinned
        val to = if (p != null) p.takeIf { current != p && visible.containsKey(it) } else auto
        if (to == null) {
            preferTries = 0
            return
        }
        if (p == null) {
            if (held) return
            // Just switched: give it 2 min before judging again — unless it isn't working at all.
            if (now() - lastPreferSwitch < DWELL_MS && connected && works != false) return
            // Third automatic switch this session: stop and ask the owner instead.
            if (jumps.size >= MAX_JUMPS) {
                held = true
                askOwner(current, to)
                return
            }
        }
        val gap = if (preferTries < 3) 20_000L else 60_000L
        if (now() - lastPreferSwitch < gap || hasRoot != true) {
            if (hasRoot != true) DebugLog.change("WIFI", "prefer", "$to visible but no root to switch from $current")
            return
        }
        // Owner 2026-11-20: switching drops the connection — ask first, never by itself.
        lastPreferSwitch = now()
        val why = when {
            !connected -> "Wi-Fi is down and $to is in range (${visible[to]} dBm)."
            works == false -> "$current's internet check failed${if (failedChecks > 1) " $failedChecks× in a row" else ""}; $to is in range (${visible[to]} dBm)."
            else -> "$to is in range (${visible[to]} dBm) and is preferred over $current (${rssi} dBm, internet ${if (works == true) "works" else "not checked"})."
        }
        if (!connected) {
            // Nothing working to cut: just join.
            preferTries++
            actions.post { DebugLog.log("WIFI", "prefer: (down) join $to → ${rootWifi("enable", to) ?: "root refused"}"); refreshNow() }
            return
        }
        // Owner 2026-12-28: no pop-up. Switch by itself when this network's internet fails, or to the network you picked; otherwise stay.
        if (p == null && works != false) { DebugLog.change("WIFI", "prefer", "$to in range, staying on $current (internet works)"); return }
        run {
            DebugLog.log("WIFI", "prefer: switching by itself $current → $to — $why")
            preferTries++
            if (p == null) jumps += now()
            lastAction = "Switching to $to (no internet on $current)"
            actions.post {
                val r = rootWifi("switch", to)
                DebugLog.log("WIFI", "prefer: switch to $to → ${r ?: "root refused"}")
                refreshNow()
            }
        }
    }

    /** Internet check result (worker thread). */
    private fun applyProbe(ok: Boolean) {
        if (!connected) return
        run {
                if (internet != false && !ok) {
                    noInternetSince = now()
                } else if (internet == false && ok && noInternetSince > 0) {
                    val gwOk = gatewayPingMs != null
                    record(
                        "No internet for ${GpsDoctor.duration(now() - noInternetSince)}",
                        if (gwOk) "The hotspot answered, the internet didn't — the iPhone had no mobile data (tunnel / no coverage)."
                        else "Wi-Fi stayed connected but the hotspot stopped answering.",
                        if (gwOk) Fault.NO_DATA else Fault.IPHONE, now() - noInternetSince,
                    )
                    noInternetSince = 0L
                }
                internet = ok
                DebugLog.change("WIFI", "internet", if (ok) "works" else "NONE", "hotspot ping ${gatewayPingMs ?: "no answer"} ms · ${ssid}")
        }
        changed()
    }

    private fun back() {
        NetHistory.event("back", "Back on ${ssid ?: "Wi-Fi"}" + if (downSince > 0) " after ${GpsDoctor.duration(now() - downSince)}" else "")
        main.post { DropCard.back(ssid) }
        lastGatewayAnswerAt = now() // fresh link: give the pinger its 20 s
        checkNow()
        val down = if (downSince > 0) now() - downSince else 0L
        if (down > 0) {
            val how = if (restarts > 0) "after Car home forced a rejoin ($restarts×)" else "by itself"
            val after = "back $how after ${GpsDoctor.duration(down)}"
            if (dropPending) pendingAfter = after else amendLast(after)
        }
        downSince = 0L
        upSince = now()
        restarts = 0
        link.clear()
        lastAction = ""
        internet = null
        if (notified) {
            (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFY_ID)
            notified = false
        }
    }

    private fun lost() {
        // How the link was just before: justified by bad reception, or sudden? Toast now, stored with the event.
        val (justified, before) = LinkQuality.beforeDrop(lastRssis.lastOrNull() ?: rssi, lastRssis.maxOrNull() ?: rssi, link)
        beforeLastDrop = before
        val lostName = ssid ?: "Wi-Fi"
        NetHistory.event("drop", "Lost $lostName")
        runCatching { NetHistory.saveDrop(app, ssid) }
        // A small see-through card with the last 3 minutes (tap = the dashboard) instead of a plain toast.
        main.post { runCatching { DropCard.show(app, lostName, before) } }
        link.clear()
        runCatching { loadOurs() } // a network saved since the last drop counts too
        downSince = now()
        upSince = 0L
        restarts = 0
        val wasDeadSpot = noInternetSince > 0 || verdict.level == NetVerdict.Level.NO_DATA
        noInternetSince = 0L
        val lastGood = lastRssis.maxOrNull() ?: rssi
        val lastSeen = lastRssis.lastOrNull() ?: rssi
        val name = ssid ?: "Wi-Fi"
        if (!enabled) {
            record("Lost $name", "Wi-Fi was switched off on the head unit.", Fault.ANDROID, null)
            return
        }
        // Give the scan a moment, then decide with the supplicant's reason (root) + whether the hotspot is still there.
        dropPending = true
        pendingAfter = null
        actions.postDelayed({
            runCatching {
                val reason = if (hasRoot == true) disconnectReason() else null
                // Who ended it — the iPhone, or Android itself — and was it a dead spot (iPhone up, no internet)?
                val deadSpot = wasDeadSpot
                Cellular.readNow()
                DebugLog.log("WIFI", "drop of $name: " + (reason?.let { "code ${it.code} from ${if (it.local) "ANDROID (this unit)" else "the iPhone"}" } ?: "no disconnect code") +
                    (if (deadSpot) " · during a dead spot (no mobile data)" else "") + " · 4G: ${Cellular.text}" + " · last signal $lastSeen dBm")
                joinStatus = if (hasRoot == true) rootWifi("status", name)?.substringAfter(' ', "")?.takeIf { it.isNotBlank() } else null
                val visible = now() - targetSeenAt < 12_000
                val switched = ssid?.takeIf { connected && it != name }
                val (why, fault) = if (switched != null) "Android switched to another network: $switched." to Fault.ANDROID
                else explain(reason, visible, lastSeen, lastGood)
                val block = joinStatus?.takeIf { it.contains("DISABLED") }
                    ?.let { " Android has also blocked auto-join for it ($it) — it won't rejoin by itself; Car home clears that." } ?: ""
                record("Lost $name", why + block + " " + before, fault, null, pendingAfter)
                NetHistory.explainDrop(app, why)
                DropCard.reason(why)
            }
            dropPending = false
            pendingAfter = null
            changed()
        }, 8_000)
    }

    private data class Reason(val code: Int, val local: Boolean)

    /** wpa_supplicant writes "CTRL-EVENT-DISCONNECTED bssid=… reason=3 locally_generated=1" to logcat. */
    private fun disconnectReason(): Reason? {
        val out = Root.output("logcat -d -t 3000 | grep CTRL-EVENT-DISCONNECTED | tail -n 1") ?: return null
        val line = out.lines().lastOrNull { it.contains("CTRL-EVENT-DISCONNECTED") } ?: return null
        // Only if it's from the last two minutes ("MM-dd HH:mm:ss.SSS" at the start).
        val stamp = Regex("^(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d)").find(line)?.groupValues?.get(1)
        if (stamp != null) {
            val year = SimpleDateFormat("yyyy", Locale.US).format(Date())
            val t = runCatching { SimpleDateFormat("yyyy MM-dd HH:mm:ss", Locale.US).parse("$year $stamp")?.time }.getOrNull()
            if (t != null && System.currentTimeMillis() - t > 120_000) return null
        }
        val code = Regex("reason=(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return Reason(code, line.contains("locally_generated=1"))
    }

    private fun explain(r: Reason?, visible: Boolean, lastRssi: Int, bestRssi: Int): Pair<String, Fault> {
        val code = r?.let { " (code ${it.code}${if (it.local) ", from this device" else ", from the iPhone"})" } ?: ""
        if (r != null && !r.local) {
            return when (r.code) {
                3, 8 -> "The iPhone ended the connection — Personal Hotspot switched off or the iPhone stopped sharing$code."
                4 -> "The iPhone dropped the head unit for inactivity$code."
                5 -> "The iPhone has too many devices connected$code."
                15, 16, 2 -> "The iPhone rejected the security handshake — password or hotspot restarted$code."
                else -> "The iPhone ended the connection$code."
            } to Fault.IPHONE
        }
        if (r != null && r.local && r.code == 3 && visible && lastRssi > WEAK_RSSI) {
            return "Android hung up by itself while the hotspot was still there ($lastRssi dBm)$code." to Fault.ANDROID
        }
        if (lastRssi != 0 && lastRssi <= WEAK_RSSI) {
            return "Signal too weak ($lastRssi dBm, best $bestRssi) — the hotspot was too far or blocked$code." to Fault.SIGNAL
        }
        if (!visible) {
            return "The hotspot vanished — the iPhone stopped sharing (or went out of range)$code." to Fault.IPHONE
        }
        return if (r != null) "Connection broke while the hotspot was still visible — Wi-Fi driver / Android$code." to Fault.ANDROID
        else "Connection broke while the hotspot was still visible (no root, so no disconnect reason)." to Fault.UNKNOWN
    }

    // --- Getting back on ------------------------------------------------------

    private fun act(force: Boolean) {
        val down = if (downSince > 0) now() - downSince else 0L
        val root = hasRoot == true
        if (!enabled) {
            if (root) {
                lastAction = "Switching Wi-Fi on"
                DebugLog.log("WIFI", "Wi-Fi is off — switching it on")
                Root.run("svc wifi enable")
            } else lastAction = "Wi-Fi is off — switch it on (no root)"
            return
        }
        val visible = now() - oursSeenAt < VISIBLE_MS
        val wm = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION") val sup = runCatching { wm.connectionInfo?.supplicantState }.getOrNull()
        val joining = sup in setOf(
            SupplicantState.ASSOCIATING, SupplicantState.ASSOCIATED, SupplicantState.AUTHENTICATING,
            SupplicantState.FOUR_WAY_HANDSHAKE, SupplicantState.GROUP_HANDSHAKE, SupplicantState.COMPLETED,
        )
        val step = if (force) {
            when {
                visible -> WifiPlan.Step(WifiPlan.Action.JOIN, "joining now (asked)")
                BtKick.phoneConnected() == true && !BtKick.inCall(app) -> WifiPlan.Step(WifiPlan.Action.BT_KICK, "none of ours visible — Bluetooth kick (asked)")
                else -> WifiPlan.Step(WifiPlan.Action.NONE, "none of your networks visible, no iPhone on Bluetooth — scanning")
            }
        } else synchronized(plan) {
            plan.next(
                WifiPlan.Input(
                    now(), false, joining, visible,
                    if (btKick) BtKick.phoneConnected() else false, BtKick.since, BtKick.inCall(app), enabled, Cellular.coverage,
                ),
            )
        }
        this.step = step
        stepAt = now()
        restarts = plan.joinTries
        if (step.action != WifiPlan.Action.NONE) DebugLog.log("WIFI", "action ${step.action}: ${step.why}")
        DebugLog.change("WIFI", "plan", step.why.substringBefore(" — ").substringBefore(" in "))
        lastAction = if (visible) "${best() ?: "hotspot"} visible — ${step.why}" else "Down ${GpsDoctor.duration(down)} — ${step.why}"
        when (step.action) {
            WifiPlan.Action.NONE -> Unit
            WifiPlan.Action.JOIN, WifiPlan.Action.RESTART_AND_JOIN -> {
                val t = best() ?: return
                if (!root) {
                    lastAction = "$t visible — waiting for Android to join (no root to force it)"
                    return
                }
                if (step.action == WifiPlan.Action.RESTART_AND_JOIN) {
                    changed()
                    ourToggleAt = now(); Root.run("svc wifi disable", "sleep 2", "svc wifi enable", "sleep 4")
                }
                // One root call (the separate status call added ~1–2 s, making the race below worse). The join itself
                // does nothing when Android is already joining / connected ("skip android-busy …").
                val r = rootWifi("enable", t)
                DebugLog.log("WIFI", "join $t → ${r ?: "root refused"}")
                joinStatus = r?.takeIf { it.startsWith("ok") }?.split(' ')?.drop(2)?.joinToString(" ")?.takeIf { it.isNotBlank() }
                if (joinStatus?.contains("DISABLED") == true) lastAction += " (Android had blocked it: $joinStatus — cleared)"
                if (r?.startsWith("ok") != true) lastAction += " — ${r ?: "root refused"}"
                lastRestartAt = now()
            }
            WifiPlan.Action.BT_KICK -> {
                // Owner 2026-12-18: the Bluetooth kick is harmless (it only makes the iPhone's automation switch the
                // hotspot on) — automatic, no question card. Cutting a working Wi-Fi still asks ([WifiAsk]).
                // Last check right before acting: never kick while Wi-Fi is up or one of ours is in range.
                if (connected || now() - oursSeenAt < VISIBLE_MS) lastAction += " → skipped (Wi-Fi back)"
                else {
                    kickedAt = now()
                    if (force) synchronized(plan) { plan.kickedByHand(now()) } // the automatic one waits its gap from here
                    changed()
                    lastAction += " → " + BtKick.kick()
                }
            }
        }
        changed()
    }

    /** Which of ours to join: the one we were last on if it's there, else the strongest visible. */
    private fun best(): String? {
        val v = oursVisible
        return target?.takeIf { it in v } ?: v.maxByOrNull { it.value }?.key
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun readScan() {
        val wm = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        // Fresh results only (ScanResult.timestamp is µs since boot): cached ones from minutes ago don't count.
        val results = runCatching { wm.scanResults }.getOrNull().orEmpty().filter { now() - it.timestamp / 1000 < 15_000 }
        // Any of ours (scan results only arrive with location on — Android 10).
        val mine = results.filter { it.SSID in ours }
            .groupBy { it.SSID }.mapValues { (_, l) -> l.maxOf { it.level } }
        val newest = results.filter { it.SSID in ours }.maxOfOrNull { it.timestamp / 1000 } ?: 0L
        oursVisible = mine
        results.filter { it.SSID in ours }.groupBy { it.SSID }.forEach { (name, l) ->
            val r = l.maxByOrNull { it.level }!!
            nearby[name] = Seen(name, r.level, r.frequency, r.timestamp / 1000)
        }
        val appeared = newest > oursSeenAt
        if (appeared) oursSeenAt = newest
        if (!connected && enabled) {
            // One of ours is there: join now, not at the next look. Nothing yet: the next scan at once.
            if (appeared) { worker.removeCallbacks(tick); worker.post(tick) }
            else if (now() - lastDownScan > 900 && now() - lastRestartAt > JOIN_QUIET_MS) {
                lastDownScan = now()
                @Suppress("DEPRECATION") runCatching { wm.startScan() }
            }
        }
        val t = target ?: return
        val hit = results.filter { it.SSID == t }.maxByOrNull { it.level } ?: return
        // ScanResult.timestamp is µs since boot.
        val seen = hit.timestamp / 1000
        if (seen > targetSeenAt) {
            targetSeenAt = seen
            targetSeenRssi = hit.level
            changed()
        }
    }

    private fun notifyLost() {
        if (notified || downSince == 0L || now() - downSince < 30_000 || now() - oursSeenAt < 15_000 || !enabled) return
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Wi-Fi lost", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(app, 3, Intent(app, WifiDoctorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_dock)
            .setContentTitle("Wi-Fi lost — none of your networks visible")
            .setContentText(if (BtKick.phoneConnected() == true) "Kicking Bluetooth to switch the iPhone hotspot on. Or open Personal Hotspot." else "Open Personal Hotspot on the iPhone. Car home reconnects by itself.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFY_ID, n) }
        notified = true
    }

    /** [RootWifi] as root: our own APK's code through app_process. */
    private fun rootWifi(op: String, ssid: String): String? {
        val hex = ssid.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
        val apk = app.applicationInfo.sourceDir
        return Root.output("CLASSPATH=$apk app_process /system/bin ${RootWifi::class.java.name} $op $hex")
            ?.lines()?.lastOrNull { it.isNotBlank() }?.trim()
    }

    // --- Measurements -----------------------------------------------------------

    /** How round trips are measured: "ping", or "tcp" when this unit doesn't let apps ping. */
    @Volatile var rttMethod = "ping"
        private set

    /**
     * Round trip to the hotspot in ms, null = no answer. `ping` exits 1 for "no reply" but 2 (or says
     * "not permitted") when apps may not ping at all — then every ping looked lost and the link "bad".
     * Fallback: a TCP probe ([java.net.InetAddress.isReachable]); a refused port still answers.
     */
    private fun ping(host: String, waitSec: Int = 2): Int? {
        if (rttMethod == "ping") {
            val r = runCatching {
                val iface = gatewayIface
                val cmd = if (iface != null) listOf("ping6", "-c", "1", "-W", "$waitSec", "$host%$iface") else listOf("ping", "-c", "1", "-W", "$waitSec", host)
                val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
                // Hard limit: a ping that hangs is killed and counted as one lost answer, never as a long silence.
                if (!p.waitFor(waitSec + 2L, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); return null }
                p.exitValue() to p.inputStream.bufferedReader().readText()
            }
            val (code, out) = r.getOrNull() ?: (-1 to (r.exceptionOrNull()?.message ?: ""))
            if (code == 0) return Regex("time=([\\d.]+)").find(out)?.groupValues?.get(1)?.toFloatOrNull()?.toInt() ?: 0
            if (code == 1 && !out.contains("permi", ignoreCase = true)) return null // a real "no reply"
            rttMethod = "tcp"
            DebugLog.log("WIFI", "ping not usable here (exit $code: ${out.trim().take(120)}) — measuring with a TCP probe instead")
        }
        return runCatching {
            val start = System.nanoTime()
            val ok = java.net.InetAddress.getByName(host).isReachable(waitSec * 1000)
            if (ok) ((System.nanoTime() - start) / 1_000_000).toInt() else null
        }.getOrNull()
    }

    // --- History ----------------------------------------------------------------

    class Event(val at: Long, val title: String, val why: String, val fault: Fault, val downMs: Long?, val after: String?)

    private fun record(title: String, why: String, fault: Fault, downMs: Long?, after: String? = null) {
        val list = load()
        list.put(JSONObject().put("at", System.currentTimeMillis()).put("title", title).put("why", why)
            .put("fault", fault.name).put("downMs", downMs ?: -1L).apply { if (after != null) put("after", after) })
        while (list.length() > KEEP) list.remove(0)
        sp().edit().putString("wifiEvents", list.toString()).apply()
        changed()
    }

    /** "back by itself after 40 s" on the newest drop. */
    private fun amendLast(after: String) {
        val list = load()
        val last = (list.length() - 1 downTo 0).map { list.getJSONObject(it) }.firstOrNull { it.optString("title").startsWith("Lost") } ?: return
        if (last.has("after")) return
        last.put("after", after)
        sp().edit().putString("wifiEvents", list.toString()).apply()
    }

    private fun load(): JSONArray = runCatching { JSONArray(sp().getString("wifiEvents", "[]")) }.getOrDefault(JSONArray())

    fun events(): List<Event> {
        if (!::app.isInitialized) return emptyList()
        val list = load()
        return (list.length() - 1 downTo 0).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            Event(o.optLong("at"), o.optString("title"), o.optString("why"),
                runCatching { Fault.valueOf(o.optString("fault")) }.getOrDefault(Fault.UNKNOWN),
                o.optLong("downMs", -1).takeIf { it >= 0 }, o.optString("after").takeIf { it.isNotEmpty() })
        }
    }

    fun clear() = sp().edit().remove("wifiEvents").apply().also { changed() }

    /** One sentence for the headline and the map chip. */
    fun status(): String = when {
        !enabled -> "Wi-Fi is switched off."
        !connected -> "Wi-Fi lost ${GpsDoctor.duration(now() - downSince)} ago — " +
            (best()?.takeIf { now() - oursSeenAt < VISIBLE_MS }?.let { "$it is visible (${oursVisible[it]} dBm)." } ?: "none of your networks visible.")
        internet == false && gatewayPingMs != null -> "Connected, but no internet behind the hotspot — iPhone has no mobile data (tunnel?)."
        internet == false -> "Connected, but the hotspot doesn't answer."
        internet == null -> "Connected to ${ssid ?: "Wi-Fi"}, checking internet…"
        else -> "Connected to ${ssid ?: "Wi-Fi"} — internet works."
    }
}
