package com.universalmt5.app.ui.trading

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.DealOut
import com.universalmt5.app.data.model.HistorySummary
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.domain.TimeFormat
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.EmptyState
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.InfoRow
import com.universalmt5.app.ui.components.LoadingState
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.PnlText
import com.universalmt5.app.ui.components.SectionHeader
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.theme.UmtColors

class HistoryViewModel(private val container: AppContainer) : BaseViewModel() {
    val deals = androidx.compose.runtime.mutableStateOf<List<DealOut>>(emptyList())
    val summary = androidx.compose.runtime.mutableStateOf<HistorySummary?>(null)
    val loading = androidx.compose.runtime.mutableStateOf(false)

    fun load() {
        if (container.demoMode) {
            deals.value = container.demo.closedDeals.value
            loading.value = false
            return
        }
        loading.value = true
        safeRun(onSuccess = { loading.value = false }) {
            container.trading.refreshDeals()
            summary.value = container.trading.historySummary(null)
        }
    }
}

@Composable
fun HistoryScreen(container: AppContainer, nav: NavController) {
    val vm: HistoryViewModel = viewModel(factory = containerFactory(container) { HistoryViewModel(it) })
    val summary by vm.summary
    val message by vm.message.collectAsState()

    LaunchedEffect(Unit) { vm.load() }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { nav.popBackStack() }) { Text("Back", color = UmtColors.BrandSoft) }
                Spacer(Modifier.weight(1f))
            }
            Text("Trade history", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        }
        if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }
        summary?.let { s ->
            item {
                UmtCard {
                    Overline("PERFORMANCE")
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) { Overline("NET PROFIT"); PnlText(s.net_profit, style = MaterialTheme.typography.titleMedium) }
                        Column(Modifier.weight(1f)) { Overline("WIN RATE"); Text(Formatters.percent(s.win_rate, 1), style = MaterialTheme.typography.titleMedium) }
                        Column(Modifier.weight(1f)) { Overline("PROFIT FACTOR"); Text(Formatters.price(s.profit_factor), style = MaterialTheme.typography.titleMedium) }
                    }
                    Spacer(Modifier.height(12.dp))
                    InfoRow("Closed trades", s.closed_trades.toString())
                    InfoRow("Gross profit", Formatters.money(s.gross_profit), valueColor = UmtColors.Profit)
                    InfoRow("Gross loss", Formatters.money(s.gross_loss), valueColor = UmtColors.Loss)
                    InfoRow("Commission", Formatters.money(s.commission))
                    InfoRow("Swap", Formatters.money(s.swap))
                }
            }
        }
        item { SectionHeader("Closed deals", subtitle = "Newest first") }
        if (vm.deals.value.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Filled.History,
                    title = "No closed deals yet",
                    message = "Deals appear here once your EA reports closed trades.",
                )
            }
        } else {
            items(vm.deals.value) { deal -> DealRow(deal) }
        }
    }
}

@Composable
private fun DealRow(deal: DealOut) {
    UmtCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(deal.symbol, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(8.dp))
                    StatusBadge(deal.side.uppercase(), if (deal.side == "buy") Tone.Positive else Tone.Negative)
                }
                Text("${Formatters.lots(deal.volume)} @ ${Formatters.price(deal.price)} · ${TimeFormat.dateTime(deal.occurred_at)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                PnlText(deal.net_profit, style = MaterialTheme.typography.titleSmall)
                Text("deal ${deal.deal_ticket}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

