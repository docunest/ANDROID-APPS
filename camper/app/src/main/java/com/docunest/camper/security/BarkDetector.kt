package com.docunest.camper.security

/**
 * Armed mode: tells sustained loud noise (a dog barking for a while) from single sounds (a step, a door, a car
 * passing). Fed every mic hop with the hop's level and the room's quiet level (both dBFS, from the dictaphone's Vad).
 *
 * A hop is "loud" when it is at least [marginDb] over the quiet level (and over [minDb], so a dead-silent room
 * doesn't alarm on a fridge). Only loud stretches of at least [minBurstMs] count: a footstep or a knock is shorter,
 * a bark is longer. An alarm needs [loudSec] seconds of such stretches within the last [windowSec] seconds; then
 * nothing for [cooldownSec].
 */
class BarkDetector(
    @Volatile var marginDb: Double = 20.0,
    @Volatile var loudSec: Double = 2.0,
    @Volatile var windowSec: Double = 10.0,
    @Volatile var cooldownSec: Double = 300.0,
    @Volatile var minDb: Double = -55.0,
    @Volatile var minBurstMs: Long = 250,
) {
    class Alarm(val tMs: Long, val loudSec: Double, val peakDb: Double, val floorDb: Double)

    private class Hop(val tMs: Long, val ms: Long, val db: Double)

    private val loud = ArrayDeque<Hop>()
    private var loudMs = 0L
    /** the loud stretch going on now, counted once it is long enough */
    private val burst = ArrayList<Hop>()
    private var burstMs = 0L
    private var lastAlarm = Long.MIN_VALUE / 2
    @Volatile var lastLoudSec = 0.0; private set

    @Synchronized fun reset() { loud.clear(); loudMs = 0; burst.clear(); burstMs = 0; lastLoudSec = 0.0 }

    /** One mic hop of [hopMs] ending at [tMs]. Returns an alarm when the filter fires. */
    @Synchronized fun feed(tMs: Long, hopMs: Long, levelDb: Double, floorDb: Double): Alarm? {
        val floor = if (floorDb.isNaN()) levelDb else floorDb
        if (levelDb >= maxOf(floor + marginDb, minDb)) {
            val h = Hop(tMs, hopMs, levelDb)
            if (burstMs >= minBurstMs) { loud.addLast(h); loudMs += hopMs } // stretch already counts
            else {
                burst += h; burstMs += hopMs
                if (burstMs >= minBurstMs) { burst.forEach { loud.addLast(it) }; loudMs += burstMs; burst.clear() }
            }
        } else { burst.clear(); burstMs = 0 }
        val from = tMs - (windowSec * 1000).toLong()
        while (loud.isNotEmpty() && loud.first().tMs <= from) loudMs -= loud.removeFirst().ms
        lastLoudSec = loudMs / 1000.0
        if (loudMs < loudSec * 1000 || tMs - lastAlarm < cooldownSec * 1000) return null
        lastAlarm = tMs
        val a = Alarm(tMs, lastLoudSec, loud.maxOf { it.db }, floor)
        reset()
        return a
    }
}
