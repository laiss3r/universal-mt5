package com.universalmt5.app.ui.settings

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.universalmt5.app.BuildConfig
import com.universalmt5.app.data.model.UserOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ConfirmDialog
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.InfoRow
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.SecondaryButton
import com.universalmt5.app.ui.components.SectionHeader
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.components.UmtTextField
import com.universalmt5.app.ui.theme.UmtColors

class SettingsViewModel(private val container: AppContainer) : BaseViewModel() {
    val baseUrl = androidx.compose.runtime.mutableStateOf("")

    fun load() {
        safeRun {
            baseUrl.value = kotlinx.coroutines.runBlocking { container.settings.currentBaseUrl() }
        }
    }

    fun saveBaseUrl(url: String) {
        safeRun {
            container.setBaseUrl(url)
            emitMessage("Server updated.", isError = false)
        }
    }

    val metaToken = androidx.compose.runtime.mutableStateOf("")
    val metaAccount = androidx.compose.runtime.mutableStateOf("")

    fun loadMeta() {
        safeRun {
            val cfg = container.settings.metaApiConfig()
            metaToken.value = cfg.first
            metaAccount.value = cfg.second
        }
    }

    fun saveMetaApi() {
        safeRun {
            container.settings.setMetaApi(metaToken.value, metaAccount.value)
            emitMessage("MetaApi saved. Restart the app to connect to the live broker.", isError = false)
        }
    }

    fun logout() {
        safeRun {
            container.session.logout()
        }
    }
}

@Composable
fun SettingsScreen(container: AppContainer, user: UserOut, nav: NavController) {
    val vm: SettingsViewModel = viewModel(factory = containerFactory(container) { SettingsViewModel(it) })
    val message by vm.message.collectAsState()
    var confirmLogout by remember { mutableStateOf(false) }
    var serverUrl by remember { mutableStateOf("") }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        vm.load()
        serverUrl = vm.baseUrl.value
        vm.loadMeta()
    }

    if (confirmLogout) {
        ConfirmDialog(
            title = "Sign out?",
            message = "Your session tokens are revoked and cached data is cleared from this device.",
            confirmLabel = "Sign out",
            onConfirm = { vm.logout() },
            onDismiss = { confirmLogout = false },
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        if (message != null) ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive)

        UmtCard {
            SectionHeader("Account")
            Spacer(Modifier.height(8.dp))
            InfoRow("Name", user.display_name)
            InfoRow("Email", user.email)
            InfoRow("User ID", user.id.take(12) + "…")
        }

        UmtCard {
            SectionHeader("Backend server", subtitle = "Where this app sends requests")
            Spacer(Modifier.height(12.dp))
            UmtTextField(serverUrl, { serverUrl = it }, "Server URL", supportingText = "HTTPS is required outside local development")
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Save server URL", onClick = { vm.saveBaseUrl(serverUrl) })
        }

        UmtCard {
            SectionHeader("Security")
            Spacer(Modifier.height(8.dp))
            InfoRow("Tokens", "Encrypted (Android Keystore)")
            InfoRow("Backup", "Disabled for this app")
            InfoRow("Communication", "TLS, bearer tokens, refresh rotation")
            Text(
                "Account credentials for your broker never pass through this app — the Expert Advisor on your VPS holds them and authenticates with a per-account secret.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        UmtCard {
            SectionHeader("Live broker (MetaApi)", subtitle = "Connect a real MT5 account through the cloud")
            Spacer(Modifier.height(12.dp))
            Text(
                "Enter your MetaApi API token and account id (from app.metaapi.cloud). When set, the terminal "
                    + "connects to your live MT5 broker. Leave blank to use the built-in demo feed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            UmtTextField(vm.metaToken.value, { vm.metaToken.value = it }, "MetaApi API token")
            Spacer(Modifier.height(12.dp))
            UmtTextField(vm.metaAccount.value, { vm.metaAccount.value = it }, "MetaApi account id")
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Save MetaApi connection", onClick = { vm.saveMetaApi() })
        }

        UmtCard {
            SectionHeader("About")
            Spacer(Modifier.height(8.dp))
            InfoRow("Version", BuildConfig.APP_VERSION)
            InfoRow("Build", if (BuildConfig.DEBUG_HTTP) "Debug" else "Release")
            InfoRow("Platform", "Universal MT5")
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Sign out", onClick = { confirmLogout = true }, destructive = true)
        }

        Spacer(Modifier.height(24.dp))
    }
}
