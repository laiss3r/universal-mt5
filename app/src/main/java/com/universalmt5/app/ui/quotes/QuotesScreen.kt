package com.universalmt5.app.ui.quotes

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.SymbolOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.EmptyState
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.SectionHeader
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.components.color
import com.universalmt5.app.ui.components.pnlTone
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors
import kotlinx.coroutines.flow.first

class QuotesViewModel(private val container: AppContainer) : BaseViewModel() {
    // In demo mode the built-in simulator drives live-ticking quotes; otherwise the EA<->broker feed.
    val demo = container.demoMode
    val symbols = if (demo) container.demo.symbols else container.market.symbols
    val loading = androidx.compose.runtime.mutableStateOf(false)
    val connected = androidx.compose.runtime.mutableStateOf(false)

    val feedLabel = container.demo.label
    val feedSimulated = container.demo.isSimulated

    fun load() {
        if (demo) { connected.value = !feedSimulated; return }
        loading.value = true
        safeRun(onSuccess = { loading.value = false }) {
            container.market.refreshSymbols()
            val online = container.accounts.accounts.first().any { it.status == "online" }
            connected.value = online
        }
    }
}

/**
 * MT5-style market watch: live Bid / Ask / Spread with daily change, fed by the EA↔broker
 * connection. Tapping a symbol opens its chart.
 */
@Composable
fun QuotesScreen(container: AppContainer, nav: NavController) {
    val vm: QuotesViewModel = viewModel(factory = containerFactory(container) { QuotesViewModel(it) })
    val symbols by vm.symbols.collectAsState()
    val connected by vm.connected
    val message by vm.message.collectAsState()

    LaunchedEffect(Unit) { vm.load() }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Quotes", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                    Text("Live broker prices", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusBadge(
                    if (vm.demo) vm.feedLabel else if (connected) "Connected" else "Offline",
                    if (vm.demo) (if (vm.feedSimulated) Tone.Info else Tone.Positive) else if (connected) Tone.Positive else Tone.Neutral,
                )
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { vm.load() }) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
            }
        }
        if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }

        // Unmissable entry point to the free MT5 connection flow when no broker is linked yet.
        if (!connected) {
            item {
                UmtCard(onClick = { nav.navigate(Routes.CONNECT) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Link, contentDescription = null, tint = UmtColors.Info)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Connect to MT5", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                "Log in with your broker account — free, no subscriptions",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (symbols.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Filled.CandlestickChart,
                    title = "No quotes yet",
                    message = "Connect your Expert Advisor to stream live broker prices for your symbols.",
                )
            }
        }

        item {
            // Column header row (MT5 quotes header)
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Overline("SYMBOL", modifier = Modifier.weight(1f))
                Overline("BID")
                Spacer(Modifier.width(18.dp))
                Overline("ASK")
                Spacer(Modifier.width(18.dp))
                Overline("SPREAD")
            }
        }

        items(symbols) { sym -> QuoteRow(sym) { nav.navigate(Routes.chart(sym.symbol)) } }
    }
}

@Composable
private fun QuoteRow(sym: SymbolOut, onOpen: () -> Unit) {
    val change = sym.last_change_percent
    val tone = pnlTone(change)
    UmtCard(onClick = onOpen, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(sym.symbol, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    Formatters.percent(change, 2, signed = true),
                    style = MaterialTheme.typography.bodySmall,
                    color = tone.color(),
                )
            }
            QuoteCol("BID", Formatters.price(sym.bid, sym.digits), UmtColors.Loss)
            Spacer(Modifier.width(18.dp))
            QuoteCol("ASK", Formatters.price(sym.ask, sym.digits), UmtColors.Profit)
            Spacer(Modifier.width(18.dp))
            QuoteCol(
                "SPREAD",
                if (sym.bid > 0 && sym.ask > 0) {
                    val point = Math.pow(10.0, -sym.digits.toDouble())
                    val spread = if (point > 0) ((sym.ask - sym.bid) / point).toInt() else 0
                    "$spread"
                } else "—",
                UmtColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun QuoteCol(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(64.dp)) {
        Overline(label)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleSmall, color = color, fontWeight = FontWeight.SemiBold)
    }
}

