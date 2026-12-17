package com.universalmt5.app.data

import com.universalmt5.app.data.model.CandleOut
import com.universalmt5.app.data.model.DealOut
import com.universalmt5.app.data.model.PositionOut
import com.universalmt5.app.data.model.SymbolOut
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/**
 * A market/account feed that drives the terminal. Two implementations:
 *  - [com.universalmt5.app.data.demo.DemoMarketService] — a self-contained simulator (no broker).
 *  - [com.universalmt5.app.data.remote.metaapi.MetaApiFeed] — a live MT5 broker via MetaApi.
 * The terminal screens are written against this interface so either source works.
 */
interface MarketFeed {
    val symbols: StateFlow<List<SymbolOut>>
    val openPositions: StateFlow<List<PositionOut>>
    val closedDeals: StateFlow<List<DealOut>>
    val equity: StateFlow<Double>
    val accountBalance: StateFlow<Double>
    val equityCurve: StateFlow<List<Pair<Instant, Double>>>

    fun startTicking()
    fun symbolInfo(symbol: String): SymbolOut?
    fun candles(symbol: String, timeframe: String, limit: Int = 240): List<CandleOut>
    fun placeOrder(symbol: String, side: String, volume: Double, sl: Double?, tp: Double?): Boolean
    fun closePosition(ticket: Long): Boolean
    fun modifyPosition(ticket: Long, sl: Double?, tp: Double?): Boolean
    fun dayPnl(): Double

    /** Human label for the connection shown in the UI (e.g. "Demo — simulated" / "MetaApi — live"). */
    val label: String
    val isSimulated: Boolean
}
