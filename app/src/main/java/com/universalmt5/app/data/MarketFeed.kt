package com.universalmt5.app.data

import com.universalmt5.app.data.model.CandleOut
import com.universalmt5.app.data.model.DealOut
import com.universalmt5.app.data.model.PositionOut
import com.universalmt5.app.data.model.SymbolOut
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/**
 * The terminal's built-in market feed, used only when no MT5 account is connected (demo mode).
 * Live data — real quotes, positions and balances — arrives from the user's own MT5 terminal
 * through the backend + Expert Advisor bridge, and is rendered from the account APIs directly.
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

    /** Human label for the connection shown in the UI (e.g. "Demo — simulated"). */
    val label: String
    val isSimulated: Boolean
}
