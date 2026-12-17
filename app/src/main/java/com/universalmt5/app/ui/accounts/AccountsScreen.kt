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
import androidx.compose.material.icons.filled.CloudOff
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
import com.universalmt5.app.data.model.AccountOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.domain.TimeFormat
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.EmptyState
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.InfoRow
import com.universalmt5.app.ui.components.LoadingState
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.PnlText
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors

class AccountsViewModel(private val container: AppContainer) : BaseViewModel() {
    val accounts = container.accounts.accounts
    val loading = androidx.compose.runtime.mutableStateOf(false)

    fun load() {
        loading.value = true
        safeRun(onSuccess = { loading.value = false }) {
            container.accounts.refresh()
        }
    }

    fun activate(id: String) {
        safeRun { container.accounts.activate(id) }
    }
}

@Composable
fun AccountsScreen(container: AppContainer, nav: NavController) {
    val vm: AccountsViewModel = viewModel(factory = containerFactory(container) { AccountsViewModel(it) })
    val accounts by vm.accounts.collectAsState(initial = emptyList())
    val message by vm.message.collectAsState()

    LaunchedEffect(Unit) { vm.load() }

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
                Text("Each account connects to its own MT5 terminal", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }
            if (accounts.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Filled.CloudOff,
                        title = "No accounts yet",
                        message = "Add a broker account to start connecting your MT5 terminals.",
                        actionLabel = "Add account",
                        onAction = { nav.navigate(Routes.accountForm()) },
                    )
                }
            }
            items(accounts) { acc ->
                AccountRow(acc, onClick = { nav.navigate(Routes.accountDetail(acc.id)) })
            }
        }
    }
}

@Composable
private fun AccountRow(acc: AccountOut, onClick: () -> Unit) {
    UmtCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (acc.status == "online") UmtColors.ProfitContainer else UmtColors.SurfaceHighest)) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = if (acc.status == "online") UmtColors.Profit else UmtColors.TextMuted, modifier = Modifier.padding(10.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(acc.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    if (acc.account_type == "real") {
                        Spacer(Modifier.width(6.dp))
                        StatusBadge("Live", Tone.Negative)
                    }
                }
                Text("${acc.broker.replace('_', ' ').replaceFirstChar { it.uppercase() }} · ${acc.account_login} · ${acc.server}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                PnlText(acc.day_pnl, currency = acc.currency, style = MaterialTheme.typography.titleSmall)
                Text("today", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusBadge(if (acc.status == "online") "Connected" else "Offline", if (acc.status == "online") Tone.Positive else Tone.Neutral)
            if (!acc.trading_enabled) StatusBadge("Trading halted", Tone.Warning)
            Spacer(Modifier.weight(1f))
            Text(Formatters.money(acc.equity, acc.currency), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
