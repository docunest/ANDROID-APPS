package com.docunest.camper.dictaphone

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** In-place radix-2 complex FFT (n = power of two). Pure Kotlin: no native code on the 32-bit Z1. */
object Fft {
    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean = false) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * (if (inverse) 1 else -1)
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val xr = re[b] * cr - im[b] * ci
                    val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}

/** 2nd-order Butterworth high-pass (RBJ biquad): removes engine/fridge rumble and mains hum below the voice. */
class HighPass(cutoffHz: Double, sampleRate: Int) {
    private val b0: Double; private val b1: Double; private val b2: Double; private val a1: Double; private val a2: Double
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

    init {
        val w0 = 2 * PI * cutoffHz / sampleRate
        val alpha = sin(w0) / (2 * 0.7071)
        val c = cos(w0); val a0 = 1 + alpha
        b0 = (1 + c) / 2 / a0; b1 = -(1 + c) / a0; b2 = (1 + c) / 2 / a0
        a1 = -2 * c / a0; a2 = (1 - alpha) / a0
    }

    fun process(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }
}

fun db(power: Double): Double = 10 * log10(power.coerceAtLeast(1e-12))

/** Geometric / arithmetic mean of a power spectrum slice: ~1 for noise, low for voiced sounds. */
fun flatness(p: DoubleArray, lo: Int, hi: Int): Double {
    var logSum = 0.0; var sum = 0.0
    for (k in lo..hi) { val v = p[k] + 1e-12; logSum += ln(v); sum += v }
    val n = (hi - lo + 1).toDouble()
    return exp(logSum / n) / (sum / n)
}

fun rmsDb(x: DoubleArray, n: Int = x.size): Double {
    var s = 0.0
    for (i in 0 until n) s += x[i] * x[i]
    return db(s / n)
}

/** Periodic sqrt-Hann: analysis and synthesis window, 50 % overlap-add reconstructs exactly. */
fun sqrtHann(n: Int) = DoubleArray(n) { sqrt(0.5 - 0.5 * cos(2 * PI * it / n)) }
