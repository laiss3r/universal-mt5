package com.universalmt5.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskCalculatorTest {

    @Test
    fun pointValueFromTick() {
        // 1 tick = 0.00001 moves 1 USD per lot -> 1 point = 1 USD per lot
        assertEquals(1.0, RiskCalculator.pointValue(1.0, 0.00001, 0.00001), 1e-9)
        // 1 tick = 0.01 moves 0.01 USD per lot -> 1 point = 0.01 USD per lot
        assertEquals(0.01, RiskCalculator.pointValue(0.01, 0.01, 0.01), 1e-9)
        assertEquals(0.0, RiskCalculator.pointValue(0.0, 0.01, 0.01), 1e-9)
        assertEquals(0.0, RiskCalculator.pointValue(1.0, 0.0, 0.01), 1e-9)
    }

    @Test
    fun distanceInPoints() {
        assertEquals(512.0, RiskCalculator.distancePoints(1.08512, 1.08000, 0.00001), 1e-6)
        assertEquals(0.0, RiskCalculator.distancePoints(1.0, 1.0, 0.00001), 1e-9)
    }

    @Test
    fun priceFromPoints() {
        assertEquals(1.09012, RiskCalculator.priceFromPoints(1.08512, 500.0, 0.00001, up = true), 1e-9)
        assertEquals(1.08012, RiskCalculator.priceFromPoints(1.08512, 500.0, 0.00001, up = false), 1e-9)
    }

    @Test
    fun lotsForRiskUsesStopDistance() {
        // 100 USD risk, 512-point stop, 1 USD per point per lot -> 0.1953125 lots
        val lots = RiskCalculator.lotsForRisk(100.0, 512.0, 1.0)
        assertNotNull(lots)
        assertEquals(0.1953125, lots!!, 1e-9)
        assertNull(RiskCalculator.lotsForRisk(0.0, 10.0, 1.0))
        assertNull(RiskCalculator.lotsForRisk(100.0, 0.0, 1.0))
    }

    @Test
    fun normalizeLotsSnapsAndClamps() {
        assertEquals(0.19, RiskCalculator.normalizeLots(0.1953125, 0.01, 0.01, 1.0), 1e-9)
        assertEquals(0.05, RiskCalculator.normalizeLots(0.5, 0.01, 0.01, 0.05), 1e-9) // clamped to max
        assertEquals(0.01, RiskCalculator.normalizeLots(0.001, 0.01, 0.01, 1.0), 1e-9) // clamped to min
    }

    @Test
    fun sizeByRiskPipeline() {
        val (lots, risk) = RiskCalculator.sizeByRisk(
            equity = 10_000.0, riskPercent = 1.0, entry = 1.08512, stopLoss = 1.08000,
            tickValue = 1.0, tickSize = 0.00001, point = 0.00001,
            lotStep = 0.01, minLot = 0.01, maxLot = 50.0,
        )!!
        assertEquals(0.19, lots, 1e-9)
        assertEquals(100.0, risk, 1e-9)
    }

    @Test
    fun potentialLoss() {
        assertEquals(512.0, RiskCalculator.potentialLoss(1.0, 512.0, 1.0), 1e-9)
        assertEquals(25.6, RiskCalculator.potentialLoss(0.05, 512.0, 1.0), 1e-9)
    }

    @Test
    fun lossPercentagesNeverNegative() {
        assertEquals(5.0, RiskCalculator.dailyLossPercent(10_000.0, 9_500.0), 1e-9)
        assertEquals(0.0, RiskCalculator.dailyLossPercent(10_000.0, 11_000.0), 1e-9)
        assertEquals(15.0, RiskCalculator.drawdownPercent(10_000.0, 8_500.0), 1e-9)
        assertEquals(0.0, RiskCalculator.drawdownPercent(0.0, 100.0), 1e-9)
    }
}
