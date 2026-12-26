package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock

/**
 * Waze auto start (owner, 2026-12-26), a switch on the Tests page. A drive starts at once, without the "New place from phone"
 * card, in two cases:
 *  A. At power-on: the newest place sent to the car in the last 12 h that the unit hasn't shown yet.
 *  B. While driving with no route in Waze: a place sent during the drive.
 * Car home gives it to Waze, and [com.docunest.dock.home.Embed.startDrive] presses Waze's start buttons.
 */
object AutoDrive {
    const val BOOT_MS = 4 * 60_000L        // "at power-on": the first 4 minutes
    const val PENDING_MS = 12 * 3_600_000L // sent within 12 h
    const val DRIVING_KMH = 10f
    const val SENT_NOW_MS = 10 * 60_000L   // "sent during the drive"

    /** Pure: tested. Which of [fresh] to drive to now, and why; null = show the card as before. */
    fun pick(fresh: List<Item>, isPlace: (Item) -> Boolean, now: Long, upMs: Long, speedKmh: Float?, guiding: Boolean): Pair<Item, String>? {
        val p = fresh.filter { it.isNew && isPlace(it) && (it.hasPoint || !it.address.isNullOrBlank() || it.title.isNotBlank()) }.maxByOrNull { it.createdAt } ?: return null
        val age = now - p.createdAt
        if (upMs < BOOT_MS && age in 0..PENDING_MS) return p to "at power-on: sent ${age / 60_000} min ago, not seen on the unit yet"
        if ((speedKmh ?: 0f) >= DRIVING_KMH && !guiding && age in 0..SENT_NOW_MS) return p to "sent while driving (${speedKmh!!.toInt()} km/h) with no route in Waze"
        return null
    }

    /** [fresh] from Sync: the place to start (on a worker thread, once Waze is ready at power-on), or null. */
    fun maybe(c: Context, fresh: List<Item>, isPlace: (Item) -> Boolean, start: (Item) -> Unit): Item? {
        if (!Switches.on("waze.autostart")) return null
        val l = Locator.last
        val speed = l?.takeIf { System.currentTimeMillis() - it.time < 15_000 }?.speed?.times(3.6f)
        val up = SystemClock.elapsedRealtime()
        val (item, why) = pick(fresh, isPlace, System.currentTimeMillis(), up, speed, WazeRoute.guiding()) ?: return null
        DebugLog.log("NAV", "Waze auto start: ${item.title.take(80)} ($why)")
        Thread({
            // At power-on Waze isn't up yet: wait for its map (at most until 2 min after power-on), or the link is lost.
            while (up < BOOT_MS && !CoreTrace.isReady("Waze's map") && SystemClock.elapsedRealtime() < 120_000) Thread.sleep(500)
            android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { start(item) }.onFailure { DebugLog.log("NAV", "Waze auto start failed: ${it.message}") } }
        }, "auto-drive").start()
        return item
    }
}
