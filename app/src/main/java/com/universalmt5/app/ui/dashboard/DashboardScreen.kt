package com.universalmt5.app.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.AccountOut
import com.universalmt5.app.data.model.DashboardSummary
import com.universalmt5.app.data.model.EquityPoint
import com.universalmt5.app.data.model.PositionSummary
import com.universalmt5.app.data.model.RiskStatus
import com.universalmt5.app.data.model.UserOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ConfirmDialog
import com.universalmt5.app.ui.components.EmptyState
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.LineChart
import com.universalmt5.app.ui.components.LoadingState
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.PnlText
import com.universalmt5.app.ui.components.SectionHeader
import com.universalmt5.app.ui.components.StatTile
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.components.color
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors
import kotlinx.coroutines.launch

class DashboardViewModel(private val container: AppContainer) : BaseViewModel() {
    val demo = container.demoMode
    val summary = androidx.compose.runtime.mutableStateOf<DashboardSummary?>(null)
    val loading = androidx.compose.runtime.mutableStateOf(false)
    val riskStatus = androidx.compose.runtime.mutableStateOf<RiskStatus?>(null)
    val emergencyBusy = androidx.compose.runtime.mutableStateOf(false)

    fun load(accountId: String? = null) {
        if (container.demoMode) { loadDemo(); return }
        loading.value = summary.value == null
        safeRun(onSuccess = { loading.value = false }) {
            val data = container.dashboard.load(accountId)
            summary.value = data
            val activeId = data.active_account?.id
            if (activeId != null) {
                runCatching { container.risk.status(activeId) }.onSuccess { riskStatus.value = it }
                container.trading.refreshPositions(activeId)
                container.market.refreshSymbols(activeId)
                container.accounts.refresh()
            }
        }
    }

    private fun loadDemo() {
        val d = container.demo
        summary.value = DashboardSummary(
            accounts = emptyList(),
            active_account = demoAccount(d),
            positions = PositionSummary(
                open_positions = d.openPositions.value.size,
                floating_pnl = d.openPositions.value.sumOf { it.net_profit },
                buy_count = d.openPositions.value.count { it.side == "buy" },
                sell_count = d.openPositions.value.count { it.side == "sell" },
            ),
            today_pnl = d.dayPnl(),
            equity_curve = d.equityCurve.value.map { EquityPoint(time = it.first.toString(), balance = it.second, equity = it.second) },
            active_strategies = 0,
            recent_commands = emptyList(),
            risk_status = null,
            market = d.symbols.value.map { it },
            generated_at = java.time.Instant.now().toString(),
        )
        loading.value = false
    }

    private fun demoAccount(d: com.universalmt5.app.data.MarketFeed): com.universalmt5.app.data.model.AccountOut =
        com.universalmt5.app.data.model.AccountOut(
            id = "demo", name = "Demo (simulated)", broker = "simulation", account_type = "demo",
            currency = "USD", leverage = 500, status = "online", ea_secret_hint = "",
            last_heartbeat_at = java.time.Instant.now().toString(), last_error = "", trading_enabled = true,
            balance = d.accountBalance.value, equity = d.equity.value, margin = 0.0,
            free_margin = d.equity.value, open_positions = d.openPositions.value.size,
            day_pnl = d.dayPnl(), created_at = java.time.Instant.now().toString(),
        )

    fun emergencyStop(accountId: String?, closeAll: Boolean) {
        emergencyBusy.value = true
        safeRun(onSuccess = { emergencyBusy.value = false }) {
            container.trading.emergencyStop(accountId, closeAll)
            emitMessage(if (closeAll) "Emergency stop: all positions closed and trading halted." else "Trading halted.", isError = false)
            load(accountId)
        }
    }
}

