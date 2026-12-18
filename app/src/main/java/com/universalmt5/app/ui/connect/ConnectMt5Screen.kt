package com.universalmt5.app.ui.connect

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.SecondaryButton
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors
import kotlinx.coroutines.flow.first

class ConnectMt5ViewModel(private val container: AppContainer) : BaseViewModel() {
    val connected = mutableStateOf(false)
    val accountLabel = mutableStateOf("")

    fun load() {
        safeRun {
            val accounts = container.accounts.accounts.first()
            connected.value = accounts.isNotEmpty()
            accountLabel.value = accounts.firstOrNull()?.let { "${it.name} · ${it.broker}" } ?: ""
        }
    }
}

/**
 * The one place to connect the app to a real MT5 account — 100% free.
 *
 * Two free paths: log in with any MT5 broker account exactly like the MT5 app does, and link your
 * own MT5 terminal through the free Expert Advisor bridge. No paid cloud services, no API keys,
 * no subscriptions: everything runs between your phone, your terminal and your broker.
 */
@Composable
fun ConnectMt5Screen(container: AppContainer, nav: NavController) {
    val vm: ConnectMt5ViewModel = viewModel(factory = containerFactory(container) { ConnectMt5ViewModel(it) })
    val connected by vm.connected
    val accountLabel by vm.accountLabel
    val uriHandler = LocalUriHandler.current

    LaunchedEffect(Unit) { vm.load() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Connect to MT5", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusBadge(if (connected) "Connected" else "Not connected", if (connected) Tone.Positive else Tone.Neutral)
            Spacer(Modifier.width(8.dp))
            Text(
                "Free forever — no subscriptions, no paid APIs",
                style = MaterialTheme.typography.bodyMedium,
                color = UmtColors.Profit,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (connected && accountLabel.isNotEmpty()) {
            Text(accountLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // 1 — MT5 account login (exactly like the MT5 app)
        UmtCard {
            Overline("1 · LOG IN WITH YOUR MT5 ACCOUNT")
            Spacer(Modifier.height(8.dp))
            Text(
                "Search your broker, pick the server and enter your login and password — the same way the "
                    + "official MT5 app connects. Your credentials stay encrypted on this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Works with Deriv, Exness, XM, IC Markets, Pepperstone and every other MT5 broker.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Find my broker", onClick = { nav.navigate(Routes.FIND_BROKER) })
        }

        // 2 — Free EA bridge to your own terminal
        UmtCard {
            Overline("2 · LINK YOUR MT5 TERMINAL (FREE)")
            Spacer(Modifier.height(8.dp))
            Text(
                "The free Expert Advisor connects your own MT5 terminal to this app for live prices, "
                    + "positions and real order execution. No cloud services involved.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Step("Download UniversalMT5EA.ex5 from the app's GitHub release page.")
            Step("In MT5: File → Open Data Folder → MQL5 → Experts, copy the file there.")
            Step("Restart MT5, drag \"UniversalMT5EA\" onto a chart and enable Algo Trading.")
            Step("Set your backend URL in Settings (the backend runs on your PC or VPS — free).")
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Open the free download page", onClick = {
                uriHandler.openUri("https://github.com/laiss3r/universal-mt5/releases/latest")
            })
        }

        // Security / cost note
        UmtCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = UmtColors.Profit)
                Spacer(Modifier.width(8.dp))
                Text("How it stays free & private", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Everything runs between your phone, your own backend and your own MT5 terminal. There is "
                    + "no paid middleman: no MetaApi, no cloud database, no subscription. Broker credentials "
                    + "are held by the Expert Advisor on your terminal and never pass through this app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Step(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = UmtColors.Info, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
