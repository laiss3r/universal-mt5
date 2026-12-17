package com.universalmt5.app.ui.ai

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.AnalysisResult
import com.universalmt5.app.data.model.UserOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.domain.TimeFormat
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.InfoRow
import com.universalmt5.app.ui.components.LoadingState
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.SectionHeader
import com.universalmt5.app.ui.components.SegmentedButtons
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.components.UmtTextField
import com.universalmt5.app.ui.theme.UmtColors

class AiViewModel(private val container: AppContainer) : BaseViewModel() {
    val result = androidx.compose.runtime.mutableStateOf<AnalysisResult?>(null)
    val history = container.ai.history
    val busy = androidx.compose.runtime.mutableStateOf(false)

    fun loadHistory() {
        safeRun { container.ai.clearCache() }
    }

    fun analyze(symbol: String, timeframe: String, question: String) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            val accountId = container.session.user.value?.active_account_id
            result.value = container.ai.analyze(
                com.universalmt5.app.data.model.AnalysisRequest(
                    symbol = symbol.uppercase(),
                    timeframe = timeframe,
                    account_id = accountId,
                    question = question,
                ),
            )
        }
    }
}

@Composable
fun AiScreen(container: AppContainer, user: UserOut, nav: NavController) {
    val vm: AiViewModel = viewModel(factory = containerFactory(container) { AiViewModel(it) })
    val result by vm.result
    val message by vm.message.collectAsState()

    var symbol by remember { mutableStateOf("EURUSD") }
    var timeframe by remember { mutableStateOf("M15") }
    var question by remember { mutableStateOf("") }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
    ) {
        item {
            Text("AI assistant", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            Text("Market analysis and explanations. The AI never places, modifies or closes trades.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }

        item {
            UmtCard {
                Text("Symbol", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val symbols = listOf("EURUSD", "GBPUSD", "XAUUSD", "US30")
                SegmentedButtons(symbols, selected = symbols.indexOf(symbol).coerceAtLeast(0), onSelect = { symbol = symbols[it] })
                Spacer(Modifier.height(12.dp))
                Text("Timeframe", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val tfs = listOf("M15", "H1", "H4", "D1")
                SegmentedButtons(tfs, selected = tfs.indexOf(timeframe).coerceAtLeast(0), onSelect = { timeframe = tfs[it] })
                Spacer(Modifier.height(12.dp))
                UmtTextField(question, { question = it }, "Optional question (e.g. What is the trend?)")
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Analyze market", onClick = { vm.analyze(symbol, timeframe, question) }, loading = vm.busy.value)
            }
        }

        if (vm.busy.value && result == null) {
            item { LoadingState(label = "Analyzing market data…") }
        }

        result?.let { r -> item { AnalysisCard(r) } }
    }
}

@Composable
private fun AnalysisCard(r: AnalysisResult) {
    UmtCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = UmtColors.Brand)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("${r.symbol} · ${r.timeframe}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text("${r.provider} · ${TimeFormat.relative(r.generated_at)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusBadge("Trend: ${r.trend}", when (r.trend) { "up" -> Tone.Positive; "down" -> Tone.Negative; else -> Tone.Neutral })
            StatusBadge("Mom: ${r.momentum}", when (r.momentum) { "bullish" -> Tone.Positive; "bearish" -> Tone.Negative; else -> Tone.Info })
            StatusBadge("Vol: ${r.volatility}", if (r.volatility == "high") Tone.Warning else Tone.Neutral)
        }
        Spacer(Modifier.height(12.dp))
        Text(r.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)

        Spacer(Modifier.height(16.dp))
        Overline("INDICATORS")
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) { Overline("RSI 14"); Text(r.indicators.rsi14?.let { Formatters.percent(it, 1) } ?: "—", style = MaterialTheme.typography.titleSmall) }
            Column(Modifier.weight(1f)) { Overline("ATR 14"); Text(r.indicators.atr14?.let { Formatters.price(it) } ?: "—", style = MaterialTheme.typography.titleSmall) }
            Column(Modifier.weight(1f)) { Overline("MACD HIST"); Text(r.indicators.macd_hist?.let { Formatters.price(it) } ?: "—", style = MaterialTheme.typography.titleSmall) }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) { Overline("SMA 20"); Text(r.indicators.sma20?.let { Formatters.price(it) } ?: "—", style = MaterialTheme.typography.titleSmall) }
            Column(Modifier.weight(1f)) { Overline("SMA 50"); Text(r.indicators.sma50?.let { Formatters.price(it) } ?: "—", style = MaterialTheme.typography.titleSmall) }
            Column(Modifier.weight(1f)) { Overline("CLOSE"); Text(Formatters.price(r.indicators.close), style = MaterialTheme.typography.titleSmall) }
        }

        if (r.signal_explanations.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Overline("WHAT THE CHART SAYS")
            Spacer(Modifier.height(6.dp))
            r.signal_explanations.forEach { line -> BulletLine(line) }
        }

        if (r.strategy_recommendations.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Overline("STRATEGY IDEAS")
            Spacer(Modifier.height(6.dp))
            r.strategy_recommendations.forEach { line -> BulletLine(line) }
        }

        if (r.risk_analysis.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Overline("RISK NOTES", color = UmtColors.Warning)
            Spacer(Modifier.height(6.dp))
            r.risk_analysis.forEach { line -> BulletLine(line, color = UmtColors.Warning) }
        }

        r.performance_summary?.let { perf ->
            Spacer(Modifier.height(12.dp))
            Text(perf, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Spacer(Modifier.height(16.dp))
        Text(r.disclaimer, style = MaterialTheme.typography.bodySmall, color = UmtColors.TextMuted)
    }
}

@Composable
private fun BulletLine(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text("•", color = UmtColors.Brand, modifier = Modifier.padding(end = 8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}
