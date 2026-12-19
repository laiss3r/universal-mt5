package com.universalmt5.app.ui.connect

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.domain.Broker
import com.universalmt5.app.domain.BrokerRegistry
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.theme.UmtColors

class BrokerLoginViewModel(private val container: AppContainer) : BaseViewModel() {
    val busy = mutableStateOf(false)
    val done = mutableStateOf(false)

    fun login(name: String, broker: String, login: String, password: String, server: String, accountType: String, savePassword: Boolean) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            val result = container.session.connectAccount(
                name = name,
                broker = broker,
                accountLogin = login,
                password = if (savePassword) password else "",
                server = server,
                accountType = accountType,
                currency = "USD",
                leverage = "500",
            )
            result.fold(
                onSuccess = {
                    busy.value = false
                    done.value = true
                    emitMessage("Connected to $server.", isError = false)
                },
                onFailure = { e -> busy.value = false; emitMessage(e.message ?: "Login failed") },
            )
        }
    }
}

/**
 * MT5-style broker login: open a demo/real account or log in to an existing one, with the broker's
 * official servers in a dropdown. Credentials are stored on-device; the app pairs a relay channel.
 */
@Composable
fun BrokerLoginScreen(container: AppContainer, nav: NavController, brokerId: String) {
    val vm: BrokerLoginViewModel = viewModel(factory = containerFactory(container) { BrokerLoginViewModel(it) })
    val message by vm.message.collectAsState()
    val done by vm.done
    val broker = remember(brokerId) { BrokerRegistry.byId(brokerId) }

    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var savePassword by remember { mutableStateOf(true) }
    var showPassword by remember { mutableStateOf(false) }
    var accountType by remember { mutableStateOf("Trade account") }
    var server by remember { mutableStateOf(broker?.liveServers()?.firstOrNull()?.name ?: broker?.servers?.firstOrNull()?.name ?: "") }
    var accountTypeMenu by remember { mutableStateOf(false) }
    var serverMenu by remember { mutableStateOf(false) }
    var openDialog by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(done) { if (done) nav.popBackStack(0, false) }

    if (broker == null) {
        ManualBrokerLogin(vm, nav)
        return
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(broker.legalName, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
        Spacer(Modifier.height(16.dp))

        // Open demo / real account (guides the user to the broker)
        OpenAccountRow(Icons.Filled.School, "Open a demo account", "To learn trading and to test your strategies", onClick = { openDialog = "demo" })
        OpenAccountRow(Icons.Filled.AccountBalance, "Open a real account", "For live trading, additional identification is required", dimmed = true, onClick = { openDialog = "real" })

        Spacer(Modifier.height(16.dp))
        Text("Login to an existing account", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(16.dp))

        if (message != null) { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive); Spacer(Modifier.height(12.dp)) }

        // Type dropdown
        DropdownField(label = "Type", value = accountType, expanded = accountTypeMenu, onExpand = { accountTypeMenu = it }) {
            listOf("Trade account", "Demo account").forEach { opt ->
                DropdownMenuItem(text = { Text(opt) }, onClick = { accountType = opt; accountTypeMenu = false })
            }
        }

        // Login / Password
        OutlinedTextField(
            value = login,
            onValueChange = { login = it },
            label = { Text("Login") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors(),
            shape = RoundedCornerShape(12.dp),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { IconButton(onClick = { showPassword = !showPassword }) { Icon(if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = null, tint = UmtColors.TextMuted) } },
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors(),
            shape = RoundedCornerShape(12.dp),
        )

        // Server dropdown (the broker's official servers)
        Spacer(Modifier.height(12.dp))
        DropdownField(label = "Server", value = server, expanded = serverMenu, onExpand = { serverMenu = it }) {
            broker.servers.forEach { s ->
                DropdownMenuItem(
                    text = { Text("${s.name}  ${if (s.demo) "Demo" else "Live"}") },
                    onClick = { server = s.name; serverMenu = false; if (s.demo) accountType = "Demo account" else accountType = "Trade account" },
                )
            }
        }

        // Save password
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Save password", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Checkbox(
                checked = savePassword,
                onCheckedChange = { savePassword = it },
                colors = CheckboxDefaults.colors(checkedColor = UmtColors.Info, uncheckedColor = UmtColors.TextMuted),
            )
        }

        Spacer(Modifier.height(8.dp))
        Text("Forgot password?", style = MaterialTheme.typography.bodyMedium, color = UmtColors.Info, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)

        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                vm.login(
                    name = broker.legalName,
                    broker = broker.brand,
                    login = login,
                    password = password,
                    server = server,
                    accountType = if (accountType == "Demo account") "demo" else "real",
                    savePassword = savePassword,
                )
            },
            enabled = login.isNotBlank() && password.isNotBlank() && server.isNotBlank() && !vm.busy.value,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = UmtColors.Info, contentColor = Color.White),
        ) {
            Text(if (vm.busy.value) "CONNECTING…" else "LOGIN", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(24.dp))
    }

    openDialog?.let { which ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { openDialog = null },
            title = { Text(if (which == "demo") "Open a demo account" else "Open a real account") },
            text = {
                Text(
                    if (which == "demo") {
                        "Demo accounts are opened directly with ${broker.legalName} — via their website or the MT5 terminal. " +
                            "Once you have demo credentials, come back here and log in with them."
                    } else {
                        "Real accounts require identity verification with ${broker.legalName}. Open one on their website, " +
                            "then log in here with your trade credentials."
                    },
                )
            },
            confirmButton = { TextButton(onClick = { openDialog = null }) { Text("Got it") } },
            containerColor = UmtColors.SurfaceHigh,
        )
    }
}

