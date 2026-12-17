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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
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
import com.universalmt5.app.ui.components.ConfirmDialog
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.InfoRow
import com.universalmt5.app.ui.components.LoadingState
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.PnlText
import com.universalmt5.app.ui.components.SecondaryButton
import com.universalmt5.app.ui.components.SectionHeader
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors

class AccountDetailViewModel(private val container: AppContainer) : BaseViewModel() {
    val account = androidx.compose.runtime.mutableStateOf<AccountOut?>(null)
    val eaSecret = androidx.compose.runtime.mutableStateOf<String?>(null)
    val busy = androidx.compose.runtime.mutableStateOf(false)

    fun load(id: String) {
        safeRun {
            val acc = container.accounts.get(id)
            account.value = acc
        }
    }

    fun rotateSecret(id: String) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            val acc = container.accounts.rotateSecret(id)
            account.value = acc
            eaSecret.value = acc.ea_secret
            emitMessage("New EA secret generated. Update your Expert Advisor — the old secret no longer works.", isError = false)
        }
    }

    fun setTrading(id: String, enabled: Boolean) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            account.value = container.accounts.setTrading(id, enabled)
        }
    }

    fun delete(id: String) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            container.accounts.delete(id)
            emitMessage("Account deleted.", isError = false)
        }
    }
}

@Composable
fun AccountDetailScreen(container: AppContainer, nav: NavController, accountId: String) {
    val vm: AccountDetailViewModel = viewModel(factory = containerFactory(container) { AccountDetailViewModel(it) })
    val account by vm.account
    val eaSecret by vm.eaSecret
    val message by vm.message.collectAsState()
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRotate by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(accountId) { vm.load(accountId) }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete account?",
            message = "This removes the account and its EA secret from the platform. Positions must be closed first.",
            confirmLabel = "Delete",
            onConfirm = { vm.delete(accountId); nav.popBackStack() },
            onDismiss = { confirmDelete = false },
        )
    }
    if (confirmRotate) {
        ConfirmDialog(
            title = "Rotate EA secret?",
            message = "The current secret stops working immediately. You must update the Expert Advisor with the new secret.",
            confirmLabel = "Rotate secret",
            onConfirm = { vm.rotateSecret(accountId) },
            onDismiss = { confirmRotate = false },
            destructive = false,
        )
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { nav.popBackStack() }) { Text("Back", color = UmtColors.BrandSoft) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { nav.navigate(Routes.accountForm(editId = accountId)) }) { Text("Edit", color = UmtColors.BrandSoft) }
            }
        }
        if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }
        if (account == null) {
            item { LoadingState(label = "Loading account…") }
        } else {
            val acc = account!!
            item {
                UmtCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(acc.name, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text("${acc.broker.replace('_', ' ').replaceFirstChar { it.uppercase() }} · ${acc.account_type.replaceFirstChar { it.uppercase() }}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(acc.currency + " · leverage " + acc.leverage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusBadge(if (acc.status == "online") "Connected" else "Offline", if (acc.status == "online") Tone.Positive else Tone.Neutral)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Overline("EQUITY")
                            Text(Formatters.money(acc.equity, acc.currency), style = MaterialTheme.typography.titleMedium)
                        }
                        Column(Modifier.weight(1f)) {
                            Overline("BALANCE")
                            Text(Formatters.money(acc.balance, acc.currency), style = MaterialTheme.typography.titleMedium)
                        }
                        Column(Modifier.weight(1f)) {
                            Overline("TODAY")
                            PnlText(acc.day_pnl, currency = acc.currency, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    if (acc.last_error.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        ErrorBanner(acc.last_error, tone = Tone.Warning)
                    }
                }
            }

            item {
                UmtCard {
                    SectionHeader("Trading control")
                    Spacer(Modifier.height(8.dp))
                    InfoRow("Trading enabled", if (acc.trading_enabled) "Yes" else "Halted", valueColor = if (acc.trading_enabled) UmtColors.Profit else UmtColors.Warning)
                    InfoRow("Last heartbeat", TimeFormat.relative(acc.last_heartbeat_at))
                    InfoRow("Account type", if (acc.account_type == "real") "Live" else "Demo")
                    Spacer(Modifier.height(12.dp))
                    SecondaryButton(if (acc.trading_enabled) "Halt trading" else "Resume trading", onClick = { vm.setTrading(accountId, !acc.trading_enabled) })
                }
            }

            item {
                UmtCard {
                    SectionHeader("Risk profile", subtitle = "Limits enforced server-side before every order")
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Open risk settings", onClick = { nav.navigate(Routes.risk(accountId)) })
                }
            }

            item {
                UmtCard {
                    SectionHeader("Expert Advisor setup", subtitle = "Paste these values into your MT5 EA inputs")
                    Spacer(Modifier.height(12.dp))
                    InfoRow("Account ID", acc.id, valueColor = MaterialTheme.colorScheme.onSurface)
                    InfoRow("EA secret", eaSecret ?: acc.ea_secret_hint, valueColor = if (eaSecret != null) UmtColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (eaSecret != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Copy this secret now — it is shown only once. Store it in your VPS terminal inputs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = UmtColors.Warning,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Copy account ID", onClick = { clipboard.setText(AnnotatedString(acc.id)) }, modifier = Modifier.weight(1f), icon = Icons.Filled.ContentCopy)
                        SecondaryButton("Rotate secret", onClick = { confirmRotate = true }, modifier = Modifier.weight(1f), icon = Icons.Filled.Key)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "The EA authenticates with this account ID and secret, then keeps the account synchronized: balances, positions, deals and market candles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                UmtCard {
                    SectionHeader("Danger zone")
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Delete account", onClick = { confirmDelete = true }, icon = Icons.Filled.Delete)
                }
            }
        }
    }
}
