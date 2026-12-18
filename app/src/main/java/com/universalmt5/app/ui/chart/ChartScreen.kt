package com.universalmt5.app.ui.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.CandleOut
import com.universalmt5.app.data.model.OrderRequest
import com.universalmt5.app.data.model.SymbolInfoOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.domain.RiskCalculator
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.CandleChart
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.NumberField
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.SegmentedButtons
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.components.pnlTone
import com.universalmt5.app.ui.theme.UmtColors
import kotlin.math.pow
import kotlinx.coroutines.flow.first

class ChartViewModel(private val container: AppContainer) : BaseViewModel() {
    val demo = container.demoMode
    val candles = mutableStateOf<List<CandleOut>>(emptyList())
    val info = mutableStateOf<SymbolInfoOut?>(null)
    val timeframe = mutableStateOf("M15")
    val loading = mutableStateOf(false)
    val orderBusy = mutableStateOf(false)
    val connected = mutableStateOf(false)
    // Live quote source: the simulator ticks in demo mode, the EA feed otherwise.
    val quoteSource = if (demo) container.demo.symbols else container.market.symbols

    fun load(symbol: String) {
        loading.value = candles.value.isEmpty()
        safeRun(onSuccess = { loading.value = false }) {
            if (demo) {
                val sym = container.demo.symbolInfo(symbol)
                info.value = sym?.let { toInfo(it) }
                candles.value = container.demo.candles(symbol, timeframe.value, limit = 240)
                connected.value = !container.demo.isSimulated
            } else {
                runCatching { container.market.refreshSymbols() }
                info.value = runCatching { container.market.symbolInfo(symbol) }.getOrNull()
                candles.value = container.market.candles(symbol, timeframe.value, limit = 240, allowCache = false)
                container.accounts.refresh()
                val online = container.accounts.accounts.first().any { it.status == "online" }
                connected.value = online
            }
        }
    }

    fun setTimeframe(symbol: String, tf: String) {
        timeframe.value = tf
        load(symbol)
    }

    private fun toInfo(sym: com.universalmt5.app.data.model.SymbolOut): SymbolInfoOut {
        val point = 10.0.pow(-sym.digits)
        return SymbolInfoOut(
            symbol = sym.symbol, description = sym.symbol, digits = sym.digits, point = point,
            tick_size = point, tick_value = 1.0, lot_step = 0.01, min_lot = 0.01, max_lot = 50.0,
            contract_size = 100000.0, bid = sym.bid, ask = sym.ask,
        )
    }

    /** One-tap market order from the chart (like MT5's Buy/Sell buttons). */
    fun quickOrder(symbol: String, side: String, volume: Double, slPoints: Double?, tpPoints: Double?) {
        if (demo) {
            val inf = info.value
            var sl: Double? = null
            var tp: Double? = null
            if (inf != null) {
                val entry = if (side == "buy") inf.ask else inf.bid
                sl = slPoints?.let { RiskCalculator.priceFromPoints(entry, it, inf.point, up = side == "sell") }
                tp = tpPoints?.let { RiskCalculator.priceFromPoints(entry, it, inf.point, up = side == "buy") }
            }
            container.demo.placeOrder(symbol, side, volume, sl, tp)
            emitMessage("Simulated order filled (demo feed).", isError = false)
            load(symbol)
            return
        }
        val accountId = container.session.activeAccount.value?.accountId ?: return
        orderBusy.value = true
        safeRun(onSuccess = { orderBusy.value = false }) {
            val inf = info.value
            var sl: Double? = null
            var tp: Double? = null
            if (inf != null) {
                val entry = if (side == "buy") inf.ask else inf.bid
                val up = side == "sell"
                sl = slPoints?.let { RiskCalculator.priceFromPoints(entry, it, inf.point, up = up) }
                tp = tpPoints?.let { RiskCalculator.priceFromPoints(entry, it, inf.point, up = !up) }
            }
            container.trading.placeOrder(
                OrderRequest(account_id = accountId, symbol = symbol, side = side, volume = volume, sl = sl, tp = tp),
            )
            emitMessage("Order sent to the broker via your Expert Advisor.", isError = false)
            load(symbol)
        }
    }
}