/**
 * "Can't find your broker?" — a manual MT5 login. Type the server, login and password exactly as
 * they appear in the MT5 terminal; no broker-registry entry is required.
 */
@Composable
private fun ManualBrokerLogin(vm: BrokerLoginViewModel, nav: NavController) {
    var name by remember { mutableStateOf("") }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var accountType by remember { mutableStateOf("Trade account") }
    var accountTypeMenu by remember { mutableStateOf(false) }
    var savePassword by remember { mutableStateOf(true) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Broker login", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Enter your MT5 account details exactly as they appear in the terminal — server, login and password.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        DropdownField(label = "Type", value = accountType, expanded = accountTypeMenu, onExpand = { accountTypeMenu = it }) {
            listOf("Trade account", "Demo account").forEach { opt ->
                DropdownMenuItem(text = { Text(opt) }, onClick = { accountType = opt; accountTypeMenu = false })
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Account name (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors(),
            shape = RoundedCornerShape(12.dp),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = server,
            onValueChange = { server = it },
            label = { Text("Server — e.g. Broker-Live") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors(),
            shape = RoundedCornerShape(12.dp),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = login,
            onValueChange = { login = it },
            label = { Text("Login") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors(),
            shape = RoundedCornerShape(12.dp),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { IconButton(onClick = { showPassword = !showPassword }) { Icon(if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = null, tint = UmtColors.TextMuted) } },
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors(),
            shape = RoundedCornerShape(12.dp),
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Save password", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Checkbox(
                checked = savePassword,
                onCheckedChange = { savePassword = it },
                colors = CheckboxDefaults.colors(checkedColor = UmtColors.Info, uncheckedColor = UmtColors.TextMuted),
            )
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                vm.login(
                    name = name.ifBlank { server },
                    broker = name.ifBlank { "Manual" },
                    login = login,
                    password = password,
                    server = server,
                    accountType = if (accountType == "Demo account") "demo" else "real",
                    savePassword = savePassword,
                )
            },
            enabled = login.isNotBlank() && password.isNotBlank() && server.isNotBlank() && !vm.busy.value,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = UmtColors.Info, contentColor = Color.White),
        ) {
            Text(if (vm.busy.value) "CONNECTING…" else "LOGIN", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun OpenAccountRow(icon: ImageVector, title: String, subtitle: String, dimmed: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 14.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(if (dimmed) UmtColors.SurfaceHighest else UmtColors.Info), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = if (dimmed) UmtColors.TextMuted else Color.White)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (dimmed) UmtColors.TextMuted else MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = UmtColors.TextMuted)
        }
        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = UmtColors.TextMuted)
    }
}

@Composable
private fun DropdownField(label: String, value: String, expanded: Boolean, onExpand: (Boolean) -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            label = { Text(label) },
            readOnly = true,
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = { onExpand(!expanded) }) { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) }
            },
            modifier = Modifier.fillMaxWidth().clickable { onExpand(!expanded) },
            colors = fieldColors(),
            shape = RoundedCornerShape(12.dp),
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { onExpand(false) }, containerColor = UmtColors.SurfaceHigh) {
            content()
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = UmtColors.Border,
    unfocusedBorderColor = UmtColors.Border,
    focusedLabelColor = UmtColors.Info,
    cursorColor = UmtColors.Info,
)
