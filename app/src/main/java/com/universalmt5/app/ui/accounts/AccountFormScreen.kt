package com.universalmt5.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.BrokerCatalog
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.NumberField
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.SegmentedButtons
import com.universalmt5.app.ui.components.SuggestionTextField
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtTextField
import com.universalmt5.app.ui.theme.UmtColors

/**
 * MT5-style "connect account" form. The login/password/server are stored locally on the device (like
 * an MT5 terminal) and never sent to the backend; only a relay channel is paired. No cloud login.
 */
class AccountFormViewModel(private val container: AppContainer) : BaseViewModel() {
    val done = androidx.compose.runtime.mutableStateOf(false)
    val busy = androidx.compose.runtime.mutableStateOf(false)

    fun connect(
        name: String,
        broker: String,
        login: String,
        password: String,
        server: String,
        type: String,
        currency: String,
        leverage: String,
    ) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            val result = container.session.connectAccount(
                name = name,
                broker = broker,
                accountLogin = login,
                password = password,
                server = server,
                accountType = type,
                currency = currency,
                leverage = leverage,
            )
            result.fold(
                onSuccess = {
                    busy.value = false
                    done.value = true
                    emitMessage("Account connected and saved on this device.", isError = false)
                },
                onFailure = { e ->
                    busy.value = false
                    emitMessage(e.message ?: "Could not connect the account")
                },
            )
        }
    }
}

@Composable
fun AccountFormScreen(container: AppContainer, nav: NavController, editId: String?) {
    val vm: AccountFormViewModel = viewModel(factory = containerFactory(container) { AccountFormViewModel(it) })
    val message by vm.message.collectAsState()
    val done by vm.done

    var name by remember { mutableStateOf("") }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("USD") }
    var leverage by remember { mutableStateOf("500") }
    var broker by remember { mutableStateOf("deriv") }
    var type by remember { mutableStateOf("demo") }
    var showPassword by remember { mutableStateOf(false) }

    val brokers = listOf("deriv", "exness", "xm", "ic_markets", "pepperstone", "other")
    val types = listOf("demo", "real")

    LaunchedEffect(done) {
        if (done) {
            // First-run connect: the root switches to the dashboard automatically once an account exists.
            nav.popBackStack()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Connect MT5 account", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "Your MT5 login, password and server are saved only on this device — like the MT5 terminal. "
                + "Nothing is sent to the cloud; the app just pairs a secure relay to your Expert Advisor.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (message != null) ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive)

        val savedServers = remember { runCatching { container.session.localAccounts().map { it.server } }.getOrDefault(emptyList()) }
        SuggestionTextField(
            value = broker,
            onValueChange = { broker = it },
            label = "Broker (type to search)",
            suggestions = BrokerCatalog.brokers,
            filter = { q, _ -> BrokerCatalog.suggestBrokers(q) },
            supportingText = "e.g. deriv, exness, xm — start typing for suggestions",
        )

        UmtTextField(name, { name = it }, "Account name (e.g. Deriv Demo)")
        NumberField(login, { login = it }, "MT5 account login (number)", allowDecimal = false)
        UmtTextField(
            password,
            { password = it },
            "MT5 password (optional — stored on device)",
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = null)
                }
            },
        )
        SuggestionTextField(
            value = server,
            onValueChange = { server = it },
            label = "Broker server (type to search)",
            suggestions = BrokerCatalog.suggestServers("", broker, savedServers).ifEmpty { savedServers },
            filter = { q, _ -> BrokerCatalog.suggestServers(q, broker, savedServers) },
            supportingText = "e.g. Deriv-Demo, Exness-Real — matches your broker and saved servers",
        )

        Text("Account type", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SegmentedButtons(types.map { it.replaceFirstChar { c -> c.uppercase() } }, selected = types.indexOf(type).coerceAtLeast(0), onSelect = { type = types[it] })

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UmtTextField(currency, { currency = it }, "Currency")
            NumberField(leverage, { leverage = it }, "Leverage (e.g. 500)", allowDecimal = false)
        }

        Spacer(Modifier.height(4.dp))
        PrimaryButton(
            text = "Connect account",
            onClick = {
                vm.connect(name.ifBlank { "MT5 Account" }, broker, login, password, server, type, currency.ifBlank { "USD" }, leverage)
            },
            enabled = name.isNotBlank() && server.isNotBlank(),
            loading = vm.busy.value,
        )
        TextButton(onClick = { nav.popBackStack() }) { Text("Cancel", color = UmtColors.BrandSoft) }
    }
}
