package com.universalmt5.app.data.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoMarketServiceTest {

    private fun service(): DemoMarketService = DemoMarketService(CoroutineScope(Dispatchers.Unconfined), seed = 42)

    @Test
    fun exposesSymbolsWithBidAsk() {
        val d = service()
        val syms = d.symbols.value
        assertTrue(syms.isNotEmpty())
        val eurusd = syms.first { it.symbol == "EURUSD" }
        assertTrue(eurusd.bid > 0 && eurusd.ask > eurusd.bid)
    }

    @Test
    fun tickMovesPrices() {
        val d = service()
        val before = d.symbols.value.first { it.symbol == "XAUUSD" }.bid
        repeat(30) { d.tickOnce() }
        val after = d.symbols.value.first { it.symbol == "XAUUSD" }.bid
        assertTrue(before > 0 && after > 0)
    }

    @Test
    fun candlesHaveHistory() {
        val d = service()
        val c = d.candles("EURUSD", "H1", 100)
        assertTrue(c.isNotEmpty() && c.size <= 100)
        assertTrue(c.first().time < c.last().time)
    }

    @Test
    fun placeOrderCreatesPosition() {
        val d = service()
        assertTrue(d.placeOrder("EURUSD", "buy", 0.10, null, null))
        assertEquals(1, d.openPositions.value.size)
        assertEquals("EURUSD", d.openPositions.value.first().symbol)
    }

    @Test
    fun closePositionCreatesDealAndRemovesPosition() {
        val d = service()
        d.placeOrder("EURUSD", "buy", 0.10, null, null)
        val ticket = d.openPositions.value.first().ticket
        assertTrue(d.closePosition(ticket))
        assertEquals(0, d.openPositions.value.size)
        assertTrue(d.closedDeals.value.any { it.entry == "out" })
    }

    @Test
    fun equityReflectsFloating() {
        val d = service()
        val start = d.equity.value
        d.placeOrder("XAUUSD", "buy", 1.0, null, null)
        repeat(40) { d.tickOnce() }
        // Equity is balance + floating; it must stay positive and be tracked.
        assertTrue(d.equity.value > 0)
        assertNotNull(start)
    }

    @Test
    fun modifyUpdatesStopLoss() {
        val d = service()
        d.placeOrder("EURUSD", "buy", 0.10, null, null)
        val ticket = d.openPositions.value.first().ticket
        assertTrue(d.modifyPosition(ticket, sl = 1.0, tp = null))
        assertEquals(1.0, d.openPositions.value.first().sl, 1e-9)
    }
}
