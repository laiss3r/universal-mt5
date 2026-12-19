package com.universalmt5.app.ui.trading

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.AccountOut
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import com.universalmt5.app.data.model.PositionOut
import com.universalmt5.app.data.model.RiskProfileOut
import com.universalmt5.app.data.model.SymbolInfoOut
import com.universalmt5.app.data.model.UserOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.domain.OrderDraft
import com.universalmt5.app.domain.OrderValidator
import com.universalmt5.app.domain.RiskCalculator
import com.universalmt5.app.domain.Side
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ConfirmDialog
import com.universalmt5.app.ui.components.EmptyState
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.InfoRow
import com.universalmt5.app.ui.components.LoadingState
import com.universalmt5.app.ui.components.NumberField
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.PnlText
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.SectionHeader
import com.universalmt5.app.ui.components.SegmentedButtons
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.components.UmtTextField
import com.universalmt5.app.ui.components.color
import com.universalmt5.app.ui.components.pnlTone
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors

class TradingViewModel(private val container: AppContainer) : BaseViewModel() {
    val demo = container.demoMode
    val equity = container.demo.equity
    val balance = container.demo.accountBalance
    val positions = mutableStateOf<List<PositionOut>>(emptyList())
    val accounts = mutableStateOf<List<AccountOut>>(emptyList())
    val profile = mutableStateOf<RiskProfileOut?>(null)
    val symbols = mutableStateOf<List<com.universalmt5.app.data.model.SymbolOut>>(emptyList())
    val loading = mutableStateOf(false)
    val orderBusy = mutableStateOf(false)

    init {
        if (demo) {
            viewModelScope.launch {
                container.demo.openPositions.collect { positions.value = it }
            }
            viewModelScope.launch {
                container.demo.symbols.collect { symbols.value = it }
            }
        }
    }

    fun load() {
        if (demo) {
            positions.value = container.demo.openPositions.value
            symbols.value = container.demo.symbols.value
            return
        }
        loading.value = true
        safeRun(onSuccess = { loading.value = false }) {
            container.accounts.refresh()
            accounts.value = container.accounts.accounts.first()
            val activeId = container.session.activeAccount.value?.accountId ?: accounts.value.firstOrNull()?.id
            if (activeId != null) {
                container.trading.refreshPositions(activeId)
                container.market.refreshSymbols(activeId)
                runCatching { container.risk.profile(activeId) }.onSuccess { profile.value = it }
            }
        }
    }

    fun placeOrder(accountId: String, symbol: String, side: String, volume: Double?, slPoints: Double?, tpPoints: Double?) {
        val vol = volume ?: 0.01
        if (demo) {
            container.demo.placeOrder(symbol, side, vol, slPoints?.let { null }, tpPoints?.let { null })
            emitMessage("Simulated order filled (demo feed).", isError = false)
            return
        }
        orderBusy.value = true
        safeRun(onSuccess = { orderBusy.value = false }) {
            val spec = runCatching { container.market.symbolInfo(symbol, accountId) }.getOrNull()
            val inf = spec?.let {
                com.universalmt5.app.data.model.SymbolOut(
                    symbol = it.symbol, bid = it.bid, ask = it.ask, digits = it.digits,
                )
            }
            val draft = com.universalmt5.app.domain.OrderDraft(
                account = accounts.value.first { it.id == accountId },
                symbol = symbol,
                side = if (side == "buy") com.universalmt5.app.domain.Side.BUY else com.universalmt5.app.domain.Side.SELL,
                lots = vol,
                stopLossPoints = slPoints,
                takeProfitPoints = tpPoints,
            )
            val (sl, tp) = com.universalmt5.app.domain.OrderValidator.absolutePrices(draft, spec)
            container.trading.placeOrder(
                com.universalmt5.app.data.model.OrderRequest(
                    account_id = accountId, symbol = symbol, side = side, volume = vol, sl = sl, tp = tp,
                ),
            )
            emitMessage("Order sent to the EA for execution.", isError = false)
            load()
        }
    }

    fun closePosition(accountId: String, ticket: Long, volume: Double? = null) {
        if (demo) {
            container.demo.closePosition(ticket)
            emitMessage("Simulated close filled (demo feed).", isError = false)
            return
        }
        safeRun {
            container.trading.closePosition(com.universalmt5.app.data.model.ClosePositionRequest(accountId, ticket, volume))
            emitMessage("Close sent to the EA.", isError = false)
            load()
        }
    }

