package com.docunest.hike

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.MotionEvent
import android.view.PixelCopy
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Remote control of this app from a Claude session (MapPal's agent tool hike_remote): see the page, touch it, run code in it,
 * read the log, restart. Commands come with the normal sync, so it costs nothing when unused; after one it asks every 2 s until
 * 2 min have passed without any. Only this app, never the camera or the microphone.
 */
object Remote {
    private const val QUIET_MS = 120_000L
    private val ui = Handler(Looper.getMainLooper())
    private val queue = LinkedBlockingQueue<JSONObject>()
    private var running = false
    /** The map screen while it exists. */
    @Volatile var page: MainActivity? = null
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, (Boolean, String) -> Unit>()

    private class Out(val ok: Boolean, val text: String, val jpeg: ByteArray? = null)

    /** Commands that came with a sync. */
    @Synchronized fun take(ctx: Context, cmds: JSONArray?) {
        if (cmds == null || cmds.length() == 0) return
        for (i in 0 until cmds.length()) queue.add(cmds.getJSONObject(i))
        if (running) return
        running = true
        val app = ctx.applicationContext
        ui.post { Toast.makeText(app, "Claude tikrina programėlę", Toast.LENGTH_LONG).show() }   // whoever holds it knows why the screen moves
        Thread({ loop(app) }, "hike-remote").apply { isDaemon = true }.start()
    }
    @Synchronized private fun done(): Boolean { if (queue.isEmpty()) { running = false; return true }; return false }

    private fun loop(ctx: Context) {
        val up = ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hike:remote").apply { setReferenceCounted(false) }
        var last = SystemClock.elapsedRealtime()
        try {
            while (true) {
                up.acquire(180_000)
                val results = JSONArray(); var restart = false
                while (true) {
                    val c = queue.poll() ?: break
                    last = SystemClock.elapsedRealtime()
                    val a = c.optString("action"); Log.i("hike", "remote: $a")
                    val o = if (a == "restart") { if (CameraActivity.open) Out(false, "The camera is open: not now.") else { restart = true; Out(true, "Restarting.") } }
                        else runCatching { run(ctx, c.getString("id"), a, c.optJSONObject("args") ?: JSONObject()) }.getOrElse { Out(false, "$it") }
                    results.put(JSONObject().put("id", c.getString("id")).put("ok", o.ok).put("text", o.text).apply { o.jpeg?.let { put("jpeg", Base64.encodeToString(it, Base64.NO_WRAP)) } })
                }
                send(ctx, results)
                if (restart) { restart(ctx); return }
                if (queue.isEmpty() && SystemClock.elapsedRealtime() - last > QUIET_MS && done()) return
                Thread.sleep(2000)
            }
        } finally { up.release(); synchronized(this) { running = false } }
    }

    /** Hands over the answers and queues what comes next. An answer is worth three tries. */
    private fun send(ctx: Context, results: JSONArray) {
        val url = Cfg.url(ctx) ?: return; val body = JSONObject().put("results", results).toString().toByteArray()
        repeat(if (results.length() > 0) 3 else 1) {
            runCatching {
                val r = JSONObject(String(Net.request("$url/api/hike/remote", Cfg.token(ctx), body, timeout = 30_000))).optJSONArray("commands") ?: JSONArray()
                for (i in 0 until r.length()) queue.add(r.getJSONObject(i))
            }.onSuccess { return }.onFailure { Log.w("hike", "remote: $it"); Thread.sleep(3000) }
        }
    }

    private fun run(ctx: Context, id: String, action: String, a: JSONObject): Out = when (action) {
        "screenshot" -> shot()
        "tap" -> touch(listOf(a.getDouble("x") to a.getDouble("y")), 60)
        "swipe" -> (0..12).map { i -> val k = i / 12.0; a.getDouble("x") + (a.getDouble("x2") - a.getDouble("x")) * k to a.getDouble("y") + (a.getDouble("y2") - a.getDouble("y")) * k }.let { touch(it, 360) }
        "back" -> onPage { @Suppress("DEPRECATION") it.onBackPressed(); Out(true, "Done.") }
        "js" -> js(id, a.getString("code"))
        "logs" -> Out(true, logs(a.optInt("lines", 200)))
        "info" -> Out(true, info(ctx))
        "wake" -> wake(ctx)
        "reload" -> { val p = page; if (p == null) gone() else { ui.post { p.load() }; Out(true, "Loading the page again.") } }
        "sync" -> { Sync.soonAll(); Out(true, "Sending, and looking for updates.") }
        else -> Out(false, "This app version doesn't know \"$action\".")
    }

    private fun gone() = Out(false, "The map screen is not running. Try wake or restart.")
    private fun hidden() = Out(false, if (CameraActivity.open) "The camera is open: not touching it." else "The map isn't on the screen (screen off, locked or another screen open). Use wake first.")

    /** On the main thread, only while the map is really on the screen. */
    private fun onPage(f: (MainActivity) -> Out): Out {
        val p = page ?: return gone(); if (!p.shown) return hidden()
        var out: Out? = null; val l = CountDownLatch(1)
        ui.post { out = runCatching { f(p) }.getOrElse { Out(false, "$it") }; l.countDown() }
        return if (l.await(10, TimeUnit.SECONDS)) out!! else Out(false, "The app's main thread is stuck.")
    }

    private fun shot(): Out {
        val p = page ?: return gone(); if (!p.shown) return hidden()
        val v = p.window.decorView; if (v.width == 0) return hidden()
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); var code = -1; val l = CountDownLatch(1)
        PixelCopy.request(p.window, b, { code = it; l.countDown() }, ui)
        if (!l.await(10, TimeUnit.SECONDS)) return Out(false, "The screen could not be read in 10 s.")
        if (code != PixelCopy.SUCCESS) return Out(false, "The screen could not be read (PixelCopy $code).")
        val w = 720; val s = Bitmap.createScaledBitmap(b, w, b.height * w / b.width, true)
        return Out(true, "Screen ${v.width}×${v.height}.", ByteArrayOutputStream().also { s.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray())
    }

    private fun touch(points: List<Pair<Double, Double>>, ms: Long): Out {
        val t0 = SystemClock.uptimeMillis(); var fail: Out? = null
        fun at(i: Int, what: Int) {
            val o = onPage { p ->
                val v = p.window.decorView; val (x, y) = points[i]
                val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), what, (x * (v.width - 1)).toFloat(), (y * (v.height - 1)).toFloat(), 0)
                p.dispatchTouchEvent(e); e.recycle(); Out(true, "")
            }
            if (!o.ok) fail = fail ?: o
        }
        at(0, MotionEvent.ACTION_DOWN); fail?.let { return it }
        for (i in 1 until points.size) { Thread.sleep(ms / points.size); at(i, MotionEvent.ACTION_MOVE) }
        if (points.size == 1) Thread.sleep(ms)
        at(points.size - 1, MotionEvent.ACTION_UP)
        return fail ?: Out(true, "Done.")
    }

    /** Runs in the page, also with the screen off; a promise is waited for. The page answers through [answer]. */
    private fun js(id: String, code: String): Out {
        val p = page ?: return gone(); var out: Out? = null; val l = CountDownLatch(1)
        waiting[id] = { ok, text -> out = Out(ok, text); l.countDown() }
        try {
            ui.post { p.runJs(script(JSONObject.quote(id), JSONObject.quote(code))) }
            return if (l.await(20, TimeUnit.SECONDS)) out!! else Out(false, "No answer from the page in 20 s: it isn't loaded, is stuck, or sleeps with the screen off (wake).")
        } finally { waiting.remove(id) }
    }
    fun script(id: String, code: String) = "(async()=>{let ok=true,r;try{r=await (0,eval)($code);r=typeof r==='string'?r:(JSON.stringify(r)??String(r))}catch(e){ok=false;r=String(e&&e.stack||e)}HikeNative.remoteAnswer($id,ok,r.slice(0,100000))})()"
    fun answer(id: String, ok: Boolean, text: String) { waiting[id]?.invoke(ok, text) }

    private fun logs(n: Int): String {
        val p = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "$n").redirectErrorStream(true).start()   // Android gives an app only its own lines
        return p.inputStream.bufferedReader().use { it.readText() }.takeLast(95_000)
    }

    private fun info(ctx: Context): String {
        val bm = ctx.getSystemService(BatteryManager::class.java); val pm = ctx.getSystemService(PowerManager::class.java)
        val st = ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)); val rt = Runtime.getRuntime(); val db = Db.get(ctx)
        val may = listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_BACKGROUND_LOCATION", "android.permission.CAMERA", "android.permission.RECORD_AUDIO", "com.docunest.camper.permission.PAUSE")
        val f = TrackService.fix
        return JSONObject().put("app", BuildConfig.VERSION_NAME).put("page", WebFiles.version).put("pageDownloaded", WebFiles.downloaded).put("newPage", WebFiles.waiting(ctx)).put("updater", Updater.status)
            .put("android", Build.VERSION.RELEASE).put("model", Build.MODEL)
            .put("screen", pm.isInteractive).put("locked", ctx.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked).put("mapShown", page?.shown == true).put("cameraOpen", CameraActivity.open)
            .put("battery", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)).put("chargeMicroAmps", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
            .put("plugged", st?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)).put("batteryStatus", st?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)).put("batteryTemp", (st?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0).put("batteryMilliVolts", st?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0))
            .put("recording", TrackService.recording(ctx)).put("rest", TrackService.rest ?: "no").put("sats", TrackService.sats).put("fixAgeS", f?.let { (System.currentTimeMillis() - it.t) / 1000 } ?: JSONObject.NULL).put("fixAccM", f?.acc ?: JSONObject.NULL)
            .put("unsent", db.count("point WHERE sent=0") + db.count("photo WHERE sent=0") + db.count("find WHERE sent=0")).put("lastSync", Sync.lastOk)
            .put("freeMB", StatFs(ctx.filesDir.path).availableBytes / 1_000_000).put("heapMB", (rt.totalMemory() - rt.freeMemory()) / 1_000_000).put("webView", android.webkit.WebView.getCurrentWebViewPackage()?.versionName)
            .put("missingPermissions", JSONArray(may.filter { ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED })).toString(1)
    }

    /** Screen on for a minute with the map over the lock screen, then everything as before. */
    @Suppress("DEPRECATION") private fun wake(ctx: Context): Out {
        if (CameraActivity.open) return hidden()
        ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "hike:show").acquire(60_000)
        ui.post {
            page?.let { p -> if (Build.VERSION.SDK_INT >= 27) { p.setShowWhenLocked(true); ui.postDelayed({ p.setShowWhenLocked(false) }, 60_000) } }
            if (page?.shown != true) runCatching { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        repeat(16) { Thread.sleep(500); if (page?.shown == true) { Thread.sleep(1000); return Out(true, "The map is on the screen for a minute.") } }
        return Out(false, "The screen was switched on, but the map didn't come up.")
    }

    private fun restart(ctx: Context) {
        Log.i("hike", "remote: restarting"); up(ctx)
        android.os.Process.killProcess(android.os.Process.myPid())
    }
    /** Android starts the app again in a second: the service by this alarm, the map because it is the home screen. */
    private fun up(ctx: Context) {
        val pi = android.app.PendingIntent.getForegroundService(ctx, 2, Intent(ctx, TrackService::class.java).setAction("look"), android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        ctx.getSystemService(android.app.AlarmManager::class.java).setExactAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1000, pi)
    }
}
