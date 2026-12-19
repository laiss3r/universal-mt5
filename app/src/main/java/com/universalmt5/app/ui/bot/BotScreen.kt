package com.universalmt5.app.ui.bot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.style.TextAlign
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
import com.universalmt5.app.ui.navigation.Routes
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

    val currency = status?.account?.currency ?: "USD"
    val connected = (status?.account?.balance ?: 0.0) != 0.0 ||
        (status?.account?.equity ?: 0.0) != 0.0 ||
        (status?.positions?.isNotEmpty() == true)

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
    ) {
        // PANEL HEADER: bot running state + strategy line
        item {
            UmtCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(statusColor(status?.status))) {}
                            Spacer(Modifier.width(8.dp))
                            Text(
                                when (status?.status) {
                                    "running" -> "Bot running"
                                    "paused" -> "Bot paused"
                                    else -> "Bot stopped"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "CHRIS1 · ${status?.symbol ?: "XAUUSD"} · ${status?.timeframe ?: "M1"}"
                                + if ((config?.max_hold_seconds ?: 0.0) > 0) " · fast scalps" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusBadge(
                        if (status?.status == "running") "Run" else "Idle",
                        if (status?.status == "running") Tone.Positive else Tone.Neutral,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusBadge(
                        if (connected) "MT5 connected" else "No MT5 data",
                        if (connected) Tone.Positive else Tone.Neutral,
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusBadge(
                        if (status?.live_enabled == true) "Live authorized" else "Not authorized",
                        if (status?.live_enabled == true) Tone.Negative else Tone.Warning,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(status?.duration ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (message != null) item { ErrorBanner(message!!.text, tone = if (message!!.isError) Tone.Negative else Tone.Positive) }

        // CONNECT CTA when no real MT5 account data is flowing yet
        if (!connected) {
            item {
                UmtCard {
                    Overline("CONNECT YOUR MT5 ACCOUNT")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Link a real broker account (Deriv, Exness, XM, IC Markets, Pepperstone, …) — the bot trades on that account through the Expert Advisor.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { nav.navigate(Routes.CONNECT) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Connect MT5 account") }
                }
            }
        }

        // PROFIT TARGET PROGRESS
        item {
            UmtCard {
                val target = status?.daily_profit_target ?: 0.0
                val made = status?.daily_realized ?: 0.0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${Formatters.money(made, currency, signed = true)} made",
                        style = MaterialTheme.typography.titleMedium,
                        color = pnlTone(made).color(),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "of ${Formatters.money(target, currency)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { if (target > 0) (made / target).toFloat().coerceIn(0f, 1f) else 0f },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = UmtColors.Profit,
                    trackColor = UmtColors.Profit.copy(alpha = 0.18f),
                )
            }
        }

        // STAT TILES: ORDERS / OPEN NOW / TIME LEFT · WINS / LOSSES / LOTS
        item {
            UmtCard {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("ORDERS", "${status?.stats?.total_orders ?: 0}", Modifier.weight(1f))
                    Tile("OPEN NOW", "${status?.stats?.open_positions ?: 0}", Modifier.weight(1f))
                    Tile("TIME LEFT", formatTimeLeft(status?.time_left_seconds), Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("WINS", "${status?.stats?.wins ?: 0}", Modifier.weight(1f), valueColor = UmtColors.Profit)
                    Tile("LOSSES", "${status?.stats?.losses ?: 0}", Modifier.weight(1f), valueColor = UmtColors.Loss)
                    Tile("LOTS", "${trim(status?.lots_min ?: 0.0)}–${trim(status?.lots_max ?: 0.0)}", Modifier.weight(1f))
                }
            }
        }

        // LAST PLACED ORDER
        item {
            UmtCard {
                val s = status?.stats
                Overline("Last placed: ${s?.total_orders ?: 0} order${if ((s?.total_orders ?: 0) == 1) "" else "s"}")
                Spacer(Modifier.height(8.dp))
                if (s?.last_side != null && s.last_volume != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.clip(RoundedCornerShape(6.dp))
                                .background(if (s.last_side == "buy") UmtColors.Profit.copy(alpha = 0.18f) else UmtColors.Loss.copy(alpha = 0.18f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                s.last_side.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (s.last_side == "buy") UmtColors.Profit else UmtColors.Loss,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${trim(s.last_volume)} lots @ ${s.last_entry_price?.let { Formatters.price(it) } ?: "market"}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "Entry from ${s.last_order_at?.let { timeOfDay(it) } ?: "—"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val newest = status?.positions?.maxByOrNull { it.ticket }
                        if (newest != null) {
                            Text(
                                Formatters.money(newest.floating_pnl, currency, signed = true),
                                style = MaterialTheme.typography.titleMedium,
                                color = pnlTone(newest.floating_pnl).color(),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                } else {
                    Text("No orders placed yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // PRIMARY CONTROL: one-tap start/stop
        item {
            val running = status?.status == "running" || status?.status == "paused"
            Button(
                onClick = { if (running) vm.stop() else vm.start() },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled = !vm.busy.value && (running || status?.live_enabled == true),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (running) UmtColors.Loss else UmtColors.Profit,
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(if (running) Icons.Filled.Stop else Icons.Filled.PlayArrow, null)
                Spacer(Modifier.width(8.dp))
                Text(if (running) "Stop the bot" else "Start the bot", style = MaterialTheme.typography.titleMedium)
            }
        }

        // SECONDARY CONTROLS
        item {
            UmtCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.pause() }, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp)) { Text("Pause") }
                    OutlinedButton(onClick = { vm.resume() }, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp)) { Text("Resume") }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.closeAll() }, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp)) { Text("Close all") }
                    OutlinedButton(onClick = { vm.emergencyStop() }, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp)) { Text("EMERGENCY STOP") }
                }
                if (status?.live_enabled != true) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Live trading is not authorized for this account. Enable it below to let the bot place real orders.",
                        style = MaterialTheme.typography.bodySmall,
                        color = UmtColors.Warning,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.setLive(true) }, modifier = Modifier.fillMaxWidth().height(44.dp), shape = RoundedCornerShape(12.dp)) {
                        Text("Enable live trading")
                    }
                }
            }
        }

        // OPEN POSITIONS TABLE
        item {
            UmtCard {
                Overline("OPEN POSITIONS")
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth()) {
                    TableCell("SIDE", Modifier.weight(0.9f))
                    TableCell("LOTS", Modifier.weight(0.8f))
                    TableCell("ENTRY", Modifier.weight(1.2f), TextAlign.End)
                    TableCell("P/L", Modifier.weight(1.1f), TextAlign.End)
                    TableCell("STATUS", Modifier.weight(0.9f), TextAlign.End)
                }
                Spacer(Modifier.height(6.dp))
                if (status?.positions.isNullOrEmpty()) {
                    Text("No open positions.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(status?.positions ?: emptyList()) { p ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                TableCell(p.side.uppercase(), Modifier.weight(0.9f), color = if (p.side == "buy") UmtColors.Profit else UmtColors.Loss)
                TableCell(trim(p.volume), Modifier.weight(0.8f))
                TableCell(Formatters.price(p.entry_price), Modifier.weight(1.2f), TextAlign.End)
                TableCell(
                    Formatters.money(p.floating_pnl, currency, signed = true),
                    Modifier.weight(1.1f),
                    TextAlign.End,
                    color = pnlTone(p.floating_pnl).color(),
                )
                TableCell("Open", Modifier.weight(0.9f), TextAlign.End, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // ACCOUNT SUMMARY (real MT5 account state)
        item {
            UmtCard {
                Overline("ACCOUNT")
                Spacer(Modifier.height(8.dp))
                val a = status?.account
                AccountRow("Balance", Formatters.money(a?.balance ?: 0.0, currency))
                AccountRow("Equity", Formatters.money(a?.equity ?: 0.0, currency))
                AccountRow("Margin", Formatters.money(a?.margin ?: 0.0, currency))
                AccountRow("Free Margin", Formatters.money(a?.free_margin ?: 0.0, currency))
                AccountRow("Margin Level (%)", trim(a?.margin_level ?: 0.0))
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = valueColor, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun TableCell(
    text: String,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    Text(text, modifier = modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = color, textAlign = align)
}

@Composable
private fun AccountRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun trim(v: Double): String = if (v == v.toLong().toDouble()) "${v.toLong()}" else v.toString()

private fun formatTimeLeft(seconds: Long?): String {
    if (seconds == null) return "All day"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return when {
        h > 0 -> "${h}h ${m}m"
        m > 0 -> "${m}m ${s}s"
        else -> "${s}s"
    }
}

private fun timeOfDay(iso: String): String = try {
    java.time.Instant.parse(iso).atZone(java.time.ZoneId.systemDefault()).toLocalTime().toString()
} catch (e: Exception) {
    iso.take(16)
}

private fun statusColor(status: String?): Color = when (status) {
    "running" -> UmtColors.Profit
    "paused" -> UmtColors.Warning
    else -> UmtColors.TextMuted
}
