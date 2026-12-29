package com.docunest.hike

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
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
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import org.json.JSONObject

/** Records the walk with the screen on or off, collects finds on the way, and runs [Sync]. */
class TrackService : Service(), LocationListener {
    companion object {
        @Volatile var fix: Fix? = null
        @Volatile var sats = 0
        @Volatile var live: TrackService? = null
        fun prefs(ctx: Context) = ctx.getSharedPreferences("hike", 0)!!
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
            sync = Sync(applicationContext).also { it.start() }
        }
        listen()
        return START_STICKY
    }

    private fun foreground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("track", "Kelio įrašymas", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "track").setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentTitle("Žygis").setContentText("Įrašau kelią").setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) else startForeground(1, n)
    }

    private fun listen() {
        val lm = getSystemService(LocationManager::class.java)
        lm.removeUpdates(this); lm.unregisterGnssStatusCallback(gnss); wake?.let { if (it.isHeld) it.release() }; wake = null
        if (!recording(this) || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) { sats = 0; return }
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hike:track").apply { acquire() }
        runCatching {
            lm.registerGnssStatusCallback(gnss, Handler(Looper.getMainLooper()))
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 0f, this, Looper.getMainLooper())
        }.onFailure { Log.e("hike", "gps", it) }
    }

    override fun onLocationChanged(l: Location) {
        val f = Fix(l.time, l.longitude, l.latitude, if (l.hasAltitude()) l.altitude else null, l.accuracy.toDouble())
        fix = f
        runCatching { save(f, l) }.onFailure { Log.e("hike", "save", it) }   // a full phone must not crash the home screen
    }
    private fun save(f: Fix, l: Location) {
        if (TrackFilter.keep(last, f, if (l.hasSpeed()) l.speed else null)) { db.addPoint(f); last = f }
        if (f.acc <= TrackFilter.MAX_ACC) for ((id, lon, lat) in stars) if (f.metresTo(lon, lat) < 40 && db.addFind(id, id, f.t, null, null)) found()
    }
    @Deprecated("Android 8-9") override fun onStatusChanged(p: String?, s: Int, b: Bundle?) = Unit
    override fun onProviderEnabled(p: String) = Unit
    override fun onProviderDisabled(p: String) = Unit

    private fun found() {
        runCatching { getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 150, 100, 150, 100, 400), -1)) }
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90).let { t -> t.startTone(ToneGenerator.TONE_PROP_ACK, 400); Handler(Looper.getMainLooper()).postDelayed({ t.release() }, 800) } }
    }

    override fun onDestroy() {
        live = null; sync?.stop(); sync = null
        getSystemService(LocationManager::class.java).let { it.removeUpdates(this); it.unregisterGnssStatusCallback(gnss) }
        wake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}

class BootReceiver : android.content.BroadcastReceiver() {
    // Only when the hike is on (the camper app isn't back): opening the app turns it on, "back to camper" turns it off.
    override fun onReceive(ctx: Context, i: Intent) { if (TrackService.prefs(ctx).getBoolean("active", false)) TrackService.start(ctx) }
}
