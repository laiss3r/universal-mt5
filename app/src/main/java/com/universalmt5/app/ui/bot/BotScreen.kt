package com.universalmt5.app.ui.bot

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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.data.model.BotConfigIn
import com.universalmt5.app.data.model.BotStatusOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.Overline
import com.universalmt5.app.ui.components.StatusBadge
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtCard
import com.universalmt5.app.ui.components.color
import com.universalmt5.app.ui.components.pnlTone
import com.universalmt5.app.ui.theme.UmtColors
import kotlinx.coroutines.launch

class BotViewModel(private val container: AppContainer) : BaseViewModel() {
    val status = mutableStateOf<BotStatusOut?>(null)
    val config = mutableStateOf<BotConfigIn?>(null)
    val busy = mutableStateOf(false)

    fun load() {
        safeRun {
            status.value = container.network.botApi.status()
            config.value = container.network.botApi.config()
        }
    }

    private fun act(action: String) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            status.value = container.network.botApi.control(action)
        }
    }

    fun start() {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            status.value = container.network.botApi.start()
            emitMessage("Bot started — analysing and trading live.", isError = false)
        }
    }

    fun stop() = act("stop")
    fun pause() = act("pause")
    fun resume() = act("resume")
    fun closeAll() = act("close-all")
    fun emergencyStop() = act("emergency-stop")

    fun setLive(enabled: Boolean) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            val cur = config.value ?: BotConfigIn()
            config.value = container.network.botApi.updateConfig(cur.copy(live_enabled = enabled))
        }
    }
}

