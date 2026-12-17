package com.universalmt5.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FormattersTest {

    @Test
    fun pricesScaleByMagnitude() {
        assertEquals("1.08500", Formatters.price(1.085, 5))
        assertEquals("1.085", Formatters.price(1.085, 3))
        assertEquals("—", Formatters.price(0.0))
        assertTrue(Formatters.price(2400.5).contains(","))
    }

    @Test
    fun moneyFormatsWithSign() {
        assertEquals("12.50 USD", Formatters.money(12.5, "USD"))
        assertEquals("+12.50 USD", Formatters.money(12.5, "USD", signed = true))
        assertEquals("−12.50 USD", Formatters.money(-12.5, "USD"))
        assertEquals("1,234.50 USD", Formatters.money(1234.5, "USD"))
    }

    @Test
    fun percents() {
        assertEquals("5.00%", Formatters.percent(5.0))
        assertEquals("+2.50%", Formatters.percent(2.5, signed = true))
        assertEquals("50.0%", Formatters.percent(50.0, 1))
    }

    @Test
    fun signedValues() {
        assertEquals("+1,234.56", Formatters.signed(1234.56, 2))
        assertEquals("−1,234.56", Formatters.signed(-1234.56, 2))
        assertEquals("0.00", Formatters.signed(0.0, 2))
    }

    @Test
    fun lots() {
        assertEquals("0.10", Formatters.lots(0.1))
        assertEquals("1.50", Formatters.lots(1.5))
    }

    @Test
    fun timeParsingHandlesIsoForms() {
        assertEquals(Instant.parse("2026-12-17T10:00:00Z"), TimeFormat.parse("2026-12-17T10:00:00Z"))
        assertEquals(Instant.parse("2026-12-17T10:00:00Z"), TimeFormat.parse("2026-12-17T10:00:00+00:00"))
        assertEquals(Instant.parse("2026-12-17T10:00:00.123456Z"), TimeFormat.parse("2026-12-17T10:00:00.123456Z"))
        assertNull(TimeFormat.parse(null))
        assertNull(TimeFormat.parse(""))
        assertNull(TimeFormat.parse("garbage"))
    }

    @Test
    fun relativeTimes() {
        val now = Instant.parse("2026-12-17T10:10:00Z")
        assertEquals("5m ago", TimeFormat.relative("2026-12-17T10:05:00Z", now))
        assertEquals("2h ago", TimeFormat.relative("2026-12-17T08:10:00Z", now))
        assertEquals("30s ago", TimeFormat.relative("2026-12-17T10:09:30Z", now))
        assertEquals("—", TimeFormat.relative(null, now))
    }

    @Test
    fun chartMathNiceScale() {
        val scale = ChartMath.niceScale(1.07, 1.09, 5)
        assertTrue(scale.min <= 1.07)
        assertTrue(scale.max >= 1.09)
        assertTrue(scale.ticks.size in 3..9)
        assertTrue(scale.ticks.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun chartMathDownsampleKeepsEnds() {
        val data = (1..1000).map { it.toDouble() }
        val sampled = ChartMath.downsample(data, 50) { it }
        assertTrue(sampled.size <= 50)
        assertEquals(1.0, sampled.first(), 0.0)
        assertEquals(1000.0, sampled.last(), 0.0)
    }

    @Test
    fun orderValidatorBlocksMissingStopWhenRequired() {
        val account = com.universalmt5.app.data.model.AccountOut(
            id = "a", name = "A", broker = "deriv", account_login = 1, server = "s", account_type = "demo",
            status = "online", ea_secret_hint = "", last_heartbeat_at = null, last_error = "", trading_enabled = true,
            balance = 100.0, equity = 100.0, margin = 0.0, free_margin = 100.0, open_positions = 0, day_pnl = 0.0,
            created_at = "2026-01-01T00:00:00Z",
        )
        val profile = com.universalmt5.app.data.model.RiskProfileOut(require_stop_loss = true, max_open_positions = 5)
        val draft = OrderDraft(account, "EURUSD", Side.BUY, lots = 0.1, stopLossPoints = null, takeProfitPoints = null)
        val validation = OrderValidator.validate(draft, profile, spec = null, withinSchedule = true)
        assertTrue(validation.blocking.any { it.message.contains("stop loss") })

        val withStop = draft.copy(stopLossPoints = 500.0)
        assertTrue(OrderValidator.validate(withStop, profile, spec = null, withinSchedule = true).isValid)
        val halted = account.copy(trading_enabled = false)
        assertTrue(!OrderValidator.validate(withStop.copy(account = halted), profile, null, true).isValid)
        val offline = account.copy(status = "offline")
        assertTrue(!OrderValidator.validate(withStop.copy(account = offline), profile, null, true).isValid)
    }
}