    fun modifyPosition(accountId: String, ticket: Long, sl: Double?, tp: Double?) {
        if (demo) {
            container.demo.modifyPosition(ticket, sl, tp)
            return
        }
        safeRun {
            container.trading.modifyPosition(ticket, com.universalmt5.app.data.model.ModifyPositionRequest(accountId, sl, tp))
            emitMessage("Modification sent to the EA.", isError = false)
            load()
        }
    }
}

@Composable
fun TradingScreen(container: AppContainer, user: UserOut, nav: NavController) {
    val vm: TradingViewModel = viewModel(factory = containerFactory(container) { TradingViewModel(it) })
    val positions by vm.positions
    val accounts by vm.accounts
    val profile by vm.profile
    val symbols by vm.symbols
    val message by vm.message.collectAsState()
    val balance by vm.balance.collectAsState()
    val equity by vm.equity.collectAsState()
    var tab by remember { mutableIntStateOf(1) }
    var confirmClose by remember { mutableStateOf<PositionOut?>(null) }

    LaunchedEffect(user.id) { vm.load() }

    confirmClose?.let { pos ->
        ConfirmDialog(
            title = "Close position?",
            message = "${pos.volume} lots of ${pos.symbol} (ticket ${pos.ticket}) will be closed at market by the EA.",
            confirmLabel = "Close position",
            onConfirm = { vm.closePosition(pos.account_id, pos.ticket) },
            onDismiss = { confirmClose = null },
        )
    }

    Column(Modifier.fillMaxSize()) {
        val account = accounts.firstOrNull()
        BalanceHeader(
            balance = account?.balance ?: balance,
            equity = account?.equity ?: equity,
            margin = account?.margin ?: 0.0,
            freeMargin = account?.free_margin ?: (account?.equity ?: equity),
            currency = account?.currency ?: "USD",
        )
        TabRow(
            selectedTabIndex = tab,
            containerColor = UmtColors.Background,
            contentColor = UmtColors.BrandSoft,
            indicator = { TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(it[tab])) },
        ) {
            listOf("Ticket", "Positions", "History").forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }

        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
        ) {
            if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }

            when (tab) {
                0 -> item { OrderTicket(vm, accounts, profile, symbols, onHistory = { nav.navigate(Routes.HISTORY) }) }
                1 -> {
                    if (positions.isEmpty()) {
                        item {
                            EmptyState(
                                icon = Icons.Filled.Add,
                                title = "No open positions",
                                message = "Place an order from the Ticket tab, or wait for your strategies to open one.",
                            )
                        }
                    } else {
                        items(positions) { pos -> PositionRow(pos, onClose = { confirmClose = pos }) }
                    }
                }
                else -> item { HistoryPreview(nav) }
            }
        }
    }
}

