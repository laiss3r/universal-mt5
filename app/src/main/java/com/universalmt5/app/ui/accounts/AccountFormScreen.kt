package com.universalmt5.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.AccountCreateRequest
import com.universalmt5.app.data.model.AccountOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.NumberField
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.SegmentedButtons
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtTextField

class AccountFormViewModel(private val container: AppContainer) : BaseViewModel() {
    val created = androidx.compose.runtime.mutableStateOf<AccountOut?>(null)
    val existing = androidx.compose.runtime.mutableStateOf<AccountOut?>(null)
    val busy = androidx.compose.runtime.mutableStateOf(false)

    fun load(editId: String) {
        safeRun { existing.value = container.accounts.get(editId) }
    }

    fun create(name: String, broker: String, login: String, server: String, type: String, currency: String, leverage: String) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            val acc = container.accounts.create(
                AccountCreateRequest(
                    name = name,
                    broker = broker,
                    account_login = login.toLongOrNull() ?: 0L,
                    server = server,
                    account_type = type,
                    currency = currency.ifBlank { "USD" },
                    leverage = leverage.toIntOrNull() ?: 0,
                ),
            )
            created.value = acc
            emitMessage("Account created. Copy the EA secret from the account page.", isError = false)
        }
    }

    fun update(id: String, name: String, broker: String, server: String, type: String, currency: String, leverage: String) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            val body = kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                put("broker", kotlinx.serialization.json.JsonPrimitive(broker))
                put("server", kotlinx.serialization.json.JsonPrimitive(server))
                put("account_type", kotlinx.serialization.json.JsonPrimitive(type))
                put("currency", kotlinx.serialization.json.JsonPrimitive(currency.ifBlank { "USD" }))
                put("leverage", kotlinx.serialization.json.JsonPrimitive(leverage.toIntOrNull() ?: 0))
            }
            existing.value = container.accounts.update(id, body)
            emitMessage("Account updated.", isError = false)
        }
    }
}

@Composable
fun AccountFormScreen(container: AppContainer, nav: NavController, editId: String?) {
    val vm: AccountFormViewModel = viewModel(factory = containerFactory(container) { AccountFormViewModel(it) })
    val created by vm.created
    val existing by vm.existing
    val message by vm.message.collectAsState()

    var name by remember { mutableStateOf("") }
    var login by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("USD") }
    var leverage by remember { mutableStateOf("500") }
    var broker by remember { mutableStateOf("deriv") }
    var type by remember { mutableStateOf("demo") }
    var loaded by remember { mutableStateOf(false) }

    val brokers = listOf("deriv", "exness", "xm", "ic_markets", "pepperstone", "other")
    val types = listOf("demo", "real")

    LaunchedEffect(editId) {
        if (editId != null) vm.load(editId)
    }
    LaunchedEffect(existing) {
        val acc = existing ?: return@LaunchedEffect
        if (!loaded) {
            loaded = true
            name = acc.name
            login = acc.account_login.toString()
            server = acc.server
            currency = acc.currency
            leverage = acc.leverage.toString()
            broker = acc.broker
            type = acc.account_type
        }
    }

    created?.let { acc ->
        LaunchedEffect(acc.id) {
            nav.popBackStack()
            nav.navigate(com.universalmt5.app.ui.navigation.Routes.accountDetail(acc.id))
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(if (editId == null) "Add broker account" else "Edit account", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        if (message != null) ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive)

        Text("Broker", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SegmentedButtons(brokers.map { it.replace('_', ' ') }, selected = brokers.indexOf(broker).coerceAtLeast(0), onSelect = { broker = brokers[it] })

        UmtTextField(name, { name = it }, "Account name (e.g. Deriv Demo)")
        if (editId == null) {
            NumberField(login, { login = it }, "MT5 account login", allowDecimal = false)
        }
        UmtTextField(server, { server = it }, "Broker server (e.g. Deriv-Demo)")

        Text("Account type", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SegmentedButtons(types.map { it.replaceFirstChar { c -> c.uppercase() } }, selected = types.indexOf(type).coerceAtLeast(0), onSelect = { type = types[it] })

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UmtTextField(currency, { currency = it }, "Currency")
            NumberField(leverage, { leverage = it }, "Leverage (e.g. 500)", allowDecimal = false)
        }

        Spacer(Modifier.height(4.dp))
        PrimaryButton(
            text = if (editId == null) "Create account" else "Save changes",
            onClick = {
                if (editId == null) vm.create(name, broker, login, server, type, currency, leverage)
                else vm.update(editId, name, broker, server, type, currency, leverage)
            },
            enabled = name.isNotBlank() && server.isNotBlank() && (editId != null || login.isNotBlank()),
            loading = vm.busy.value,
        )
        TextButton(onClick = { nav.popBackStack() }) { Text("Cancel", color = com.universalmt5.app.ui.theme.UmtColors.BrandSoft) }
    }
}
