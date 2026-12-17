package com.universalmt5.app.domain

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Axis/geometry helpers for the Compose canvas charts. */
object ChartMath {

    data class Scale(val min: Double, val max: Double, val ticks: List<Double>) {
        val range: Double get() = (max - min).coerceAtLeast(1e-12)
        fun fraction(value: Double): Float = ((value - min) / range).toFloat().coerceIn(0f, 1f)
    }

    /** "Nice" axis bounds with 3–6 ticks at human-friendly intervals. */
    fun niceScale(min: Double, max: Double, maxTicks: Int = 5): Scale {
        if (min == max) {
            val pad = if (abs(min) < 1e-9) 1.0 else abs(min) * 0.05
            return niceScale(min - pad, max + pad, maxTicks)
        }
        val range = max - min
        val rawStep = range / (maxTicks - 1).coerceAtLeast(1)
        val mag = 10.0.pow(floor(log10(rawStep)))
        val residual = rawStep / mag
        val niceStep = when {
            residual >= 5 -> 5 * mag
            residual >= 2 -> 2 * mag
            residual >= 1 -> mag
            else -> mag
        }
        val lo = floor(min / niceStep) * niceStep
        val hi = ceil(max / niceStep) * niceStep
        val ticks = generateSequence(lo) { it + niceStep }.takeWhile { it <= hi + niceStep / 2 }.toList()
        return Scale(lo, hi, ticks)
    }

    fun <T> minMax(items: List<T>, value: (T) -> Double): Pair<Double, Double> {
        if (items.isEmpty()) return 0.0 to 1.0
        var lo = Double.MAX_VALUE
        var hi = -Double.MAX_VALUE
        for (item in items) {
            val v = value(item)
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        return lo to hi
    }

    /** Down-sample a series to at most `maxPoints` while preserving first/last and extremes. */
    fun <T> downsample(items: List<T>, maxPoints: Int, value: (T) -> Double): List<T> {
        if (items.size <= maxPoints || maxPoints < 2) return items
        val bucket = items.size.toDouble() / maxPoints
        val out = ArrayList<T>(maxPoints)
        out += items.first() // always keep the opening point
        var i = 1.0
        while (i < items.size - 1 && out.size < maxPoints - 1) {
            val from = i.toInt()
            val to = minOf(items.size - 1, ((i + bucket).toInt()).coerceAtLeast(from + 1))
            val slice = items.subList(from, to)
            if (slice.isEmpty()) break
            // Keep the point with the extreme value so spikes survive downsampling.
            out += slice.reduce { a, b -> if (abs(value(b)) > abs(value(a))) b else a }
            i += bucket
        }
        out += items.last() // and the closing point
        return out
    }
}
