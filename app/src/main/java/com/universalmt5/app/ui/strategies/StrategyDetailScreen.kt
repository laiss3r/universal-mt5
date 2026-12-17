package com.universalmt5.app.ui.strategies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.universalmt5.app.data.model.BacktestResult
import com.universalmt5.app.data.model.StrategyOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.domain.TimeFormat
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ConfirmDialog
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.InfoRow
import com.universalmt5.app.ui.components.LoadingState
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.PnlText
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.SecondaryButton
import com.universalmt5.app.ui.components.SectionHeader
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors

class StrategyDetailViewModel(private val container: AppContainer) : BaseViewModel() {
    val strategy = androidx.compose.runtime.mutableStateOf<StrategyOut?>(null)
    val backtest = androidx.compose.runtime.mutableStateOf<BacktestResult?>(null)
    val busy = androidx.compose.runtime.mutableStateOf(false)

    fun load(id: String) {
        safeRun { strategy.value = container.strategies.get(id) }
    }

    fun backtest(id: String, symbol: String?) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            backtest.value = container.strategies.backtest(id, symbol)
        }
    }

    fun delete(id: String) {
        safeRun {
            container.strategies.delete(id)
            emitMessage("Strategy deleted.", isError = false)
        }
    }
}

@Composable
fun StrategyDetailScreen(container: AppContainer, nav: NavController, strategyId: String) {
    val vm: StrategyDetailViewModel = viewModel(factory = containerFactory(container) { StrategyDetailViewModel(it) })
    val strategy by vm.strategy
    val backtest by vm.backtest
    val message by vm.message.collectAsState()
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(strategyId) { vm.load(strategyId) }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete strategy?",
            message = "This removes the strategy and its configuration. Open positions are not affected.",
            confirmLabel = "Delete",
            onConfirm = { vm.delete(strategyId); nav.popBackStack() },
            onDismiss = { confirmDelete = false },
        )
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { nav.popBackStack() }) { Text("Back", color = UmtColors.BrandSoft) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { nav.navigate(Routes.strategyForm(strategyId = strategyId)) }) { Text("Edit", color = UmtColors.BrandSoft) }
            }
        }
        if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }
        if (strategy == null) {
            item { LoadingState(label = "Loading strategy…") }
        } else {
            val s = strategy!!
            item {
                UmtCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text("${s.strategy_type.replace('_', ' ').replaceFirstChar { it.uppercase() }} · ${s.timeframe}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusBadge(if (s.is_active) "Active" else "Paused", if (s.is_active) Tone.Positive else Tone.Neutral)
                    }
                    Spacer(Modifier.height(12.dp))
                    InfoRow("Mode", s.mode.replaceFirstChar { it.uppercase() })
                    InfoRow("Symbols", s.symbols.joinToString(", "))
                    InfoRow("Last evaluated", TimeFormat.relative(s.last_evaluated_at))
                }
            }

            item {
                UmtCard {
                    SectionHeader("Last signal", subtitle = "Generated from synchronized candles")
                    Spacer(Modifier.height(8.dp))
                    if (s.last_signal == null) {
                        Text("No signal yet. The strategy evaluates when the EA streams fresh candles.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val sig = s.last_signal!!
                        val side = (sig["side"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "?"
                        StatusBadge(side.uppercase(), if (side == "buy") Tone.Positive else Tone.Negative)
                        Spacer(Modifier.height(8.dp))
                        InfoRow("Reason", (sig["reason"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "—")
                        InfoRow("Confidence", Formatters.percent((sig["confidence"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0))
                    }
                }
            }

            item {
                UmtCard {
                    SectionHeader("Backtest", subtitle = "Simulated on the candles your EA has streamed")
                    Spacer(Modifier.height(12.dp))
                    SecondaryButton("Run backtest", onClick = { vm.backtest(strategyId, s.symbols.firstOrNull()) })
                    backtest?.let { bt ->
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) { Overline("TRADES"); Text(bt.trades.toString(), style = MaterialTheme.typography.titleMedium) }
                            Column(Modifier.weight(1f)) { Overline("WIN RATE"); Text(Formatters.percent(bt.win_rate, 1), style = MaterialTheme.typography.titleMedium) }
                            Column(Modifier.weight(1f)) { Overline("NET"); PnlText(bt.net_profit, style = MaterialTheme.typography.titleMedium) }
                        }
                        Spacer(Modifier.height(8.dp))
                        InfoRow("Profit factor", Formatters.price(bt.profit_factor))
                        InfoRow("Max drawdown", Formatters.percent(bt.max_drawdown_percent))
                        InfoRow("Bars tested", bt.bars.toString())
                    }
                }
            }

            item {
                UmtCard {
                    SectionHeader("Danger zone")
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Delete strategy", onClick = { confirmDelete = true })
                }
            }
        }
    }
}
