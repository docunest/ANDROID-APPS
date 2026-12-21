package com.docunest.dock.home

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** GPS fixes for the trip (speed, km driven, path, 15-min average) while Car home is shown. */
class TripWatch(private val context: Context) : LocationListener {
    val trip = Trip()
    @Volatile var last: Location? = null
        private set
    private val file = File(context.filesDir, "trip.json")

    @SuppressLint("MissingPermission")
    fun start() {
        load()
        Drives.init(context, trip.path.toList())
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper()) }
            .onFailure { HomeLog.add("GPS", "no GPS updates: ${it.message}") }
        runCatching { (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))?.let { last = it } }
    }

    fun stop() {
        runCatching { (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(this) }
        save()
    }

    fun save() { saveNow() }

    override fun onLocationChanged(l: Location) {
        // Dock's parked position after a cold start is a mock fix: show it, never count it as driving.
        last = l
        if (l.isFromMockProvider) return
        // The averages compare with this unit's clock: a fix whose own time is off by more than a minute
        // (GPS time vs a clock not yet set) is stamped with the arrival time instead.
        val now = System.currentTimeMillis()
        val t = if (kotlin.math.abs(l.time - now) > 60_000L) now else l.time
        trip.add(Trip.Fix(t, l.latitude, l.longitude, if (l.hasSpeed()) l.speed else null, if (l.hasAccuracy()) l.accuracy else null))
        // Every drive, kept for good (the travel map's green history).
        if (!l.hasAccuracy() || l.accuracy <= Trip.MAX_ACC_M) Drives.record(t, l.latitude, l.longitude)
        // Saved every minute (not only when Car home closes): after an update or a crash the restored
        // path ends where the car really was.
        if (now - savedAt > 60_000L) { savedAt = now; saveNow() }
        if (now - loggedAt > 5 * 60_000L && trip.path.size > 1) {
            loggedAt = now
            HomeLog.add("TRIP", "speed %.0f · avg15 %.0f · avg %.0f km/h · driven %.1f km · %d points".format(java.util.Locale.US,
                trip.speedKmh, trip.avg15Kmh(now), trip.avgKmh(now), trip.drivenM / 1000, trip.path.size))
        }
    }
    private var savedAt = 0L
    private var loggedAt = 0L

    @Deprecated("old API") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}

    private fun saveNow() = runCatching {
        val arr = JSONArray()
        trip.path.forEach { arr.put(JSONArray().put(it.t).put(it.lat).put(it.lon)) }
        file.writeText(JSONObject().put("path", arr).toString())
    }

    private fun load() = runCatching {
        if (!file.exists() || trip.path.isNotEmpty()) return@runCatching
        val arr = JSONObject(file.readText()).getJSONArray("path")
        for (i in 0 until arr.length()) {
            val p = arr.getJSONArray(i)
            trip.add(Trip.Fix(p.getLong(0), p.getDouble(1), p.getDouble(2), null, null))
        }
    }
}

/** Every launchable app, for the Apps panel: name, package, icon as a small PNG data URL. */
object AppList {
    @Volatile private var cache: String? = null

    fun json(context: Context): String {
        cache?.let { return it }
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val arr = JSONArray()
        pm.queryIntentActivities(main, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
            .forEach { ri ->
                val o = JSONObject()
                    .put("pkg", ri.activityInfo.packageName)
                    .put("cls", ri.activityInfo.name)
                    .put("name", ri.loadLabel(pm).toString())
                    .put("nav", ri.activityInfo.packageName in Zone.NAV_APPS)
                runCatching { o.put("icon", iconUrl(ri.loadIcon(pm))) }
                arr.put(o)
            }
        return arr.toString().also { cache = it }
    }

    fun invalidate() { cache = null }

    private fun iconUrl(d: android.graphics.drawable.Drawable): String {
        val s = 96
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, s, s)
        d.draw(Canvas(b))
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
        return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