@Composable
fun ChartScreen(container: AppContainer, nav: NavController, symbol: String) {
    val vm: ChartViewModel = viewModel(factory = containerFactory(container) { ChartViewModel(it) })
    val candles by vm.candles
    val info by vm.info
    val timeframe by vm.timeframe
    val loading by vm.loading
    val connected by vm.connected
    val message by vm.message.collectAsState()

    var lots by remember { mutableStateOf("0.01") }
    var volume by remember { mutableStateOf("0.20") }
    var slPoints by remember { mutableStateOf("") }
    var tpPoints by remember { mutableStateOf("") }

    LaunchedEffect(symbol) { vm.load(symbol) }

    val quoteList by vm.quoteSource.collectAsState()
    val quote = quoteList.firstOrNull { it.symbol == symbol }
    val digits = quote?.digits ?: info?.digits ?: 5
    val bid = quote?.bid ?: info?.bid ?: 0.0
    val ask = quote?.ask ?: info?.ask ?: 0.0
    val point = info?.point ?: 10.0.pow(-digits)
    val spread = if (point > 0) ((ask - bid) / point).toInt() else 0

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") }
            Text(symbol, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.weight(1f))
            StatusBadge(
                if (connected) container.demo.label else "No connection",
                if (connected) Tone.Positive else Tone.Neutral,
            )
        }

        // MT5's signature one-tap SELL / BUY panel with a volume stepper.
        Spacer(Modifier.height(8.dp))
        SellBuyPanel(
            sellLabel = "SELL " + Formatters.price(bid, digits),
            buyLabel = "BUY " + Formatters.price(ask, digits),
            volume = volume,
            onVolume = { volume = it },
            enabled = !vm.orderBusy.value && connected,
            onSell = { vm.quickOrder(symbol, "sell", volume.toDoubleOrNull() ?: 0.20, null, null) },
            onBuy = { vm.quickOrder(symbol, "buy", volume.toDoubleOrNull() ?: 0.20, null, null) },
        )

        if (message != null) {
            Spacer(Modifier.height(8.dp))
            ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive)
        }

        // Live bid/ask + spread (MT5 quote header)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuoteBox("BID", Formatters.price(bid, digits), UmtColors.Loss, Modifier.weight(1f))
            QuoteBox("ASK", Formatters.price(ask, digits), UmtColors.Profit, Modifier.weight(1f))
            QuoteBox("SPREAD", "$spread", UmtColors.TextSecondary, Modifier.weight(1f))
        }

        // Timeframe selector
        Spacer(Modifier.height(12.dp))
        val tfs = listOf("M1", "M5", "M15", "M30", "H1", "H4", "D1")
        SegmentedButtons(tfs, selected = tfs.indexOf(timeframe).coerceAtLeast(0), onSelect = { vm.setTimeframe(symbol, tfs[it]) })

        // Candlestick chart
        Spacer(Modifier.height(12.dp))
        UmtCard {
            Overline("PRICE CHART · $timeframe")
            Spacer(Modifier.height(8.dp))
            if (candles.isEmpty()) {
                Text(
                    if (loading) "Loading chart data…" else "No candle data yet. Connect your EA to stream $symbol prices.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                CandleChart(candles = candles, digits = digits, modifier = Modifier.fillMaxWidth())
            }
        }

        // One-tap trade (MT5 Buy/Sell)
        Spacer(Modifier.height(12.dp))
        UmtCard {
            Overline("QUICK TRADE")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NumberField(lots, { lots = it }, "Volume (lots)", modifier = Modifier.weight(1f))
                NumberField(slPoints, { slPoints = it }, "SL (points)", modifier = Modifier.weight(1f))
                NumberField(tpPoints, { tpPoints = it }, "TP (points)", modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TradeButton(
                    label = "SELL ${Formatters.price(bid, digits)}",
                    color = UmtColors.Loss,
                    icon = Icons.Filled.TrendingDown,
                    enabled = !vm.orderBusy.value && connected,
                    modifier = Modifier.weight(1f),
                ) { vm.quickOrder(symbol, "sell", lots.toDoubleOrNull() ?: 0.01, slPoints.toDoubleOrNull(), tpPoints.toDoubleOrNull()) }
                TradeButton(
                    label = "BUY ${Formatters.price(ask, digits)}",
                    color = UmtColors.Profit,
                    icon = Icons.Filled.TrendingUp,
                    enabled = !vm.orderBusy.value && connected,
                    modifier = Modifier.weight(1f),
                ) { vm.quickOrder(symbol, "buy", lots.toDoubleOrNull() ?: 0.01, slPoints.toDoubleOrNull(), tpPoints.toDoubleOrNull()) }
            }
            if (!connected) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Connect your Expert Advisor to trade live broker prices.",
                    style = MaterialTheme.typography.bodySmall,
                    color = UmtColors.Warning,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun QuoteBox(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(UmtColors.SurfaceHigh).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Overline(label)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = color, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun TradeButton(
    label: String,
    color: Color,
    icon: ImageVector,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    androidx.compose.material3.Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.width(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun SellBuyPanel(
    sellLabel: String,
    buyLabel: String,
    volume: String,
    onVolume: (String) -> Unit,
    enabled: Boolean,
    onSell: () -> Unit,
    onBuy: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
        // SELL
        androidx.compose.material3.Button(
            onClick = onSell,
            enabled = enabled,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            shape = RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = UmtColors.Loss, contentColor = Color.White),
        ) {
            Text(sellLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
        // Volume stepper
        Row(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(UmtColors.SurfaceHighest),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            IconButton(onClick = { onVolume(step(volume, -1)) }) { Text("▾", color = UmtColors.TextSecondary) }
            Text(volume, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            IconButton(onClick = { onVolume(step(volume, +1)) }) { Text("▴", color = UmtColors.TextSecondary) }
        }
        // BUY
        androidx.compose.material3.Button(
            onClick = onBuy,
            enabled = enabled,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            shape = RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = UmtColors.Profit, contentColor = Color.White),
        ) {
            Text(buyLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

private fun step(volume: String, dir: Int): String {
    val v = volume.toDoubleOrNull() ?: 0.20
    return String.format(java.util.Locale.US, "%.2f", (v + dir * 0.01).coerceAtLeast(0.01))
}
