package com.docunest.camper

import com.docunest.camper.dictaphone.Enhancer
import com.docunest.camper.dictaphone.Planner
import com.docunest.camper.dictaphone.Span
import com.docunest.camper.dictaphone.clipsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.floor
import kotlin.random.Random

/** Room dictaphone: voice detection, cleanup and the keep-around-speech rule, on synthetic room audio. */
class DictaphoneTest {
    private val rate = 16000
    private val hop = Enhancer.HOP
    private val rnd = Random(7)

    private fun db2a(db: Double) = Math.pow(10.0, db / 20)

    /** Voice-like: 110–160 Hz pitch with formant-weighted harmonics, syllables ~4 per second, short pauses. */
    private fun voice(t: Double, level: Double): Double {
        val syll = (t * 4.2) % 1.0
        if (syll > 0.62 || (t % 3.0) > 2.4) return 0.0                 // gaps between syllables and phrases
        val env = sin(PI * syll / 0.62)
        val f0 = 125 + 25 * sin(2 * PI * 0.7 * floor(t * 4.2) / 4.2)   // pitch changes per syllable
        var s = 0.0
        for (h in 1..25) {
            val f = f0 * h
            if (f > 3800) break
            val formant = 1.0 / (1 + ((f - 600) / 250).let { it * it }) + 0.6 / (1 + ((f - 1700) / 350).let { it * it }) + 0.3 / (1 + ((f - 2600) / 400).let { it * it })
            s += formant * sin(2 * PI * f * t + h)
        }
        return level * env * s / 2.5
    }

    private fun noise(level: Double) = level * (rnd.nextDouble() * 2 - 1) * sqrt(3.0)

    /** Runs [seconds] of audio through the enhancer; returns per-hop speech flags and output samples. */
    private fun run(seconds: Double, enh: Enhancer = Enhancer(rate), gen: (Double) -> Double): Pair<BooleanArray, DoubleArray> {
        val hops = (seconds * rate / hop).toInt()
        val flags = BooleanArray(hops)
        val all = DoubleArray(hops * hop)
        val inp = ShortArray(hop); val out = ShortArray(hop)
        for (k in 0 until hops) {
            for (i in 0 until hop) inp[i] = (gen((k * hop + i).toDouble() / rate).coerceIn(-1.0, 1.0) * 32767).toInt().toShort()
            flags[k] = enh.process(inp, out)
            for (i in 0 until hop) all[k * hop + i] = out[i] / 32768.0
        }
        return flags to all
    }

    private fun share(flags: BooleanArray, fromSec: Double, toSec: Double): Double {
        val a = (fromSec * rate / hop).toInt(); val b = (toSec * rate / hop).toInt()
        return (a until b).count { flags[it] }.toDouble() / (b - a)
    }

    @Test fun roomNoiseAloneIsNotSpeech() {
        val (f, _) = run(20.0) { noise(db2a(-45.0)) }
        assertEquals(0.0, share(f, 2.0, 20.0), 0.01)
    }

    @Test fun steadyHumAndWhineAreNotSpeech() {
        // fridge compressor 50 Hz + a fan's 1 kHz whine + hiss
        val (f, _) = run(30.0) { t -> 0.3 * sin(2 * PI * 50 * t) + db2a(-30.0) * sin(2 * PI * 1000 * t) + noise(db2a(-50.0)) }
        assertTrue("steady tones flagged ${share(f, 3.0, 30.0)}", share(f, 3.0, 30.0) < 0.02)
    }

    @Test fun distantVoiceOverRoomNoiseIsDetected() {
        // 10 s quiet room, then 20 s of a person across the room (~15 dB over the noise), then quiet again
        val (f, _) = run(45.0) { t -> noise(db2a(-48.0)) + (if (t in 10.0..30.0) voice(t, db2a(-30.0)) else 0.0) }
        assertEquals(0.0, share(f, 2.0, 9.5), 0.01)
        assertTrue("voice detected only ${share(f, 11.0, 30.0)}", share(f, 11.0, 30.0) > 0.6)
        assertTrue("speech hangs on ${share(f, 32.0, 45.0)}", share(f, 32.0, 45.0) < 0.02)
    }

