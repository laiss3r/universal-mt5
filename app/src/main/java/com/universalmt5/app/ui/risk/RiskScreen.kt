package com.universalmt5.app.ui.risk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.RiskProfileOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.NumberField
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.SegmentedButtons
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.components.UmtSwitch
import com.universalmt5.app.ui.theme.UmtColors

class RiskViewModel(private val container: AppContainer) : BaseViewModel() {
    val profile = androidx.compose.runtime.mutableStateOf<RiskProfileOut?>(null)
    val busy = androidx.compose.runtime.mutableStateOf(false)

    fun load(accountId: String) {
        safeRun { profile.value = container.risk.profile(accountId) }
    }

    fun save(accountId: String, updated: RiskProfileOut) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            profile.value = container.risk.update(accountId, updated)
            emitMessage("Risk profile saved.", isError = false)
        }
    }
}

@Composable
fun RiskScreen(container: AppContainer, nav: NavController, accountId: String) {
    val vm: RiskViewModel = viewModel(factory = containerFactory(container) { RiskViewModel(it) })
    val profile by vm.profile
    val message by vm.message.collectAsState()

    LaunchedEffect(accountId) { vm.load(accountId) }

    var sizing by remember { mutableStateOf("fixed_lot") }
    var fixedLot by remember { mutableStateOf("0.01") }
    var riskPercent by remember { mutableStateOf("1.0") }
    var maxDailyLoss by remember { mutableStateOf("5.0") }
    var maxDrawdown by remember { mutableStateOf("15.0") }
    var maxPositions by remember { mutableStateOf("5") }
    var requireSl by remember { mutableStateOf(true) }
    var scheduleEnabled by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(profile) {
        val p = profile ?: return@LaunchedEffect
        if (!loaded) {
            loaded = true
            sizing = p.sizing_mode
            fixedLot = p.fixed_lot.toString()
            riskPercent = p.risk_percent.toString()
            maxDailyLoss = p.max_daily_loss_percent.toString()
            maxDrawdown = p.max_drawdown_percent.toString()
            maxPositions = p.max_open_positions.toString()
            requireSl = p.require_stop_loss
            scheduleEnabled = p.schedule_enabled
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row {
            TextButton(onClick = { nav.popBackStack() }) { Text("Back", color = UmtColors.BrandSoft) }
        }
        Text("Risk profile", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        Text("Every order — manual or automated — passes through these limits before it reaches your EA.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (message != null) ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive)

        UmtCard {
            Text("Position sizing", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            SegmentedButtons(listOf("Fixed lot", "Risk %"), selected = if (sizing == "fixed_lot") 0 else 1, onSelect = { sizing = if (it == 0) "fixed_lot" else "risk_percent" })
            Spacer(Modifier.height(12.dp))
            if (sizing == "fixed_lot") {
                NumberField(fixedLot, { fixedLot = it }, "Fixed lot size")
            } else {
                NumberField(riskPercent, { riskPercent = it }, "Risk per trade (%)", supportingText = "Position size is derived from the stop distance")
            }
            Spacer(Modifier.height(8.dp))
            Text("Stop loss is required for automated orders when enabled.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Require stop loss", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                UmtSwitch(requireSl, onCheckedChange = { requireSl = it })
            }
        }

        UmtCard {
            Text("Account limits", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            NumberField(maxDailyLoss, { maxDailyLoss = it }, "Max daily loss (%)")
            Spacer(Modifier.height(12.dp))
            NumberField(maxDrawdown, { maxDrawdown = it }, "Max drawdown (%)")
            Spacer(Modifier.height(12.dp))
            NumberField(maxPositions, { maxPositions = it }, "Max open positions", allowDecimal = false)
        }

        UmtCard {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Trading schedule", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                UmtSwitch(scheduleEnabled, onCheckedChange = { scheduleEnabled = it })
            }
            if (scheduleEnabled) {
                Spacer(Modifier.height(8.dp))
                Text("Schedule windows are configured on the backend and enforced before every order. Keep this disabled to trade any time.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(4.dp))
        PrimaryButton(
            text = "Save risk profile",
            onClick = {
                val base = profile ?: RiskProfileOut()
                vm.save(accountId, base.copy(
                    sizing_mode = sizing,
                    fixed_lot = fixedLot.toDoubleOrNull() ?: base.fixed_lot,
                    risk_percent = riskPercent.toDoubleOrNull() ?: base.risk_percent,
                    max_daily_loss_percent = maxDailyLoss.toDoubleOrNull() ?: base.max_daily_loss_percent,
                    max_drawdown_percent = maxDrawdown.toDoubleOrNull() ?: base.max_drawdown_percent,
                    max_open_positions = maxPositions.toIntOrNull() ?: base.max_open_positions,
                    require_stop_loss = requireSl,
                    schedule_enabled = scheduleEnabled,
                ))
            },
            loading = vm.busy.value,
            enabled = profile != null,
        )
    }
}
