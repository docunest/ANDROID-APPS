package com.docunest.hike

import kotlin.math.abs

/**
 * When may GPS sleep? Once the phone has lain still for two minutes. Not while it is still looking for its first
 * position, though: a cold start takes minutes and the phone is often put down for it. Times are ms since boot.
 */
class RestFilter(private var movedAt: Long) {
    companion object { const val STILL = 120_000L; const val SEARCH = 900_000L; const val SHAKE = 0.6f }
    private var since = movedAt
    private var mean = Float.NaN
    private var fixed = false
    fun gotFix() { fixed = true }
    /** One accelerometer reading (length of the vector). True = the phone moved. */
    fun feed(size: Float, now: Long): Boolean {
        if (mean.isNaN()) { mean = size; return false }
        val moved = abs(size - mean) > SHAKE
        mean += (size - mean) * 0.1f
        if (moved) movedAt = now
        return moved
    }
    fun mayRest(now: Long) = now - movedAt >= STILL && (fixed || now - since >= SEARCH)
}