    @Test fun cleanVoicePassesUnchangedAndNoiseIsReduced() {
        // A voice with no noise, AGC off: comes out at the same level (a steady tone would count as noise).
        val gen = { t: Double -> voice(t, db2a(-26.0)) }
        val (_, clean) = run(10.0, Enhancer(rate, denoise = true, agc = false), gen)
        val from = 5 * rate; val d = hop     // output is one hop late
        val rmsIn = sqrt((from until clean.size).sumOf { val v = gen((it - d).toDouble() / rate); v * v } / (clean.size - from))
        val rmsOut = sqrt(clean.copyOfRange(from, clean.size).sumOf { it * it } / (clean.size - from))
        assertEquals(0.0, 20 * log10(rmsOut / rmsIn), 1.5)

        // Pure hiss is pushed down by about the maximum reduction (−10 dB).
        val (_, hiss) = run(6.0, Enhancer(rate, denoise = true, agc = false)) { noise(db2a(-40.0)) }
        val outDb = 10 * log10(hiss.copyOfRange(3 * rate, hiss.size).sumOf { it * it } / (hiss.size - 3 * rate))
        assertTrue("hiss only at $outDb dB", outDb < -47.0)
    }

    @Test fun quietVoiceIsBroughtUpAndPeaksDoNotClip() {
        val (_, out) = run(30.0) { t -> noise(db2a(-60.0)) + voice(t, db2a(-38.0)) }
        val tail = out.copyOfRange(20 * rate, 30 * rate)
        val peak = tail.maxOf { kotlin.math.abs(it) }
        val loudDb = 20 * log10(tail.filter { kotlin.math.abs(it) > 0.01 }.let { s -> sqrt(s.sumOf { it * it } / s.size) })
        assertTrue("voice still quiet: $loudDb dB", loudDb > -28.0)
        assertTrue("clipped: $peak", peak < 1.0)
    }

    private val min = 60_000L

    @Test fun keepsPaddingAroundSpeechAndDropsTheRest() {
        val p = Planner(padMs = 3 * min, cursor = 0)
        assertEquals(listOf(Planner.Action.Discard(2 * min)), p.step(5 * min))         // nobody talked: only the last 3 min stay
        p.addSpeech(Span(10 * min, 10 * min + 30_000))
        val a = p.step(11 * min)
        assertEquals(listOf(Planner.Action.Discard(7 * min)), a)                        // 3 min before the speech stay
        assertTrue(p.step(13 * min).isEmpty())                                          // still inside the 3 min after
        val e = p.step(14 * min).single() as Planner.Action.Export
        assertEquals(7 * min, e.from); assertEquals(13 * min + 30_000, e.to); assertTrue(e.final)
        assertEquals(listOf(Span(10 * min, 10 * min + 30_000)), e.speech)
        assertEquals(listOf(Planner.Action.Discard(17 * min)), p.step(20 * min))
    }

    @Test fun speechWithShortGapsIsOneRecording() {
        val p = Planner(padMs = 3 * min, cursor = 0)
        p.addSpeech(Span(10 * min, 11 * min)); p.addSpeech(Span(15 * min, 16 * min))  // 4 min apart < 2 × 3 min
        p.step(12 * min)
        val e = p.step(30 * min).filterIsInstance<Planner.Action.Export>().single()
        assertEquals(7 * min, e.from); assertEquals(19 * min, e.to); assertEquals(2, e.speech.size)
    }

    @Test fun longConversationIsSavedInParts() {
        val p = Planner(padMs = 3 * min, cursor = 0)
        for (m in 10L until 80L) p.addSpeech(Span(m * min, m * min + 50_000))
        val parts = p.step(80 * min).filterIsInstance<Planner.Action.Export>()
        assertEquals(2, parts.size)
        assertTrue(parts.none { it.final }); assertTrue(parts.all { it.session == 7 * min })
        assertEquals(7 * min, parts[0].from); assertEquals(parts[0].to, parts[1].from)
        val last = p.step(90 * min).filterIsInstance<Planner.Action.Export>().single()
        assertTrue(last.final); assertEquals(79 * min + 50_000 + 3 * min, last.to)
    }

    @Test fun restartContinuesWhereItStopped() {
        val p = Planner(padMs = 3 * min, cursor = 0)
        p.addSpeech(Span(10 * min, 11 * min)); p.step(10 * min + 30_000)
        val q = Planner(padMs = 3 * min, cursor = 99 * min).apply { restore(p.json()) }
        val e = q.step(20 * min).filterIsInstance<Planner.Action.Export>().single()
        assertEquals(7 * min, e.from); assertEquals(14 * min, e.to)
    }

    @Test fun clipsAreOnlySpeechJoinedAndCapped() {
        val c = clipsFor(listOf(Span(10_000, 12_000), Span(13_000, 15_000), Span(40_000, 41_000)), 0, 60_000, maxMs = 3_000)
        // first two join (gap < 2 s), then capped at 3 s pieces; the third stands alone; each has 0.5 s padding
        assertEquals(listOf(Span(9_500, 12_500), Span(12_500, 15_500), Span(39_500, 41_500)), c)
    }
}
