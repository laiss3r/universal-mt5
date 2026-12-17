package com.universalmt5.app.data

import com.universalmt5.app.data.model.AccountOut
import com.universalmt5.app.data.model.AnalysisResult
import com.universalmt5.app.data.model.ApiError
import com.universalmt5.app.data.model.CommandOut
import com.universalmt5.app.data.model.DashboardSummary
import com.universalmt5.app.data.model.RiskProfileOut
import com.universalmt5.app.data.model.WsEvent
import com.universalmt5.app.data.remote.AppJson
import com.universalmt5.app.data.remote.LiveUpdatesSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelParsingTest {

    @Test
    fun parsesAccountWithHiddenSecret() {
        val json = """{"id":"a1","name":"Deriv Demo","broker":"deriv","account_login":51234567,"server":"Deriv-Demo",
            "account_type":"demo","currency":"USD","leverage":500,"status":"online","ea_secret_hint":"••••nm9g",
            "last_heartbeat_at":"2026-12-17T10:00:00Z","last_error":"","trading_enabled":true,"balance":10000.0,
            "equity":10012.5,"margin":12.5,"free_margin":9987.5,"open_positions":2,"day_pnl":12.5,
            "created_at":"2026-12-16T20:00:00Z"}"""
        val account = AppJson.decodeFromString(AccountOut.serializer(), json)
        assertEquals("a1", account.id)
        assertEquals(51234567L, account.account_login)
        assertNull(account.ea_secret) // never present in listings
        assertEquals(10012.5, account.equity, 1e-9)
    }

    @Test
    fun parsingToleratesUnknownFields() {
        val json = """{"id":"c1","account_id":"a1","client_order_id":"x","action":"open","side":"buy","symbol":"EURUSD",
            "volume":0.1,"sl":1.08,"tp":1.09,"position_ticket":0,"source":"manual","is_automated":false,
            "status":"pending","reason":"","risk_check":{"allowed":true},"result":{},"created_at":"2026-12-17T10:00:00Z",
            "dispatched_at":null,"completed_at":null,"brand_new_backend_field":42}"""
        val cmd = AppJson.decodeFromString(CommandOut.serializer(), json)
        assertEquals("pending", cmd.status)
        assertEquals("true", cmd.risk_check?.get("allowed")?.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
    }

    @Test
    fun parsesRiskProfileDefaults() {
        val profile = AppJson.decodeFromString(RiskProfileOut.serializer(), """{"id":"r1","account_id":"a1"}""")
        assertEquals("fixed_lot", profile.sizing_mode)
        assertTrue(profile.require_stop_loss)
        assertEquals(5, profile.max_open_positions)
    }

    @Test
    fun parsesApiErrorViolations() {
        val err = ApiError.parse("""{"detail":"blocked","code":"risk_rejected","extra":{"violations":["SL_REQUIRED","LOT_OUT_OF_RANGE"]}}""")
        assertNotNull(err)
        assertEquals(listOf("SL_REQUIRED", "LOT_OUT_OF_RANGE"), err!!.violations)
        assertNull(ApiError.parse("not json"))
    }

    @Test
    fun wsEventHelpers() {
        val event = AppJson.decodeFromString(WsEvent.serializer(), """{"type":"account.updated","data":{"id":"a1","equity":10012.5,"trading_enabled":false}}""")
        assertEquals("account.updated", event.type)
        assertEquals("a1", event.string("id"))
        assertEquals(10012.5, event.double("equity")!!, 1e-9)
        assertEquals(false, event.bool("trading_enabled"))
        assertNull(event.string("missing"))
    }

    @Test
    fun wsUrlConstruction() {
        assertEquals("wss://mt5.example.com/api/v1/ws?token=abc", LiveUpdatesSocket.buildWsUrl("https://mt5.example.com/", "abc"))
        assertEquals("ws://10.0.2.2:8000/api/v1/ws?token=t+x", LiveUpdatesSocket.buildWsUrl("http://10.0.2.2:8000", "t x"))
        assertEquals("wss://secure.example.com/api/v1/ws?token=k", LiveUpdatesSocket.buildWsUrl("secure.example.com", "k"))
    }

    @Test
    fun parsesAnalysisResult() {
        val json = """{"symbol":"EURUSD","timeframe":"M15","provider":"rule","model":"umt5-analyst-1",
            "generated_at":"2026-12-17T10:00:00Z","summary":"Uptrend","trend":"up","momentum":"bullish","volatility":"normal",
            "indicators":{"close":1.085,"sma20":1.083},"key_levels":[{"type":"resistance","price":1.09,"note":"20-bar high"}],
            "signal_explanations":["EMA stack bullish"],"strategy_recommendations":["trend following"],
            "risk_analysis":["Use stops"],"performance_summary":null,"disclaimer":"Not advice","fallback":false}"""
        val r = AppJson.decodeFromString(AnalysisResult.serializer(), json)
        assertEquals("up", r.trend)
        assertEquals(1.085, r.indicators.close, 1e-9)
        assertNull(r.indicators.rsi14)
        assertEquals("resistance", r.key_levels.first().type)
    }

    @Test
    fun parsesDashboardSummary() {
        val json = """{"accounts":[],"active_account":null,"positions":{"open_positions":0,"floating_pnl":0.0},
            "today_pnl":0.0,"equity_curve":[],"active_strategies":0,"recent_commands":[],"risk_status":null,
            "market":[{"symbol":"EURUSD","bid":1.085,"ask":1.08512,"digits":5,"last_price":1.08512,"last_change":0.0005,
            "last_change_percent":0.046,"last_time":1700000000,"timeframes":["M15","H1"]}],"generated_at":"2026-12-17T10:00:00Z"}"""
        val d = AppJson.decodeFromString(DashboardSummary.serializer(), json)
        assertEquals(1, d.market.size)
        assertEquals(listOf("M15", "H1"), d.market.first().timeframes)
    }
}