@Composable
fun DashboardScreen(container: AppContainer, user: UserOut, nav: NavController) {
    val vm: DashboardViewModel = viewModel(factory = containerFactory(container) { DashboardViewModel(it) })
    val summary by vm.summary
    val loading by vm.loading
    val riskStatus by vm.riskStatus
    val message by vm.message.collectAsState()

    LaunchedEffect(user.id) { vm.load() }

    var confirmStop by remember { mutableStateOf(false) }
    var confirmCloseAll by remember { mutableStateOf(false) }

    if (confirmStop) {
        ConfirmDialog(
            title = "Halt trading?",
            message = "New orders will be blocked on this account until you resume trading. Pending commands are cancelled.",
            confirmLabel = "Halt trading",
            onConfirm = { vm.emergencyStop(summary?.active_account?.id, closeAll = false) },
            onDismiss = { confirmStop = false },
        )
    }
    if (confirmCloseAll) {
        ConfirmDialog(
            title = "Close all and halt?",
            message = "Every open position will be closed and trading will be halted. This cannot be undone.",
            confirmLabel = "Close all positions",
            onConfirm = { vm.emergencyStop(summary?.active_account?.id, closeAll = true) },
            onDismiss = { confirmCloseAll = false },
        )
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Good to see you", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(user.display_name, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = { nav.navigate(Routes.SETTINGS) }) {
                    Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (vm.demo) {
            item {
                StatusBadge(container.demo.label, Tone.Info)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (container.demo.isSimulated) "The terminal is running on a built-in market simulator (no broker connected). Prices and trades are simulated."
                    else "Connected to a live MT5 broker through your own terminal bridge. Account, balances and trading are real.",
                    style = MaterialTheme.typography.bodySmall,
                    color = UmtColors.TextMuted,
                )
            }
        }
        if (message != null) {
            item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }
        }

        if (loading && summary == null) {
            item { LoadingState(label = "Loading your dashboard…") }
        }

        summary?.let { data ->
            item {
                EquityCard(data)
            }

            if (data.accounts.isNotEmpty()) {
                item {
                    Overline("ACCOUNTS")
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(data.accounts) { acc -> AccountChip(acc, active = acc.id == data.active_account?.id) }
                    }
                }
            }

            riskStatus?.let { risk -> item { RiskCard(risk, onResume = { vm.load(data.active_account?.id) }) } }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatTile(
                        label = "OPEN POSITIONS",
                        value = data.positions.open_positions.toString(),
                        sub = "${data.positions.buy_count} buy · ${data.positions.sell_count} sell",
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "FLOATING P/L",
                        value = Formatters.money(data.positions.floating_pnl, data.active_account?.currency ?: "USD", signed = true),
                        tone = if (data.positions.floating_pnl > 0) Tone.Positive else if (data.positions.floating_pnl < 0) Tone.Negative else Tone.Neutral,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            item {
                SectionHeader("Market watch", subtitle = "Live broker prices · tap for chart", trailing = { TextButton2("See all") { nav.navigate(Routes.QUOTES) } })
                Spacer(Modifier.height(8.dp))
                if (data.market.isEmpty()) {
                    EmptyState(
                        icon = Icons.Filled.AccountBalanceWallet,
                        title = "No market data yet",
                        message = "Connect an Expert Advisor to stream live quotes into your dashboard.",
                    )
                } else {
                    data.market.take(6).forEach { s -> MarketRow(s.symbol, s.last_price, s.digits, s.last_change_percent) { nav.navigate(Routes.chart(s.symbol)) } }
                }
            }

            item {
                SectionHeader("Recent activity", trailing = {
                    TextButton2("View all") { nav.navigate(Routes.TRADING) }
                })
                Spacer(Modifier.height(8.dp))
                if (data.recent_commands.isEmpty()) {
                    Text("No commands yet. Place your first order from the Trading tab.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    data.recent_commands.take(5).forEach { cmd -> CommandRow(cmd) }
                }
            }

            item {
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.universalmt5.app.ui.components.SecondaryButton(
                        "Halt trading",
                        onClick = { confirmStop = true },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Filled.StopCircle,
                    )
                    com.universalmt5.app.ui.components.SecondaryButton(
                        "Close all",
                        onClick = { confirmCloseAll = true },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Filled.Bolt,
                    )
                }
            }
        }
    }
}

