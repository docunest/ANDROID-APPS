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
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper()) }
            .onFailure { HomeLog.add("GPS", "no GPS updates: ${it.message}") }
        runCatching { (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))?.let { last = it } }
    }

    fun stop() {
        runCatching { (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(this) }
        save()
    }

    override fun onLocationChanged(l: Location) {
        // Dock's parked position after a cold start is a mock fix: show it, never count it as driving.
        last = l
        if (l.isFromMockProvider) return
        trip.add(Trip.Fix(l.time, l.latitude, l.longitude, if (l.hasSpeed()) l.speed else null, if (l.hasAccuracy()) l.accuracy else null))
    }

    @Deprecated("old API") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}

    private fun save() = runCatching {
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

/** Weather where the car is (Open-Meteo: free, no key), next 3 h. Destination weather needs the route (later). */
object Weather {
    @Volatile var pill: WeatherRule.Pill? = null
        private set
    @Volatile var fetchedAt = 0L
        private set
    @Volatile private var busy = false

    fun refreshIfDue(lat: Double, lon: Double) {
        if (busy || System.currentTimeMillis() - fetchedAt < 15 * 60_000L) return
        busy = true
        Thread {
            try {
                // Rounded to ~1 km: the forecast doesn't need more, and less leaves the car.
                val url = "https://api.open-meteo.com/v1/forecast?latitude=${"%.2f".format(java.util.Locale.US, lat)}&longitude=${"%.2f".format(java.util.Locale.US, lon)}" +
                    "&hourly=temperature_2m,precipitation_probability,weather_code&forecast_hours=4&timezone=auto"
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                val text = try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
                val h = JSONObject(text).getJSONObject("hourly")
                val times = h.getJSONArray("time")
                val temp = h.getJSONArray("temperature_2m")
                val rain = h.optJSONArray("precipitation_probability")
                val code = h.optJSONArray("weather_code")
                val hours = (0 until times.length()).map {
                    WeatherRule.Hour(times.getString(it).substringAfter('T'), temp.getDouble(it), rain?.optInt(it, 0) ?: 0, code?.optInt(it, 0) ?: 0)
                }
                pill = WeatherRule.pill(hours)
                fetchedAt = System.currentTimeMillis()
            } catch (e: Exception) {
                HomeLog.add("WX", "weather failed: ${e.javaClass.simpleName}")
                fetchedAt = System.currentTimeMillis() - 12 * 60_000L // retry in 3 min
            } finally {
                busy = false
            }
        }.start()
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
