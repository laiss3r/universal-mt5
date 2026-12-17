package com.universalmt5.app.data.demo

import com.universalmt5.app.data.MarketFeed
import com.universalmt5.app.data.model.CandleOut
import com.universalmt5.app.data.model.DealOut
import com.universalmt5.app.data.model.PositionOut
import com.universalmt5.app.data.model.SymbolOut
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round
import kotlin.random.Random

/**
 * A self-contained market simulator so the app works as an MT5-style terminal with **no broker,
 * backend or EA**. It produces realistic ticking quotes, candle history, a demo account, and
 * fills orders locally. All data is simulated and labelled as such in the UI.
 */
open class DemoMarketService(
    private val scope: CoroutineScope,
    private val seed: Long = 20261217L,
) : MarketFeed {
    override val label: String = "Demo — simulated"
    override val isSimulated: Boolean = true

    private val rng = Random(seed)
    private val ticketSeq = AtomicLong(1_000_000L)
    private val dealSeq = AtomicLong(900_000L)

    private data class Sim(
        val symbol: String,
        val digits: Int,
        val base: Double,
        val spread: Double,      // in price units
        val vol: Double,         // per-tick volatility (price units)
    )

    private val sims = listOf(
        Sim("EURUSD", 5, 1.0850, 0.00008, 0.00012),
        Sim("GBPUSD", 5, 1.2650, 0.00010, 0.00015),
        Sim("USDJPY", 3, 150.20, 0.008, 0.02),
        Sim("XAUUSD", 2, 2400.00, 0.30, 0.60),
        Sim("US30", 2, 39500.0, 2.5, 12.0),
        Sim("NAS100", 2, 18200.0, 1.8, 9.0),
        Sim("BTCUSD", 2, 64000.0, 25.0, 120.0),
        Sim("ETHUSD", 2, 3400.0, 3.0, 18.0),
    )

    private class Quote(var bid: Double, var ask: Double, var open: Double, var high: Double, var low: Double, var changePct: Double = 0.0)

    private val quotes = sims.associate {
        it.symbol to Quote(it.base - it.spread / 2, it.base + it.spread / 2, it.base, it.base, it.base)
    }

    private val _symbols = MutableStateFlow(buildSymbols())
    override val symbols: StateFlow<List<SymbolOut>> = _symbols.asStateFlow()

    private class Pos(
        val ticket: Long,
        val symbol: String,
        val side: String,
        val volume: Double,
        val openPrice: Double,
        var sl: Double,
        var tp: Double,
        val openedAt: Instant,
    )

    private val positions = mutableListOf<Pos>()
    private val deals = mutableListOf<DealOut>()

    private val _positions = MutableStateFlow<List<PositionOut>>(emptyList())
    override val openPositions: StateFlow<List<PositionOut>> = _positions.asStateFlow()

    private val _deals = MutableStateFlow<List<DealOut>>(emptyList())
    override val closedDeals: StateFlow<List<DealOut>> = _deals.asStateFlow()

    private var balance = 10_000.0
    private val _equity = MutableStateFlow(10_000.0)
    override val equity: StateFlow<Double> = _equity.asStateFlow()
    private val _equityCurve = MutableStateFlow<List<Pair<Instant, Double>>>(listOf(Instant.now() to 10_000.0))
    override val equityCurve: StateFlow<List<Pair<Instant, Double>>> = _equityCurve.asStateFlow()
    private val _balance = MutableStateFlow(10_000.0)
    override val accountBalance: StateFlow<Double> = _balance.asStateFlow()

    /** Candle cache: symbol -> timeframe -> bars (oldest first). */
    private val candleCache = HashMap<String, MutableList<CandleOut>>()

    init {
        // Seed a plausible history so charts render immediately.
        for (sim in sims) {
            for (tf in listOf("M1", "M5", "M15", "M30", "H1", "H4", "D1")) {
                candleCache["${sim.symbol}:$tf"] = generateHistory(sim, tf, 240)
            }
        }
    }

    override fun startTicking() {
        scope.launch {
            while (isActive) {
                tickOnce()
                delay(1200)
            }
        }
    }

    /** Advance every symbol one tick and refresh P/L + candle tails. */
    fun tickOnce() {
        for (sim in sims) {
            val q = quotes[sim.symbol]!!
            val drift = (rng.nextDouble() - 0.5) * 2 * sim.vol
            val mid = ((q.bid + q.ask) / 2 + drift).coerceIn(sim.base * 0.5, sim.base * 1.5)
            q.bid = roundTo(mid - sim.spread / 2, sim.digits)
            q.ask = roundTo(mid + sim.spread / 2, sim.digits)
            q.high = maxOf(q.high, q.ask)
            q.low = minOf(q.low, q.bid)
            // open stays the day-open; change vs open
            q.changePct = if (q.open != 0.0) (q.bid - q.open) / q.open * 100.0 else 0.0
            // update the forming candle on every timeframe
            for (tf in listOf("M1", "M5", "M15", "M30", "H1", "H4", "D1")) {
                val list = candleCache["${sim.symbol}:$tf"] ?: continue
                val last = list.last()
                val upd = last.copy(close = q.bid, high = maxOf(last.high, q.ask), low = minOf(last.low, q.bid))
                list[list.size - 1] = upd
            }
        }
        recomputeEquity()
        _symbols.value = buildSymbols()
        _positions.value = positions.map { toPositionOut(it) }
        val curve = _equityCurve.value.toMutableList()
        curve.add(Instant.now() to _equity.value)
        if (curve.size > 240) curve.removeAt(0)
        _equityCurve.value = curve
    }

    private fun buildSymbols(): List<SymbolOut> = sims.map { sim ->
        val q = quotes[sim.symbol]!!
        SymbolOut(
            symbol = sim.symbol,
            bid = q.bid,
            ask = q.ask,
            digits = sim.digits,
            last_price = q.bid,
            last_change = roundTo(q.bid - q.open, sim.digits),
            last_change_percent = roundTo(q.changePct, 4),
            last_time = Instant.now().epochSecond,
            timeframes = listOf("M1", "M5", "M15", "M30", "H1", "H4", "D1"),
        )
    }

    override fun symbolInfo(symbol: String): SymbolOut? = _symbols.value.firstOrNull { it.symbol == symbol }

    override fun candles(symbol: String, timeframe: String, limit: Int): List<CandleOut> {
        val list = candleCache["$symbol:$timeframe"] ?: emptyList()
        return list.takeLast(limit)
    }

    private fun generateHistory(sim: Sim, tf: String, n: Int): MutableList<CandleOut> {
        val step = tfStep(tf)
        val now = Instant.now().epochSecond
        val start = now - step * n
        var price = sim.base
        val out = ArrayList<CandleOut>(n)
        for (i in 0 until n) {
            val o = price
            var h = o
            var l = o
            repeat(8) {
                price += (rng.nextDouble() - 0.5) * 2 * sim.vol * 3
                h = maxOf(h, price); l = minOf(l, price)
            }
            val c = price
            out.add(
                CandleOut(
                    symbol = sim.symbol, timeframe = tf, time = start + i * step,
                    open = roundTo(o, sim.digits), high = roundTo(h, sim.digits), low = roundTo(l, sim.digits), close = roundTo(c, sim.digits),
                    tick_volume = (80 + rng.nextInt(200)).toLong(),
                ),
            )
            price = c
        }
        return out
    }

    private fun tfStep(tf: String): Long = when (tf) {
        "M1" -> 60; "M5" -> 300; "M15" -> 900; "M30" -> 1800
        "H1" -> 3600; "H4" -> 14400; "D1" -> 86400; else -> 900
    }

    // ---------------------------------------------------------------- trading
    /** Fill a market order at the current simulated price. Returns a CommandOut-like map. */
    override fun placeOrder(symbol: String, side: String, volume: Double, sl: Double?, tp: Double?): Boolean {
        val q = quotes[symbol] ?: return false
        val price = if (side == "buy") q.ask else q.bid
        val ticket = ticketSeq.incrementAndGet()
        positions.add(Pos(ticket, symbol, side, volume, price, sl ?: 0.0, tp ?: 0.0, Instant.now()))
        // Opening deal
        deals.add(newDeal(symbol, side, "in", volume, price))
        _positions.value = positions.map { toPositionOut(it) }
        _deals.value = deals.sortedByDescending { it.occurred_at }
        recomputeEquity()
        return true
    }

    override fun closePosition(ticket: Long): Boolean {
        val idx = positions.indexOfFirst { it.ticket == ticket }
        if (idx < 0) return false
        val p = positions.removeAt(idx)
        val q = quotes[p.symbol] ?: return false
        val price = if (p.side == "buy") q.bid else q.ask
        deals.add(newDeal(p.symbol, opposite(p.side), "out", p.volume, price))
        _positions.value = positions.map { toPositionOut(it) }
        _deals.value = deals.sortedByDescending { it.occurred_at }
        recomputeEquity()
        return true
    }

    override fun modifyPosition(ticket: Long, sl: Double?, tp: Double?): Boolean {
        val p = positions.firstOrNull { it.ticket == ticket } ?: return false
        if (sl != null) p.sl = sl
        if (tp != null) p.tp = tp
        _positions.value = positions.map { toPositionOut(it) }
        return true
    }

    private fun opposite(side: String) = if (side == "buy") "sell" else "buy"

    private fun newDeal(symbol: String, side: String, entry: String, volume: Double, price: Double): DealOut {
        val profit = if (entry == "out") {
            val open = deals.lastOrNull { it.symbol == symbol && it.entry == "in" }?.price ?: price
            val dir = if (side == "buy") 1 else -1
            roundTo((price - open) * dir * volume * 100_000, 2) // rough demo P/L
        } else 0.0
        return DealOut(
            id = "demo-deal-${dealSeq.incrementAndGet()}",
            account_id = "demo-account",
            deal_ticket = dealSeq.get(),
            order_ticket = dealSeq.get(),
            symbol = symbol,
            side = side,
            entry = entry,
            volume = volume,
            price = price,
            profit = profit,
            commission = roundTo(-volume * 7.0, 2),
            swap = 0.0,
            balance = 0.0,
            net_profit = roundTo(profit - volume * 7.0, 2),
            magic = 0,
            comment = "demo",
            reason = "simulated",
            occurred_at = Instant.now().toString(),
        )
    }

    private fun toPositionOut(p: Pos): PositionOut {
        val q = quotes[p.symbol]!!
        val cur = if (p.side == "buy") q.bid else q.ask
        val dir = if (p.side == "buy") 1 else -1
        val profit = roundTo((cur - p.openPrice) * dir * p.volume * 100_000, 2)
        return PositionOut(
            id = "demo-pos-${p.ticket}", account_id = "demo-account", ticket = p.ticket, symbol = p.symbol, side = p.side,
            volume = p.volume, open_price = p.openPrice, current_price = cur, sl = p.sl, tp = p.tp,
            profit = profit, swap = 0.0, commission = 0.0, net_profit = profit, magic = 0,
            comment = "demo", opened_at = p.openedAt.toString(), updated_at = Instant.now().toString(),
        )
    }

    private fun recomputeEquity() {
        val floating = positions.sumOf { p ->
            val q = quotes[p.symbol] ?: return@sumOf 0.0
            val cur = if (p.side == "buy") q.bid else q.ask
            val dir = if (p.side == "buy") 1 else -1
            (cur - p.openPrice) * dir * p.volume * 100_000
        }
        _balance.value = balance
        _equity.value = roundTo(balance + floating, 2)
    }

    override fun dayPnl(): Double = deals.filter { it.entry == "out" }.sumOf { it.net_profit }

    private fun roundTo(v: Double, digits: Int): Double {
        val f = 10.0.pow(digits)
        return round(v * f) / f
    }
}