@Composable
fun BotScreen(container: AppContainer, nav: NavController) {
    val vm: BotViewModel = viewModel(factory = containerFactory(container) { BotViewModel(it) })
    val status by vm.status
    val config by vm.config
    val message by vm.message.collectAsState()

    LaunchedEffect(Unit) { vm.load() }
    // Poll live status every 3s while the screen is open.
    LaunchedEffect(Unit) {
        while (true) { kotlinx.coroutines.delay(3000); runCatching { vm.load() } }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Trading Bot", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                    Text("Autonomous live trading · CHRIS1 SCALPER", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }

        // BOT STATUS
        item {
            UmtCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(statusColor(status?.status))) {}
                    Spacer(Modifier.width(8.dp))
                    Text(status?.status?.replaceFirstChar { it.uppercase() } ?: "Stopped", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.weight(1f))
                    StatusBadge(if (status?.live_enabled == true) "Live" else "Not authorized", if (status?.live_enabled == true) Tone.Negative else Tone.Neutral)
                }
                Spacer(Modifier.height(10.dp))
                BotInfoRow("Connection", if (status?.account?.equity ?: 0.0 > 0.0) "Connected" else "No broker data")
                BotInfoRow("Strategy", status?.strategy ?: "—")
                BotInfoRow("Symbol", status?.symbol ?: "—")
                BotInfoRow("Timeframe", status?.timeframe ?: "—")
                BotInfoRow("Uptime", status?.duration ?: "—")
            }
        }

        // CONTROLS
        item {
            UmtCard {
                Overline("BOT CONTROLS")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.start() }, modifier = Modifier.weight(1f).height(48.dp),
                        enabled = !(vm.busy.value) && status?.live_enabled == true,
                        colors = ButtonDefaults.buttonColors(containerColor = UmtColors.Profit, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                    ) { Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("START") }
                    OutlinedButton(onClick = { vm.stop() }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Filled.Stop, null); Spacer(Modifier.width(4.dp)); Text("STOP")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.pause() }, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp)) { Text("Pause") }
                    OutlinedButton(onClick = { vm.resume() }, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp)) { Text("Resume") }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.closeAll() }, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp)) { Text("Close all") }
                    Button(
                        onClick = { vm.emergencyStop() }, modifier = Modifier.weight(1f).height(44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = UmtColors.Loss, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("EMERGENCY STOP") }
                }
                if (status?.live_enabled != true) {
                    Spacer(Modifier.height(8.dp))
                    Text("Enable live trading in the bot config to start.", style = MaterialTheme.typography.bodySmall, color = UmtColors.Warning)
                }
            }
        }

        // LIVE PERFORMANCE
        item {
            UmtCard {
                Overline("LIVE PERFORMANCE")
                Spacer(Modifier.height(10.dp))
                val s = status?.stats
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stat("Total orders", s?.total_orders?.toString() ?: "0", Modifier.weight(1f))
                    Stat("Open", s?.open_positions?.toString() ?: "0", Modifier.weight(1f))
                    Stat("Wins", s?.wins?.toString() ?: "0", Modifier.weight(1f))
                    Stat("Losses", s?.losses?.toString() ?: "0", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stat("Win rate", "${s?.win_rate ?: 0.0}%", Modifier.weight(1f))
                    Stat("Equity", Formatters.money(status?.account?.equity ?: 0.0, status?.account?.currency ?: "USD"), Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                PerformanceRow("Realized profit", s?.realized_profit ?: 0.0, status?.account?.currency ?: "USD")
                PerformanceRow("Floating profit", s?.floating_profit ?: 0.0, status?.account?.currency ?: "USD")
                PerformanceRow("Total profit", s?.total_profit ?: 0.0, status?.account?.currency ?: "USD")
            }
        }

        // OPEN POSITIONS
        item {
            UmtCard {
                Overline("OPEN POSITIONS")
                Spacer(Modifier.height(8.dp))
                val positions = status?.positions ?: emptyList()
                if (positions.isEmpty()) {
                    Text("No open positions.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(status?.positions ?: emptyList()) { p ->
            UmtCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(p.side.uppercase(), style = MaterialTheme.typography.titleSmall, color = if (p.side == "buy") UmtColors.Profit else UmtColors.Loss)
                            Spacer(Modifier.width(8.dp))
                            Text(p.symbol, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Text("${p.volume} lots · entry ${Formatters.price(p.entry_price)} · now ${Formatters.price(p.current_price)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    PnlText2(p.floating_pnl, status?.account?.currency ?: "USD")
                }
            }
        }

        // RECENT ACTIVITY
        item {
            UmtCard {
                Overline("RECENT ACTIVITY")
                Spacer(Modifier.height(8.dp))
                val s = status?.stats
                BotInfoRow("Last order", s?.last_order_at?.let { TimeAgo(it) } ?: "—")
                BotInfoRow("Last entry price", s?.last_entry_price?.let { Formatters.price(it) } ?: "—")
                BotInfoRow("Last closed", s?.last_closed?.let { TimeAgo(it) } ?: "—")
                BotInfoRow("Last profit", s?.last_profit?.let { Formatters.money(it, status?.account?.currency ?: "USD") } ?: "—")
                BotInfoRow("Last loss", s?.last_loss?.let { Formatters.money(it, status?.account?.currency ?: "USD") } ?: "—")
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Overline(label)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun BotInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun PerformanceRow(label: String, value: Double, currency: String) {
    val tone = pnlTone(value)
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(Formatters.money(value, currency, signed = true), style = MaterialTheme.typography.bodyMedium, color = tone.color())
    }
}

@Composable
private fun PnlText2(value: Double, currency: String) {
    Text(Formatters.money(value, currency, signed = true), style = MaterialTheme.typography.titleMedium, color = pnlTone(value).color(), fontWeight = FontWeight.SemiBold)
}

private fun TimeAgo(iso: String): String {
    return try {
        val t = java.time.Instant.parse(iso)
        val d = java.time.Duration.between(t, java.time.Instant.now())
        when {
            d.seconds < 60 -> "${d.seconds}s ago"
            d.toMinutes() < 60 -> "${d.toMinutes()}m ago"
            else -> "${d.toHours()}h ago"
        }
    } catch (e: Exception) {
        iso.take(16)
    }
}

private fun statusColor(status: String?): Color = when (status) {
    "running" -> UmtColors.Profit
    "paused" -> UmtColors.Warning
    else -> UmtColors.TextMuted
}