@Composable
private fun OrderTicket(
    vm: TradingViewModel,
    accounts: List<AccountOut>,
    profile: RiskProfileOut?,
    symbols: List<com.universalmt5.app.data.model.SymbolOut>,
    onHistory: () -> Unit,
) {
    val account = accounts.firstOrNull() ?: return
    var symbol by remember { mutableStateOf(symbols.firstOrNull()?.symbol ?: "EURUSD") }
    var side by remember { mutableStateOf(0) }
    var lots by remember { mutableStateOf("") }
    var slPoints by remember { mutableStateOf("") }
    var tpPoints by remember { mutableStateOf("") }

    UmtCard {
        SectionHeader("New order", subtitle = account.name)
        Spacer(Modifier.height(12.dp))
        Text("Symbol", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SegmentedButtons(
            (symbols.map { it.symbol } + "EURUSD" + "XAUUSD").distinct().take(4),
            selected = (symbols.map { it.symbol } + "EURUSD" + "XAUUSD").distinct().take(4).indexOf(symbol).coerceAtLeast(0),
            onSelect = { symbol = (symbols.map { s -> s.symbol } + "EURUSD" + "XAUUSD").distinct().take(4)[it] },
        )
        Spacer(Modifier.height(12.dp))
        Text("Side", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SegmentedButtons(listOf("BUY", "SELL"), selected = side, onSelect = { side = it })
        Spacer(Modifier.height(12.dp))
        NumberField(lots, { lots = it }, "Volume (lots) — blank for risk-based sizing", supportingText = profile?.let { "Min ${it.min_lot} · Max ${it.max_lot} · ${if (it.sizing_mode == "risk_percent") "risk ${it.risk_percent}%" else "fixed ${it.fixed_lot}"}" })
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField(slPoints, { slPoints = it }, "Stop loss (points)", modifier = Modifier.weight(1f), supportingText = "required" )
            NumberField(tpPoints, { tpPoints = it }, "Take profit (points)", modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        RiskPreview(profile, lots.toDoubleOrNull(), slPoints.toDoubleOrNull())
        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            text = if (side == 0) "Place BUY order" else "Place SELL order",
            onClick = { vm.placeOrder(account.id, symbol, if (side == 0) "buy" else "sell", lots.toDoubleOrNull(), slPoints.toDoubleOrNull(), tpPoints.toDoubleOrNull()) },
            loading = vm.orderBusy.value,
            enabled = profile != null && (slPoints.isNotBlank() || profile?.require_stop_loss != true),
        )
        TextButton(onClick = onHistory) { Text("View trade history", color = UmtColors.BrandSoft) }
    }
}

@Composable
private fun RiskPreview(profile: RiskProfileOut?, lots: Double?, slPoints: Double?) {
    if (profile == null) return
    val currency = "USD"
    Column(Modifier.fillMaxWidth().padding(12.dp)) {
        Overline("RISK PREVIEW")
        Spacer(Modifier.height(6.dp))
        val sizing = if (profile.sizing_mode == "risk_percent") "Risk ${profile.risk_percent}% of equity" else "Fixed lot ${profile.fixed_lot}"
        InfoRow("Sizing", sizing)
        if (lots != null && slPoints != null) {
            val loss = RiskCalculator.potentialLoss(lots, slPoints, 1.0)
            InfoRow("Estimated risk", Formatters.money(loss, currency), valueColor = UmtColors.Warning)
        }
        InfoRow("Max daily loss", Formatters.percent(profile.max_daily_loss_percent))
        InfoRow("Max drawdown", Formatters.percent(profile.max_drawdown_percent))
        InfoRow("Max open positions", profile.max_open_positions.toString())
    }
}

@Composable
private fun PositionRow(pos: PositionOut, onClose: () -> Unit) {
    UmtCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(pos.symbol, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(8.dp))
                    StatusBadge(pos.side.uppercase(), if (pos.side == "buy") Tone.Positive else Tone.Negative)
                }
                Text("${Formatters.lots(pos.volume)} lots @ ${Formatters.price(pos.open_price)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Ticket ${pos.ticket}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                PnlText(pos.net_profit, style = MaterialTheme.typography.titleMedium)
                Text(Formatters.price(pos.current_price), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (pos.sl > 0) Text("SL ${Formatters.price(pos.sl)}", style = MaterialTheme.typography.labelSmall, color = UmtColors.Loss)
            if (pos.tp > 0) Text("TP ${Formatters.price(pos.tp)}", style = MaterialTheme.typography.labelSmall, color = UmtColors.Profit)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close", color = UmtColors.Loss) }
        }
    }
}

@Composable
private fun HistoryPreview(nav: NavController) {
    UmtCard {
        SectionHeader("Trade history", subtitle = "Closed deals synchronized from your EA")
        Spacer(Modifier.height(12.dp))
        Text("Open the full history to review every closed deal with profit, commission and swap.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        com.universalmt5.app.ui.components.SecondaryButton("Open history", onClick = { nav.navigate(Routes.HISTORY) })
    }
}

private fun Modifier.tabIndicatorOffset(tab: androidx.compose.material3.TabPosition): Modifier = this

@Composable
private fun BalanceHeader(balance: Double, equity: Double, margin: Double, freeMargin: Double, currency: String) {
    // The MT5 account state exactly as the Trade view shows it: floating result on top, then
    // Balance / Equity / Margin / Free Margin / Margin Level (%).
    val floating = equity - balance
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            Formatters.money(floating, currency, signed = true),
            style = MaterialTheme.typography.titleLarge,
            color = pnlTone(floating).color(),
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        AccountLine("Balance:", Formatters.money(balance, currency))
        AccountLine("Equity:", Formatters.money(equity, currency))
        AccountLine("Margin:", Formatters.money(margin, currency))
        AccountLine("Free Margin:", Formatters.money(freeMargin, currency))
        AccountLine("Margin Level (%):", if (margin > 0) Formatters.percent(equity / margin * 100.0) else "—")
    }
}

@Composable
private fun AccountLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}
