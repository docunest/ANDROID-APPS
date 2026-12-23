package com.docunest.dock.home

import com.docunest.dock.home.Sound.Kind
import org.junit.Assert.*
import org.junit.Test

class SoundTest {
    /** Lines from the car's own report (2026-12-23): the radio, then Waze's voice. */
    @Test fun findsMediaSoundsAndLeavesWazeAlone() {
        val report = """
    Type     Id Active Client Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT  G db  L dB  R dB  VS dB   Server FrmCnt  FrmRdy F Underruns  Flushed   Latency
             82    yes   3018      25      49 A  0x000 00000001 00000003  44100  3   1  2     0     0     0     0  0086EB42  22932   19404 A         0        0  510.29 t
             95     no   4726      17      62 S  0x601 00000001 00000003  44100  3   c  2   -10   -10   -10     0  00011940  14144       0 f      5760        0  128.57 k
    F  2     97     no   5001     641      70 S  0x400 00000001 00000003  48000  3   1  3     0     0     0     0  00011940  14144       0 f      5760        0  128.57 k
  0 Effect Chains"""
        assertEquals(mapOf(25 to true, 641 to false), Sound.sessions(report))
    }

    @Test fun curves() {
        assertEquals(listOf(0, 0, 0, 0, 0), Sound.curve(Kind.MUSIC, "flat", 0, 0))
        assertEquals(listOf(6, 3, 0, -2, -4), Sound.curve(Kind.MUSIC, "flat", 6, -4))
        assertEquals(Sound.curve(Kind.MUSIC, "flat", 0, 0), Sound.curve(Kind.MUSIC, "gone", 0, 0))
        // Movies play at full level: never more than +3, whatever the buttons say.
        for (p in Sound.MOVIE) for (b in -6..6 step 2) for (t in -6..6 step 2) assertTrue(Sound.curve(Kind.MOVIE, p.id, b, t).max() <= 3)
    }

    @Test fun fitsAnyBands() {
        val c = listOf(4, 1, -2, 2, 3)
        assertEquals(4.0, Sound.at(c, 31), 0.01); assertEquals(1.0, Sound.at(c, 230), 0.01); assertEquals(3.0, Sound.at(c, 16000), 0.01)
        assertTrue(Sound.at(c, 1800) in -2.0..2.0)
    }
}
