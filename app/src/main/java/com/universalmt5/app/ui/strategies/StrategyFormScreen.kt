package com.universalmt5.app.ui.strategies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.StrategyCreateRequest
import com.universalmt5.app.data.model.StrategyOut
import com.universalmt5.app.data.model.StrategyTypeOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.NumberField
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.SegmentedButtons
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtSwitch
import com.universalmt5.app.ui.components.UmtTextField
import com.universalmt5.app.ui.theme.UmtColors

class StrategyFormViewModel(private val container: AppContainer) : BaseViewModel() {
    val types = container.strategies.types
    val accounts = androidx.compose.runtime.mutableStateOf<List<com.universalmt5.app.data.model.AccountOut>>(emptyList())
    val existing = androidx.compose.runtime.mutableStateOf<StrategyOut?>(null)
    val busy = androidx.compose.runtime.mutableStateOf(false)

    fun load(editId: String?) {
        safeRun {
            container.accounts.refresh()
            accounts.value = emptyList()
            runCatching { container.strategies.refreshTypes() }
            if (editId != null) existing.value = container.strategies.get(editId)
        }
    }

    fun create(accountId: String, name: String, type: String, timeframe: String, symbols: String, mode: String, params: Map<String, String>) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            container.strategies.create(
                StrategyCreateRequest(
                    account_id = accountId,
                    name = name,
                    strategy_type = type,
                    timeframe = timeframe,
                    symbols = symbols.split(",", " ").map { it.trim().uppercase() }.filter { it.isNotEmpty() },
                    params = toJsonParams(params),
                    mode = mode,
                    is_active = false,
                ),
            )
            emitMessage("Strategy created. Activate it when you are ready.", isError = false)
        }
    }

    fun update(id: String, name: String, type: String, timeframe: String, symbols: String, mode: String, params: Map<String, String>) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            val body = kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                put("strategy_type", kotlinx.serialization.json.JsonPrimitive(type))
                put("timeframe", kotlinx.serialization.json.JsonPrimitive(timeframe))
                put("symbols", kotlinx.serialization.json.JsonArray(symbols.split(",", " ").map { kotlinx.serialization.json.JsonPrimitive(it.trim().uppercase()) }.filter { it.content.isNotEmpty() }))
                put("params", toJsonParams(params))
                put("mode", kotlinx.serialization.json.JsonPrimitive(mode))
            }
            container.strategies.update(id, body)
            emitMessage("Strategy updated.", isError = false)
        }
    }

    private fun toJsonParams(params: Map<String, String>): kotlinx.serialization.json.JsonObject =
        kotlinx.serialization.json.buildJsonObject {
            params.forEach { (k, v) ->
                val d = v.toDoubleOrNull()
                val b = v.toBooleanStrictOrNull()
                when {
                    d != null -> put(k, kotlinx.serialization.json.JsonPrimitive(d))
                    b != null -> put(k, kotlinx.serialization.json.JsonPrimitive(b))
                    else -> put(k, kotlinx.serialization.json.JsonPrimitive(v))
                }
            }
        }
}

@Composable
fun StrategyFormScreen(container: AppContainer, nav: NavController, strategyId: String?, accountId: String?) {
    val vm: StrategyFormViewModel = viewModel(factory = containerFactory(container) { StrategyFormViewModel(it) })
    val types by vm.types.collectAsState()
    val existing by vm.existing
    val message by vm.message.collectAsState()

    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("ma_cross") }
    var timeframe by remember { mutableStateOf("M15") }
    var symbols by remember { mutableStateOf("EURUSD") }
    var mode by remember { mutableStateOf("demo") }
    val params = remember { mutableStateMapOf<String, String>() }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(strategyId) { vm.load(strategyId) }
    LaunchedEffect(existing) {
        val s = existing ?: return@LaunchedEffect
        if (!loaded) {
            loaded = true
            name = s.name
            type = s.strategy_type
            timeframe = s.timeframe
            symbols = s.symbols.joinToString(", ")
            mode = s.mode
            s.params.forEach { (k, v) -> params[k] = v.toString() }
        }
    }

    val selectedType: StrategyTypeOut? = types.firstOrNull { it.type == type }
    LaunchedEffect(selectedType) {
        selectedType?.default_params?.forEach { (k, v) ->
            if (!params.containsKey(k)) params[k] = v.toString()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(if (strategyId == null) "New strategy" else "Edit strategy", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        if (message != null) ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive)

        Text("Strategy type", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val typeLabels = types.map { it.type.replace('_', ' ') }
        SegmentedButtons(typeLabels, selected = types.indexOfFirst { it.type == type }.coerceAtLeast(0), onSelect = { type = types[it].type })

        UmtTextField(name, { name = it }, "Name (e.g. London breakout)")
        Text("Timeframe", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val tfs = listOf("M1", "M5", "M15", "M30", "H1", "H4", "D1")
        SegmentedButtons(tfs, selected = tfs.indexOf(timeframe).coerceAtLeast(0), onSelect = { timeframe = tfs[it] })

        UmtTextField(symbols, { symbols = it }, "Symbols (comma separated)", supportingText = "e.g. EURUSD, GBPUSD, XAUUSD")

        Text("Mode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val modes = listOf("shadow", "demo", "live")
        SegmentedButtons(modes.map { it.replaceFirstChar { c -> c.uppercase() } }, selected = modes.indexOf(mode).coerceAtLeast(0), onSelect = { mode = modes[it] })
        Text(
            when (mode) {
                "shadow" -> "Signals are recorded only — no orders are placed."
                "demo" -> "Orders are placed on demo accounts only."
                else -> "Orders can be placed on live accounts. Use with caution."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (mode == "live") UmtColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (selectedType != null && selectedType.default_params.isNotEmpty()) {
            Text("Parameters", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            selectedType.default_params.forEach { (key, default) ->
                val current = params[key] ?: default.toString()
                val isBool = default is kotlinx.serialization.json.JsonPrimitive && default.isString && current in listOf("true", "false")
                if (isBool) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(key, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        UmtSwitch(checked = current.toBoolean(), onCheckedChange = { params[key] = it.toString() })
                    }
                } else {
                    NumberField(current, { params[key] = it }, key)
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        PrimaryButton(
            text = if (strategyId == null) "Create strategy" else "Save changes",
            onClick = {
                if (strategyId == null) vm.create(accountId ?: accountsFirst(vm), name, type, timeframe, symbols, mode, params.toMap())
                else vm.update(strategyId, name, type, timeframe, symbols, mode, params.toMap())
            },
            enabled = name.isNotBlank() && symbols.isNotBlank(),
            loading = vm.busy.value,
        )
        TextButton(onClick = { nav.popBackStack() }) { Text("Cancel", color = UmtColors.BrandSoft) }
    }
}

private fun accountsFirst(vm: StrategyFormViewModel): String = vm.accounts.value.firstOrNull()?.id ?: ""
