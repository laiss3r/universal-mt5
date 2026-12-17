package com.universalmt5.app.domain

import kotlin.math.abs
import kotlin.math.floor

/** Pure risk/lot math shared by the order ticket, strategy sizing preview and unit tests. */
object RiskCalculator {

    /** Value of one point of price movement for one lot, in account currency. */
    fun pointValue(tickValue: Double, tickSize: Double, point: Double): Double =
        if (tickSize <= 0 || tickValue <= 0 || point <= 0) 0.0 else tickValue * (point / tickSize)

    /** Points between two prices for a symbol with `digits` decimals. */
    fun distancePoints(a: Double, b: Double, point: Double): Double = if (point <= 0) 0.0 else abs(a - b) / point

    fun priceFromPoints(price: Double, points: Double, point: Double, up: Boolean): Double =
        if (up) price + points * point else price - points * point

    /** Risk amount for a percent of equity. */
    fun riskAmount(equity: Double, riskPercent: Double): Double = equity * riskPercent / 100.0

    /**
     * Lot size such that a stop at `stopDistancePoints` loses exactly `riskAmount`.
     * Returns null when the inputs cannot produce a positive size.
     */
    fun lotsForRisk(riskAmount: Double, stopDistancePoints: Double, pointValuePerLot: Double): Double? {
        if (riskAmount <= 0 || stopDistancePoints <= 0 || pointValuePerLot <= 0) return null
        return riskAmount / (stopDistancePoints * pointValuePerLot)
    }

    /** Round down to the lot step and clamp into [minLot, maxLot]. */
    fun normalizeLots(lots: Double, lotStep: Double, minLot: Double, maxLot: Double): Double {
        val step = if (lotStep > 0) lotStep else 0.01
        val steps = floor(lots / step + 1e-9)
        val rounded = Math.round(steps * step * 1e8) / 1e8
        return rounded.coerceIn(minLot, maxLot)
    }

    /** Full sizing pipeline. Returns null when sizing is impossible (missing symbol specs, zero stop). */
    fun sizeByRisk(
        equity: Double,
        riskPercent: Double,
        entry: Double,
        stopLoss: Double,
        tickValue: Double,
        tickSize: Double,
        point: Double,
        lotStep: Double,
        minLot: Double,
        maxLot: Double,
    ): Pair<Double, Double>? {
        val pv = pointValue(tickValue, tickSize, point)
        val dist = distancePoints(entry, stopLoss, point)
        val raw = lotsForRisk(riskAmount(equity, riskPercent), dist, pv) ?: return null
        return normalizeLots(raw, lotStep, minLot, maxLot) to riskAmount(equity, riskPercent)
    }

    /** Loss in account currency if the stop is hit. */
    fun potentialLoss(lots: Double, stopDistancePoints: Double, pointValuePerLot: Double): Double =
        lots * stopDistancePoints * pointValuePerLot

    fun dailyLossPercent(dayStartEquity: Double, equity: Double): Double =
        if (dayStartEquity <= 0) 0.0 else ((dayStartEquity - equity) / dayStartEquity * 100.0).coerceAtLeast(0.0)

    fun drawdownPercent(peakEquity: Double, equity: Double): Double =
        if (peakEquity <= 0) 0.0 else ((peakEquity - equity) / peakEquity * 100.0).coerceAtLeast(0.0)
}