@Composable
private fun EquityCard(data: DashboardSummary) {
    val acc = data.active_account
    val currency = acc?.currency ?: "USD"
    UmtCard {
        Overline("EQUITY")
        Spacer(Modifier.height(8.dp))
        Text(
            Formatters.money(acc?.equity ?: 0.0, currency),
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PnlText(data.today_pnl, currency = currency, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(12.dp))
            Text("today", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(16.dp))
        if (data.equity_curve.size >= 2) {
            LineChart(values = data.equity_curve.map { it.equity }, color = UmtColors.Brand, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Overline("BALANCE")
                Text(Formatters.money(acc?.balance ?: 0.0, currency), style = MaterialTheme.typography.titleMedium)
            }
            Column(Modifier.weight(1f)) {
                Overline("FREE MARGIN")
                Text(Formatters.money(acc?.free_margin ?: 0.0, currency), style = MaterialTheme.typography.titleMedium)
            }
            Column(Modifier.weight(1f)) {
                Overline("ACCOUNT")
                Text(acc?.let { it.name } ?: "—", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun AccountChip(acc: AccountOut, active: Boolean) {
    val container = if (active) UmtColors.BrandContainer else UmtColors.SurfaceHigh
    val content = if (active) UmtColors.BrandSoft else MaterialTheme.colorScheme.onSurfaceVariant
    Card(colors = CardDefaults.cardColors(containerColor = container), shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (acc.status == "online") UmtColors.Profit else UmtColors.TextMuted))
            Spacer(Modifier.width(8.dp))
            Text(acc.name, style = MaterialTheme.typography.labelMedium, color = content)
        }
    }
}

@Composable
private fun RiskCard(risk: RiskStatus, onResume: () -> Unit) {
    val tone = if (risk.limits_ok) Tone.Positive else Tone.Negative
    UmtCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionHeader("Risk status", modifier = Modifier.weight(1f))
            StatusBadge(if (risk.limits_ok) "Within limits" else "Attention", tone)
        }
        Spacer(Modifier.height(10.dp))
        RiskBar("Daily loss", risk.daily_loss_percent, risk.max_daily_loss_percent)
        Spacer(Modifier.height(8.dp))
        RiskBar("Drawdown", risk.drawdown_percent, risk.max_drawdown_percent)
        Spacer(Modifier.height(8.dp))
        RiskBar("Positions", risk.open_positions.toDouble(), risk.max_open_positions.toDouble(), asCount = true)
        if (risk.reasons.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            risk.reasons.forEach { reason ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(UmtColors.Warning))
                    Spacer(Modifier.width(8.dp))
                    Text(reason, style = MaterialTheme.typography.bodySmall, color = UmtColors.Warning)
                }
            }
        }
    }
}

@Composable
private fun RiskBar(label: String, value: Double, max: Double, asCount: Boolean = false) {
    val fraction = if (max > 0) value / max else 0.0
    val tone = when {
        fraction >= 1.0 -> Tone.Negative
        fraction >= 0.8 -> Tone.Warning
        else -> Tone.Positive
    }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (asCount) "${value.toInt()} / ${max.toInt()}" else "${Formatters.percent(value)} / ${Formatters.percent(max)}",
                style = MaterialTheme.typography.bodySmall,
                color = tone.color(),
            )
        }
        Spacer(Modifier.height(4.dp))
        com.universalmt5.app.ui.components.ProgressLine(fraction, tone)
    }
}

@Composable
private fun MarketRow(symbol: String, price: Double, digits: Int, changePercent: Double, onClick: () -> Unit) {
    val tone = if (changePercent > 0) Tone.Positive else if (changePercent < 0) Tone.Negative else Tone.Neutral
    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(symbol, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        }
        Text(Formatters.price(price, digits), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(12.dp))
        Text(Formatters.percent(changePercent, 2, signed = true), style = MaterialTheme.typography.labelMedium, color = tone.color())
    }
}

@Composable
private fun CommandRow(cmd: kotlinx.serialization.json.JsonObject) {
    val symbol = cmd["symbol"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: "?"
    val action = cmd["action"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: "?"
    val side = cmd["side"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: ""
    val status = cmd["status"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: "?"
    val tone = when (status) {
        "filled" -> Tone.Positive
        "rejected", "error" -> Tone.Negative
        "pending", "dispatched" -> Tone.Info
        else -> Tone.Neutral
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("$action ${side.uppercase()} $symbol", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(cmd["source"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StatusBadge(status.replaceFirstChar { it.uppercase() }, tone)
    }
}

@Composable
private fun TextButton2(text: String, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick) {
        Text(text, color = UmtColors.BrandSoft, style = MaterialTheme.typography.labelMedium)
    }
}
