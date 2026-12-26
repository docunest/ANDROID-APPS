package com.docunest.camper

import com.docunest.camper.security.BarkDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BarkDetectorTest {
    private val hop = 16L
    private val quiet = -70.0

    /** Feeds [ms] of sound at [db] starting at [t]; returns the first alarm and the time after. */
    private fun play(d: BarkDetector, t: Long, ms: Long, db: Double): Pair<BarkDetector.Alarm?, Long> {
        var now = t; var alarm: BarkDetector.Alarm? = null
        while (now < t + ms) { now += hop; alarm = alarm ?: d.feed(now, hop, db, quiet) }
        return alarm to now
    }

    @Test fun singleStepsNeverAlarm() {
        val d = BarkDetector()
        var t = 0L
        repeat(120) { // a minute of brisk walking: a loud 0.2 s step every half second
            val (a1, t1) = play(d, t, 200, -35.0); assertNull(a1)
            val (a2, t2) = play(d, t1, 300, quiet); assertNull(a2); t = t2
        }
    }

    @Test fun barkingAlarmsOnce() {
        val d = BarkDetector()
        var t = 0L; var alarms = 0
        repeat(20) { // 0.5 s barks with 0.5 s gaps
            val (a, t1) = play(d, t, 500, -30.0); if (a != null) { alarms++; assertEquals(-30.0, a.peakDb, 0.01) }
            t = play(d, t1, 500, quiet).second
        }
        assertEquals("cooldown: one alarm for one barking spell", 1, alarms)
    }

    @Test fun shortBarksStillCount() {
        val d = BarkDetector()
        var t = 0L; var alarm: BarkDetector.Alarm? = null
        repeat(8) { // 0.3 s barks every 0.8 s
            alarm = alarm ?: play(d, t, 300, -30.0).first.also { t += 300 }
            t = play(d, t, 500, quiet).second
        }
        assertNotNull(alarm)
    }

    @Test fun quietBarkingUnderTheMarginIsIgnored() {
        val d = BarkDetector(marginDb = 25.0)
        assertNull(play(d, 0, 10_000, quiet + 20).first)
    }

    @Test fun alarmsAgainAfterCooldown() {
        val d = BarkDetector(cooldownSec = 60.0)
        val (a1, t1) = play(d, 0, 3000, -30.0); assertNotNull(a1)
        val (a2, t2) = play(d, t1, 3000, -30.0); assertNull(a2)
        val t3 = play(d, t2, 60_000, quiet).second
        assertNotNull(play(d, t3, 3000, -30.0).first)
    }

    @Test fun deadSilentRoomNeedsAbsoluteLevel() {
        val d = BarkDetector()
        var now = 0L; var a: BarkDetector.Alarm? = null
        while (now < 5000) { now += hop; a = a ?: d.feed(now, hop, -70.0, -100.0) } // 30 dB over a -100 floor, but quiet
        assertNull(a)
    }
}
