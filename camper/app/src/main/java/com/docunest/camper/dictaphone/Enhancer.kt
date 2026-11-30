package com.docunest.camper.dictaphone

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.tanh

/**
 * Room-voice cleanup for a 30 m² camper, run live on the Z1 at 16 kHz (about 2 % of one core):
 *  1. high-pass 90 Hz: engine, fridge compressor and mains hum out;
 *  2. gentle spectral noise reduction (Wiener gain, at most −10 dB, smoothed per bin): fans, road and
 *     rain hiss drop while voices keep their natural sound — strong denoising harms transcription;
 *  3. slow voice-led gain (AGC): far and near speakers end up at a similar level (target −20 dBFS,
 *     at most +24 dB), adjusted only while someone talks so silence isn't pumped up;
 *  4. soft limiter: a slammed door or a shout doesn't clip.
 * Processes hops of [HOP] samples; output is delayed by one hop. Also feeds [vad].
 */
class Enhancer(sampleRate: Int = 16000, var denoise: Boolean = true, var agc: Boolean = true) {
    companion object {
        const val HOP = 256
        const val N = 512
        private const val FLOOR_GAIN = 0.32        // −10 dB at most
        private const val OVER = 1.5
        private const val TARGET_DB = -20.0
        private const val MAX_GAIN_DB = 24.0
        private const val MIN_GAIN_DB = -6.0
    }

    val vad = Vad(sampleRate, N)
    private val hp = HighPass(90.0, sampleRate)
    private val win = sqrtHann(N)
    private val inBuf = DoubleArray(N)
    private val ola = DoubleArray(N)
    private val re = DoubleArray(N)
    private val im = DoubleArray(N)
    private val power = DoubleArray(N / 2 + 1)
    private val noise = DoubleArray(N / 2 + 1) { -1.0 }
    private val gains = DoubleArray(N / 2 + 1) { 1.0 }
    private val hop = DoubleArray(HOP)
    private val outHop = DoubleArray(HOP)
    var gainDb = 6.0; private set

    /** [input]/[output]: [HOP] mono samples. Returns true while speech is active. */
    fun process(input: ShortArray, output: ShortArray): Boolean {
        for (i in 0 until HOP) hop[i] = hp.process(input[i] / 32768.0)
        System.arraycopy(inBuf, HOP, inBuf, 0, N - HOP)
        System.arraycopy(hop, 0, inBuf, N - HOP, HOP)
        for (i in 0 until N) { re[i] = inBuf[i] * win[i]; im[i] = 0.0 }
        Fft.transform(re, im)
        for (k in 0..N / 2) power[k] = re[k] * re[k] + im[k] * im[k]
        val speech = vad.frame(power, rmsDb(hop))

        for (k in 0..N / 2) {
            val p = power[k]
            if (noise[k] < 0) noise[k] = p
            else if (!speech) noise[k] = 0.95 * noise[k] + 0.05 * p
            else if (p < noise[k]) noise[k] = 0.9 * noise[k] + 0.1 * p
            val g = if (!denoise || p <= 0) 1.0 else (1 - OVER * noise[k] / p).coerceIn(FLOOR_GAIN, 1.0)
            gains[k] = 0.5 * gains[k] + 0.5 * g        // smoothing against "musical noise"
        }
        for (k in 0..N / 2) {
            re[k] *= gains[k]; im[k] *= gains[k]
            if (k in 1 until N / 2) { re[N - k] = re[k]; im[N - k] = -im[k] }   // keep the spectrum real
        }
        Fft.transform(re, im, inverse = true)
        for (i in 0 until N) ola[i] += re[i] * win[i]
        System.arraycopy(ola, 0, outHop, 0, HOP)
        System.arraycopy(ola, HOP, ola, 0, N - HOP)
        java.util.Arrays.fill(ola, N - HOP, N, 0.0)

        val before = gainDb
        if (agc && speech) {
            val want = (TARGET_DB - rmsDb(outHop)).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
            gainDb += (want - gainDb).coerceIn(-0.3, 0.03)     // down fast (~19 dB/s), up slow (~2 dB/s)
        }
        if (!agc) gainDb = 0.0
        for (i in 0 until HOP) {
            val g = 10.0.pow((before + (gainDb - before) * i / HOP) / 20)
            output[i] = (limit(outHop[i] * g) * 32767).toInt().toShort()
        }
        return speech
    }

    private fun limit(v: Double): Double {
        val t = 0.89
        val a = abs(v)
        return if (a <= t) v else sign(v) * (t + (1 - t) * tanh((a - t) / (1 - t)))
    }
}
