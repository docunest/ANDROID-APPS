package com.docunest.dock.home.core

import android.annotation.SuppressLint
import android.content.Context
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock

/**
 * Gives every app a position through Android's mock providers. One place for both users: [ParkedPosition] (cold start in a garage)
 * and [PositionBackup] (GPS lost on the way); never both at once. While it's on, Android pauses the real GPS chip.
 */
object MockGps {
    private fun providers(): List<String> = listOfNotNull(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER,
        if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null,
    )

    private fun lm(c: Context) = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    /** Null = on; else why not (a SecurityException: the mock-location permission is missing, see [grant]). */
    fun on(c: Context): Throwable? = runCatching { providers().forEach { add(lm(c), it) } }.exceptionOrNull()

    /** With root; not on the main thread. */
    fun grant(c: Context) = Root.run("appops set ${c.packageName} android:mock_location allow")

    @Suppress("DEPRECATION") // the ProviderProperties version is Android 12+ only
    @SuppressLint("WrongConstant")
    private fun add(lm: LocationManager, p: String) {
        runCatching { lm.removeTestProvider(p) }
        lm.addTestProvider(p, false, p == LocationManager.GPS_PROVIDER, false, false, true, true, true, Criteria.POWER_LOW, Criteria.ACCURACY_FINE)
        lm.setTestProviderEnabled(p, true)
    }

    /** Null = the GPS position was taken; else why not. */
    fun push(c: Context, lat: Double, lng: Double, acc: Float, alt: Double?, bearing: Float?, speedMs: Float): Throwable? {
        val lm = lm(c)
        var bad: Throwable? = null
        for (p in providers()) runCatching {
            lm.setTestProviderLocation(p, Location(p).apply {
                latitude = lat
                longitude = lng
                accuracy = acc
                alt?.let { altitude = it }
                bearing?.let { this.bearing = it }
                speed = speedMs
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            })
        }.onFailure { if (p == LocationManager.GPS_PROVIDER) bad = it }
        return bad
    }

    fun off(c: Context) {
        val lm = lm(c)
        for (p in providers()) runCatching { lm.removeTestProvider(p) }
    }
}
