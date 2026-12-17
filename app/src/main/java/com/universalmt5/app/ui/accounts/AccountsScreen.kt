package com.universalmt5.app.ui.accounts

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
import androidx.compose.material.icons.filled.CheckCircle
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.local.LocalAccount
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.EmptyState
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors

class AccountsViewModel(private val container: AppContainer) : BaseViewModel() {
    val loading = androidx.compose.runtime.mutableStateOf(false)

    fun localAccounts(): List<LocalAccount> = container.session.localAccounts()
    fun activeId(): String? = container.session.activeAccount.value?.localId

    fun load() {
        loading.value = true
        safeRun(onSuccess = { loading.value = false }) {
            container.accounts.refresh()
        }
    }

    fun switchTo(localId: String) {
        container.session.switchTo(localId)
    }
}

/**
 * Local MT5 account list — like an MT5 terminal's account switcher. Credentials live on-device;
 * tapping an account makes it active (its live state then loads on the dashboard).
 */
@Composable
fun AccountsScreen(container: AppContainer, nav: NavController) {
    val vm: AccountsViewModel = viewModel(factory = containerFactory(container) { AccountsViewModel(it) })
    val message by vm.message.collectAsState()
    val activeAccount by container.session.activeAccount.collectAsState()
    var accounts by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(vm.localAccounts()) }

    LaunchedEffect(Unit) {
        vm.load()
        accounts = vm.localAccounts()
    }
    LaunchedEffect(activeAccount?.localId) { accounts = vm.localAccounts() }

    Scaffold(
        containerColor = UmtColors.Background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { nav.navigate(Routes.accountForm()) },
                containerColor = UmtColors.Brand,
                contentColor = Color.White,
                shape = RoundedCornerShape(16.dp),
            ) { Icon(Icons.Filled.Add, contentDescription = "Add account") }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
        ) {
            item {
                Text("Broker accounts", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "Saved on this device, like the MT5 terminal. Tap to switch the active account.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }
            if (accounts.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Filled.Add,
                        title = "No accounts yet",
                        message = "Connect an MT5 account to get started. Your login stays on this device.",
                        actionLabel = "Connect account",
                        onAction = { nav.navigate(Routes.accountForm()) },
                    )
                }
            }
            items(accounts) { acc ->
                LocalAccountRow(acc, active = acc.localId == activeAccount?.localId, onClick = { vm.switchTo(acc.localId) })
            }
        }
    }
}

@Composable
private fun LocalAccountRow(acc: LocalAccount, active: Boolean, onClick: () -> Unit) {
    UmtCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (active) UmtColors.ProfitContainer else UmtColors.SurfaceHighest)) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = if (active) UmtColors.Profit else UmtColors.TextMuted, modifier = Modifier.padding(10.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(acc.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    if (acc.accountType == "real") {
                        Spacer(Modifier.width(6.dp))
                        StatusBadge("Live", Tone.Negative)
                    }
                }
                Text(
                    "${acc.broker.replace('_', ' ').replaceFirstChar { it.uppercase() }} · ${acc.accountLogin} · ${acc.server}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (active) StatusBadge("Active", Tone.Positive) else StatusBadge("Switch", Tone.Neutral)
        }
    }
}
