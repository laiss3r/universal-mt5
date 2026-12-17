package com.universalmt5.app.ui.strategies

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.StrategyOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.EmptyState
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.components.UmtSwitch
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors

class StrategiesViewModel(private val container: AppContainer) : BaseViewModel() {
    val strategies = container.strategies.strategies
    val loading = androidx.compose.runtime.mutableStateOf(false)

    fun load() {
        loading.value = true
        safeRun(onSuccess = { loading.value = false }) {
            container.strategies.refresh()
            runCatching { container.strategies.refreshTypes() }
        }
    }

    fun setActive(id: String, active: Boolean) {
        safeRun {
            if (active) container.strategies.activate(id) else container.strategies.deactivate(id)
        }
    }
}

@Composable
fun StrategiesScreen(container: AppContainer, nav: NavController) {
    val vm: StrategiesViewModel = viewModel(factory = containerFactory(container) { StrategiesViewModel(it) })
    val strategies by vm.strategies.collectAsState(initial = emptyList())
    val message by vm.message.collectAsState()

    LaunchedEffect(Unit) { vm.load() }

    Scaffold(
        containerColor = UmtColors.Background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { nav.navigate(Routes.strategyForm()) },
                containerColor = UmtColors.Brand,
                contentColor = Color.White,
                shape = RoundedCornerShape(16.dp),
            ) { Icon(Icons.Filled.Add, contentDescription = "New strategy") }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
        ) {
            item {
                Text("Trading strategies", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                Text("Signals are routed through your risk profile before any order is sent.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }
            if (strategies.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Filled.Insights,
                        title = "No strategies yet",
                        message = "Create a strategy to automate entries. Start in shadow mode to observe signals without trading.",
                        actionLabel = "New strategy",
                        onAction = { nav.navigate(Routes.strategyForm()) },
                    )
                }
            }
            items(strategies) { strat ->
                StrategyRow(strat, onClick = { nav.navigate(Routes.strategyDetail(strat.id)) }, onToggle = { vm.setActive(strat.id, it) })
            }
        }
    }
}

@Composable
private fun StrategyRow(strat: StrategyOut, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    UmtCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(strat.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text("${strat.strategy_type.replace('_', ' ').replaceFirstChar { it.uppercase() }} · ${strat.timeframe}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(strat.symbols.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            UmtSwitch(checked = strat.is_active, onCheckedChange = onToggle)
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val modeTone = when (strat.mode) {
                "shadow" -> Tone.Info
                "demo" -> Tone.Brand
                else -> Tone.Negative
            }
            StatusBadge(strat.mode.replaceFirstChar { it.uppercase() }, modeTone)
            if (strat.is_active) StatusBadge("Active", Tone.Positive) else StatusBadge("Paused", Tone.Neutral)
            Spacer(Modifier.weight(1f))
            val signal = strat.last_signal?.let { (it["side"] as? kotlinx.serialization.json.JsonPrimitive)?.content }
            if (signal != null) {
                StatusBadge("Last: ${signal.uppercase()}", if (signal == "buy") Tone.Positive else Tone.Negative)
            }
        }
    }
}
