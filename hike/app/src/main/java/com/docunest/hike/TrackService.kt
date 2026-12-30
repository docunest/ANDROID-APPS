package com.docunest.hike

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import org.json.JSONObject
import kotlin.math.sqrt

/** Records the walk with the screen on or off, collects finds on the way, and runs [Sync]. */
class TrackService : Service(), LocationListener {
    companion object {
        @Volatile var fix: Fix? = null
        @Volatile var sats = 0
        @Volatile var live: TrackService? = null
        fun prefs(ctx: Context) = ctx.getSharedPreferences("hike", 0)!!
        /** GPS sleeps: null = no, "auto" = the phone lies still, "asked" = the pause button. Walking ends both. */
        @Volatile var rest: String? = null
        fun send(ctx: Context, action: String) = runCatching { ctx.startForegroundService(Intent(ctx, TrackService::class.java).setAction(action)) }.onFailure { Log.e("hike", action, it) }
        fun recording(ctx: Context) = prefs(ctx).getBoolean("recording", true)
        fun start(ctx: Context) = runCatching { ctx.startForegroundService(Intent(ctx, TrackService::class.java)) }.onFailure { Log.e("hike", "start", it) }
    }

    private lateinit var db: Db
    private var last: Fix? = null
    private var wake: PowerManager.WakeLock? = null
    private var sync: Sync? = null
    private var stars: List<Triple<String, Double, Double>> = emptyList()
    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) { sats = (0 until s.satelliteCount).count { s.getCn0DbHz(it) > 15 } }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        foreground()
        if (sync == null) {
            db = Db.get(this); last = db.lastPoint(); live = this
            stars = runCatching {
                val p = JSONObject(assets.open("hike/data/places.json").bufferedReader().use { it.readText() }).getJSONArray("pois")
                (0 until p.length()).map { p.getJSONObject(it) }.filter { it.has("s") }.map { Triple(it.getString("id"), it.getJSONArray("p").getDouble(0), it.getJSONArray("p").getDouble(1)) }
            }.onFailure { Log.e("hike", "stars", it) }.getOrDefault(emptyList())
            sync = Sync(applicationContext).also { it.start() }; fine(prefs(this).getBoolean("fine", false))
        }
        when (i?.action) {
            "pause" -> if (recording(this)) sleep("asked")
            "peek" -> if (rest != null) peek()
            "look" -> if (rest != "asked") awake("screen")   // the map was opened; a pause he asked for stays
            else -> awake("asked")
        }
        return START_STICKY
    }

    // ---- rest: GPS and processor sleep; the motion sensor (runs on its own chip) wakes them, an alarm looks as well
    private val ui = Handler(Looper.getMainLooper())
    private var still: RestFilter? = null
    private var peeking = false
    private val sm by lazy { getSystemService(SensorManager::class.java) }
    private val walk = object : TriggerEventListener() { override fun onTrigger(e: TriggerEvent?) { if (rest != null) awake("walking") } }
    private val shake = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val now = SystemClock.elapsedRealtime(); val (x, y, z) = e.values
            val moved = still?.feed(sqrt(x * x + y * y + z * z), now) ?: return
            if (peeking && moved) awake("moved")
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
    }
    private fun feel(on: Boolean) {
        sm.unregisterListener(shake)
        if (on) sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(shake, it, 200_000, if (peeking) 0 else 5_000_000) }
    }
    private fun alarm(on: Boolean) {
        val am = getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getForegroundService(this, 1, Intent(this, TrackService::class.java).setAction("peek"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (on) am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 600_000, pi) else am.cancel(pi)
    }
    private val peekOver = Runnable { if (peeking) { peeking = false; feel(false); hold(false) } }
    private fun peek() {
        hold(true); peeking = true; still = RestFilter(SystemClock.elapsedRealtime()); feel(true); alarm(true)
        ui.postDelayed(peekOver, 6000)
    }
    private fun sleep(why: String) {
        if (rest != null) { rest = why; return }
        rest = why; Log.i("hike", "rest: $why"); gps(false); feel(false); sats = 0; alarm(true)
        sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)?.let { sm.requestTriggerSensor(walk, it) }
        hold(false); foreground()
    }
    private fun awake(why: String) {
        val was = rest; rest = null; peeking = false; ui.removeCallbacks(peekOver); alarm(false)
        sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)?.let { sm.cancelTriggerSensor(walk, it) }
        if (was != null) { Log.i("hike", "awake: $why"); foreground() }
        listen(was != null || why != "screen")
    }
    private fun hold(on: Boolean) {
        wake?.let { if (it.isHeld) it.release() }; wake = null
        if (on) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hike:track").apply { acquire() }
    }

    private fun foreground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("track", "Kelio įrašymas", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "track").setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentTitle("Žygis").setContentText(if (!recording(this)) "Žygis baigtas" else if (rest != null) "Pauzė: GPS miega" else "Įrašau kelią").setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) else startForeground(1, n)
    }

    private var listening = false
    /** Opening the map again must not restart a GPS that is already running: it would lose its search. */
    private fun listen(again: Boolean) {
        val may = recording(this) && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (may && listening && !again) return
        gps(false); feel(false); hold(may)
        if (!may) { sats = 0; return }
        gps(true)
    }
    // Every second, never slower and never asleep by itself: on the walk (2026-12-29) saving here cost accuracy, 60 m in the gorge.
    private fun ask() = runCatching { getSystemService(LocationManager::class.java).requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper()) }.onFailure { Log.e("hike", "gps", it) }
    private fun gps(on: Boolean) {
        val lm = getSystemService(LocationManager::class.java)
        lm.removeUpdates(this); lm.unregisterGnssStatusCallback(gnss); listening = on
        if (on) runCatching {
            lm.registerGnssStatusCallback(gnss, Handler(Looper.getMainLooper()))
            ask()
        }.onFailure { Log.e("hike", "gps", it) }
    }

    override fun onLocationChanged(l: Location) {
        val raw = Fix(l.time, l.longitude, l.latitude, if (l.hasAltitude()) l.altitude else null, l.accuracy.toDouble())
        val f = fine?.smooth(raw, if (l.hasSpeed()) l.speed else null) ?: raw
        fix = f; if (f.acc <= TrackFilter.MAX_ACC) still?.gotFix()
        runCatching { save(f, l) }.onFailure { Log.e("hike", "save", it) }   // a full phone must not crash the home screen
    }
    private var car = TrackFilter.Car()
    @Volatile private var fine: TrackFilter.Fine? = null
    /** The page turns it on in the campsite; kept, so it also holds with the page asleep or after a restart. */
    fun fine(on: Boolean) { if (on != (fine != null)) fine = if (on) TrackFilter.Fine() else null }
    private fun save(f: Fix, l: Location) {
        if (car.feed(f.t, if (l.hasSpeed()) l.speed else null, f.acc)) {   // they forgot to end the walk: the same stop as the button's
            Log.i("hike", "driving: the walk is over"); car = TrackFilter.Car()
            prefs(this).edit().putBoolean("recording", false).putLong("ended", System.currentTimeMillis()).apply(); awake("driving"); foreground(); return
        }
        if (fine?.keep(last, f) ?: TrackFilter.keep(last, f, if (l.hasSpeed()) l.speed else null)) { db.addPoint(f); last = f }
        if (f.acc <= 60) for ((id, lon, lat) in stars) if (f.metresTo(lon, lat) < 40 && db.addFind(id, id, f.t, null, null)) found()
    }
    @Deprecated("Android 8-9") override fun onStatusChanged(p: String?, s: Int, b: Bundle?) = Unit
    override fun onProviderEnabled(p: String) = Unit
    override fun onProviderDisabled(p: String) = Unit

    private fun found() {
        runCatching { getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 150, 100, 150, 100, 400), -1)) }
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90).let { t -> t.startTone(ToneGenerator.TONE_PROP_ACK, 400); Handler(Looper.getMainLooper()).postDelayed({ t.release() }, 800) } }
    }

    override fun onDestroy() {
        live = null; sync?.stop(); sync = null; rest = null; peeking = false
        ui.removeCallbacks(peekOver); alarm(false); feel(false); gps(false)
        sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)?.let { sm.cancelTriggerSensor(walk, it) }
        hold(false)
        super.onDestroy()
    }
}

class BootReceiver : android.content.BroadcastReceiver() {
    // Only when the hike is on (the camper app isn't back): opening the app turns it on, "back to camper" turns it off.
    override fun onReceive(ctx: Context, i: Intent) { if (TrackService.prefs(ctx).getBoolean("active", false)) TrackService.start(ctx) }
}
