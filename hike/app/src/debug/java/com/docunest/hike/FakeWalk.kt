package com.docunest.hike

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.Random

/**
 * Debug builds only: walks the planned route in about a minute with GPS-like wobble, through the same code as real fixes.
 * adb shell am broadcast -n com.docunest.hike/.FakeWalk [--ei from 0 --ei to 800 --ei ms 60]
 */
class FakeWalk : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val p = JSONObject(ctx.assets.open("hike/data/route.json").bufferedReader().use { it.readText() }).getJSONArray("pts")
        val from = i.getIntExtra("from", 0); val to = minOf(p.length(), i.getIntExtra("to", p.length())); val h = Handler(Looper.getMainLooper()); val r = Random(1)
        val t0 = System.currentTimeMillis() - (to - from) * 11_000L
        for (n in from until to) h.postDelayed({
            val a = p.getJSONArray(n)
            TrackService.live?.onLocationChanged(Location("gps").apply { longitude = a.getDouble(0) + r.nextGaussian() * 3e-5; latitude = a.getDouble(1) + r.nextGaussian() * 2.5e-5; altitude = a.getDouble(2) + 40; accuracy = 8f; speed = 1.2f; time = t0 + (n - from) * 11_000L })
        }, (n - from) * i.getIntExtra("ms", 60).toLong())
    }
}
