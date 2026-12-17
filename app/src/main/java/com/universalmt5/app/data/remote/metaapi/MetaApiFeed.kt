package com.universalmt5.app.data.remote.metaapi

import com.universalmt5.app.data.MarketFeed
import com.universalmt5.app.data.demo.DemoMarketService
import com.universalmt5.app.data.model.CandleOut
import com.universalmt5.app.data.model.DealOut
import com.universalmt5.app.data.model.PositionOut
import com.universalmt5.app.data.model.SymbolOut
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * A live MT5 broker connection through MetaApi (real account, positions and trading), combined with
 * the built-in simulator for the watchlist quotes and charts (MetaApi's live quote streaming is a
 * separate WebSocket feed). Account state and order execution are the real broker via MetaApi.
 */
class MetaApiFeed(
    private val scope: CoroutineScope,
    private val api: MetaApiService,
    private val accountId: String,
) : MarketFeed {

    /** Simulator drives the watchlist + charts (labelled); account/trading come from MetaApi. */
    private val sim = DemoMarketService(scope)

    override val symbols: StateFlow<List<SymbolOut>> = sim.symbols
    override val closedDeals: StateFlow<List<DealOut>> = MutableStateFlow(emptyList())
    override val openPositions: StateFlow<List<PositionOut>> = MutableStateFlow(emptyList())
    override val equity: StateFlow<Double> = MutableStateFlow(0.0)
    override val accountBalance: StateFlow<Double> = MutableStateFlow(0.0)
    override val equityCurve: StateFlow<List<Pair<Instant, Double>>> = MutableStateFlow(emptyList())

    override val label: String = "MetaApi — live broker"
    override val isSimulated: Boolean = false

    private val _positions = openPositions as MutableStateFlow
    private val _deals = closedDeals as MutableStateFlow
    private val _equity = equity as MutableStateFlow
    private val _balance = accountBalance as MutableStateFlow
    private val _curve = equityCurve as MutableStateFlow
    private val _lastBalance = doubleArrayOf(0.0)

    override fun startTicking() {
        sim.startTicking() // watchlist/charts keep ticking
        scope.launch {
            while (isActive) {
                refreshFromBroker()
                delay(5_000)
            }
        }
    }

    private suspend fun refreshFromBroker() {
        api.accountInformation(accountId).onSuccess { info ->
            _equity.value = info.equity
            _balance.value = info.balance
            val curve = _curve.value.toMutableList()
            curve.add(Instant.now() to info.equity)
            if (curve.size > 240) curve.removeAt(0)
            _curve.value = curve
        }
        api.positions(accountId).onSuccess { list -> _positions.value = list.map { mapPosition(it) } }
    }

    override fun symbolInfo(symbol: String): SymbolOut? = sim.symbolInfo(symbol)

    override fun candles(symbol: String, timeframe: String, limit: Int): List<CandleOut> = sim.candles(symbol, timeframe, limit)

    override fun placeOrder(symbol: String, side: String, volume: Double, sl: Double?, tp: Double?): Boolean {
        scope.launch {
            api.marketOrder(accountId, side, symbol, volume, sl, tp).onSuccess { refreshFromBroker() }
        }
        return true
    }

    override fun closePosition(ticket: Long): Boolean {
        scope.launch {
            api.closePosition(accountId, ticket.toString()).onSuccess { refreshFromBroker() }
        }
        return true
    }

    override fun modifyPosition(ticket: Long, sl: Double?, tp: Double?): Boolean {
        scope.launch {
            api.modifyPosition(accountId, ticket.toString(), sl, tp).onSuccess { refreshFromBroker() }
        }
        return true
    }

    override fun dayPnl(): Double = _deals.value.sumOf { it.net_profit }

    private fun mapPosition(p: MetaPosition): PositionOut {
        val dir = if (p.type.contains("BUY")) 1 else -1
        val profit = p.profit + p.swap
        return PositionOut(
            id = p.id, account_id = accountId, ticket = p.id.toLongOrNull() ?: 0L, symbol = p.symbol,
            side = if (dir == 1) "buy" else "sell", volume = p.volume, open_price = p.openPrice,
            current_price = p.currentPrice, sl = p.stopLoss, tp = p.takeProfit, profit = p.profit,
            swap = p.swap, commission = p.commission, net_profit = profit, magic = p.magic,
            comment = p.comment, opened_at = p.time, updated_at = Instant.now().toString(),
        )
    }
}
