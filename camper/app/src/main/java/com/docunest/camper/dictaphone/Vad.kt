package com.docunest.camper.dictaphone

import kotlin.math.sqrt

/**
 * Voice activity detector for a whole room, light enough for the Z1 (one 512-point FFT per 16 ms hop,
 * shared with the noise reducer). A hop counts as voice when it is
 *  - louder than the room's tracked noise floor by [marginDb] (and above an absolute floor),
 *  - mostly in the voice band (300–3400 Hz), and
 *  - tonal in that band (low spectral flatness: vowels have harmonics, fans and road noise don't).
 * Speech starts when ~0.2 s of such hops fall within 0.5 s **and** the level moves like syllables
 * (spread of the last second ≥ [modulationDb]); steady tones, hums and fans never pass that.
 * It errs towards recording: the padding around speech and Whisper's own filter catch the rest.
 */
class Vad(sampleRate: Int, private val n: Int, private val marginDb: Double = 8.0, private val modulationDb: Double = 2.5) {
    private val binHz = sampleRate.toDouble() / n
    private val lo = (300 / binHz).toInt().coerceAtLeast(1)
    private val hi = (3400 / binHz).toInt().coerceAtMost(n / 2)

    private val levels = DoubleArray(62)        // ~1 s of hop levels
    private val voiced = BooleanArray(31)       // ~0.5 s of hop decisions
    private var idx = 0
    private var hops = 0L
    private var hang = 0

    var floorDb = Double.NaN; private set
    var levelDb = -120.0; private set
    var active = false; private set

    /** [power]: |X_k|² of the windowed hop (0..n/2), [hopDb]: RMS level of the hop in dBFS. */
    fun frame(power: DoubleArray, hopDb: Double): Boolean {
        levelDb = hopDb
        hops++
        if (floorDb.isNaN()) floorDb = hopDb
        var band = 0.0; var total = 0.0
        for (k in 1..n / 2) { total += power[k]; if (k in lo..hi) band += power[k] }
        val ratio = if (total > 0) band / total else 0.0
        val flat = flatness(power, lo, hi)
        val loud = hopDb > floorDb + marginDb && hopDb > -62.0
        val v = loud && ratio > 0.5 && flat < 0.45

        levels[(hops % levels.size).toInt()] = hopDb
        voiced[idx] = v; idx = (idx + 1) % voiced.size
        val count = voiced.count { it }
        val warm = hops > levels.size
        val start = warm && count >= 12 && spread() >= modulationDb
        if (start) hang = 20 else if (hang > 0) hang--
        active = start || (active && hang > 0)

        // Noise floor: follows quiet moments fast, creeps up slowly (faster while nobody talks), so a
        // new fan or the rain is learned in seconds-to-a-minute and a conversation never becomes "floor".
        when {
            hopDb < floorDb -> floorDb += 0.2 * (hopDb - floorDb)
            !active && !v -> floorDb += 0.05
            else -> floorDb += 0.01
        }
        floorDb = floorDb.coerceIn(-100.0, 0.0)
        return active
    }

    private fun spread(): Double {
        val m = levels.average()
        return sqrt(levels.sumOf { (it - m) * (it - m) } / levels.size)
    }
}
