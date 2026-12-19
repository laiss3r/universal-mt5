package com.universalmt5.app.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import com.universalmt5.app.data.remote.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Serialized exactly as the Universal MT5 backend (FastAPI/pydantic) emits it. */

/**
 * Display shim for the active, locally-stored MT5 account. The app has no cloud user login; this
 * simply surfaces the active account's name so screens can render a friendly header.
 */
@Serializable
data class UserOut(
    val id: String,
    val email: String = "",
    val display_name: String,
    val is_active: Boolean = true,
    val active_account_id: String? = null,
    val preferences: JsonObject? = null,
    val created_at: String = "",
)

/** Pair a trading account (relay channel). No login credentials are sent — they stay on-device. */
@Serializable
data class PairRequest(
    val name: String,
    val broker: String,
    val account_type: String = "demo",
    val currency: String = "USD",
    val leverage: Int = 0,
)

@Serializable
data class PairResponse(
    val account_id: String,
    val api_secret: String,
    val name: String,
)

/** Exchange the on-device pairing secret for a short-lived account token (the local 'login'). */
@Serializable
data class TokenRequest(val account_id: String, val api_secret: String)

@Serializable
data class AccountToken(
    val access_token: String,
    val token_type: String = "bearer",
    val expires_in: Long,
    val account_id: String,
)

@Serializable
data class AccountOut(
    val id: String,
    val name: String,
    val broker: String,
    val account_type: String = "demo",
    val currency: String = "USD",
    val leverage: Int = 0,
    val status: String = "offline",
    val ea_secret_hint: String = "",
    val last_heartbeat_at: String? = null,
    val last_error: String = "",
    val trading_enabled: Boolean = true,
    val balance: Double = 0.0,
    val equity: Double = 0.0,
    val margin: Double = 0.0,
    val free_margin: Double = 0.0,
    val open_positions: Int = 0,
    val day_pnl: Double = 0.0,
    val created_at: String,
    /** Only present in the pair / rotate-secret responses. */
    val ea_secret: String? = null,
)

@Serializable
data class ScheduleWindow(val days: List<Int>, val start: String, val end: String)

@Serializable
data class RiskProfileOut(
    val id: String? = null,
    val account_id: String? = null,
    val sizing_mode: String = "fixed_lot",
    val fixed_lot: Double = 0.01,
    val risk_percent: Double = 1.0,
    val min_lot: Double = 0.01,
    val max_lot: Double = 1.0,
    val max_daily_loss_percent: Double = 5.0,
    val max_drawdown_percent: Double = 15.0,
    val max_open_positions: Int = 5,
    val require_stop_loss: Boolean = true,
    val schedule_enabled: Boolean = false,
    val schedule_timezone: String = "UTC",
    val schedule: List<ScheduleWindow> = emptyList(),
    val break_even_enabled: Boolean = false,
    val break_even_trigger_points: Int = 200,
    val break_even_offset_points: Int = 20,
    val trailing_enabled: Boolean = false,
    val trailing_start_points: Int = 300,
    val trailing_distance_points: Int = 150,
    val updated_at: String? = null,
)

@Serializable
data class RiskStatus(
    val account_id: String,
    val trading_enabled: Boolean,
    val open_positions: Int,
    val max_open_positions: Int,
    val daily_loss_percent: Double,
    val max_daily_loss_percent: Double,
    val drawdown_percent: Double,
    val max_drawdown_percent: Double,
    val within_schedule: Boolean,
    val schedule_enabled: Boolean,
    val limits_ok: Boolean,
    val reasons: List<String> = emptyList(),
)

@Serializable
data class OrderRequest(
    val account_id: String,
    val symbol: String,
    val side: String,
    val volume: Double? = null,
    val sl: Double? = null,
    val tp: Double? = null,
    val client_order_id: String? = null,
    val comment: String = "",
)

@Serializable
data class ClosePositionRequest(val account_id: String, val ticket: Long, val volume: Double? = null, val client_order_id: String? = null)

@Serializable
data class ModifyPositionRequest(val account_id: String, val sl: Double? = null, val tp: Double? = null)

@Serializable
data class EmergencyStopRequest(val account_id: String? = null, val close_all: Boolean = false)

@Serializable
data class CommandOut(
    val id: String,
    val account_id: String,
    val client_order_id: String,
    val action: String,
    val side: String,
    val symbol: String,
    val volume: Double,
    val sl: Double,
    val tp: Double,
    val position_ticket: Long = 0,
    val source: String = "manual",
    val is_automated: Boolean = false,
    val status: String,
    val reason: String = "",
    val risk_check: JsonObject? = null,
    val result: JsonObject? = null,
    val created_at: String,
    val dispatched_at: String? = null,
    val completed_at: String? = null,
)

@Serializable
data class PositionOut(
    val id: String,
    val account_id: String,
    val ticket: Long,
    val symbol: String,
    val side: String,
    val volume: Double,
    val open_price: Double,
    val current_price: Double = 0.0,
    val sl: Double = 0.0,
    val tp: Double = 0.0,
    val profit: Double = 0.0,
    val swap: Double = 0.0,
    val commission: Double = 0.0,
    val net_profit: Double = 0.0,
    val magic: Long = 0,
    val comment: String = "",
    val opened_at: String,
    val updated_at: String,
)

@Serializable
data class DealOut(
    val id: String,
    val account_id: String,
    val deal_ticket: Long,
    val order_ticket: Long = 0,
    val symbol: String,
    val side: String,
    val entry: String,
    val volume: Double,
    val price: Double,
    val profit: Double = 0.0,
    val commission: Double = 0.0,
    val swap: Double = 0.0,
    val balance: Double = 0.0,
    val net_profit: Double = 0.0,
    val magic: Long = 0,
    val comment: String = "",
    val reason: String = "",
    val occurred_at: String,
)

@Serializable
data class HistorySummary(
    val total_deals: Int = 0,
    val closed_trades: Int = 0,
    val net_profit: Double = 0.0,
    val gross_profit: Double = 0.0,
    val gross_loss: Double = 0.0,
    val win_rate: Double = 0.0,
    val profit_factor: Double = 0.0,
    val commission: Double = 0.0,
    val swap: Double = 0.0,
)

@Serializable
data class CandleOut(
    val symbol: String,
    val timeframe: String,
    val time: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val tick_volume: Long = 0,
)

@Serializable
data class SymbolOut(
    val symbol: String,
    val bid: Double = 0.0,
    val ask: Double = 0.0,
    val digits: Int = 5,
    val last_price: Double = 0.0,
    val last_change: Double = 0.0,
    val last_change_percent: Double = 0.0,
    val last_time: Long = 0,
    val timeframes: List<String> = emptyList(),
)

@Serializable
data class SymbolInfoOut(
    val symbol: String,
    val description: String = "",
    val digits: Int = 5,
    val point: Double,
    val tick_size: Double,
    val tick_value: Double,
    val lot_step: Double,
    val min_lot: Double,
    val max_lot: Double,
    val contract_size: Double,
    val bid: Double = 0.0,
    val ask: Double = 0.0,
    val spread: Int = 0,
    val trading_mode: String = "enabled",
)

@Serializable
data class StrategyOut(
    val id: String,
    val account_id: String,
    val name: String,
    val strategy_type: String,
    val timeframe: String = "M15",
    val symbols: List<String> = emptyList(),
    val params: JsonObject = JsonObject(emptyMap()),
    val mode: String = "demo",
    val is_active: Boolean = false,
    val last_signal: JsonObject? = null,
    val last_signal_bar: Long = 0,
    val last_evaluated_at: String? = null,
    val stats: JsonObject? = null,
    val created_at: String,
    val updated_at: String,
)

@Serializable
data class StrategyTypeOut(val type: String, val default_params: JsonObject, val min_bars: Int)

@Serializable
data class StrategyCreateRequest(
    val account_id: String,
    val name: String,
    val strategy_type: String,
    val timeframe: String = "M15",
    val symbols: List<String>,
    val params: JsonObject = JsonObject(emptyMap()),
    val mode: String = "demo",
    val is_active: Boolean = false,
)

@Serializable
data class BacktestTrade(
    val side: String,
    val entry_time: Long,
    val entry_price: Double,
    val exit_time: Long,
    val exit_price: Double,
    val exit_reason: String,
    val volume: Double,
    val profit: Double,
)

@Serializable
data class BacktestResult(
    val strategy_id: String? = null,
    val symbol: String? = null,
    val timeframe: String? = null,
    val bars: Int,
    val trades: Int,
    val wins: Int,
    val losses: Int,
    val win_rate: Double,
    val net_profit: Double,
    val gross_profit: Double,
    val gross_loss: Double,
    val profit_factor: Double,
    val max_drawdown: Double,
    val max_drawdown_percent: Double,
    val trade_log: List<BacktestTrade> = emptyList(),
)

@Serializable
data class IndicatorSnapshot(
    val close: Double,
    val sma20: Double? = null,
    val sma50: Double? = null,
    val ema12: Double? = null,
    val ema26: Double? = null,
    val rsi14: Double? = null,
    val macd: Double? = null,
    val macd_signal: Double? = null,
    val macd_hist: Double? = null,
    val bb_upper: Double? = null,
    val bb_lower: Double? = null,
    val atr14: Double? = null,
    val high20: Double? = null,
    val low20: Double? = null,
)

@Serializable
data class KeyLevel(val type: String, val price: Double, val note: String = "")

@Serializable
data class AnalysisResult(
    val symbol: String,
    val timeframe: String,
    val provider: String,
    val model: String,
    val generated_at: String,
    val summary: String,
    val trend: String,
    val momentum: String,
    val volatility: String,
    val indicators: IndicatorSnapshot,
    val key_levels: List<KeyLevel> = emptyList(),
    val signal_explanations: List<String> = emptyList(),
    val strategy_recommendations: List<String> = emptyList(),
    val risk_analysis: List<String> = emptyList(),
    val performance_summary: String? = null,
    val disclaimer: String,
    val fallback: Boolean = false,
)

@Serializable
data class AnalysisRequest(
    val symbol: String,
    val timeframe: String = "M15",
    val account_id: String? = null,
    val question: String = "",
)

@Serializable
data class AiAnalysisOut(
    val id: String,
    val account_id: String? = null,
    val symbol: String,
    val timeframe: String,
    val question: String = "",
    val provider: String,
    val model: String = "",
    val result: JsonObject,
    val created_at: String,
)

@Serializable
data class EquityPoint(val time: String, val balance: Double, val equity: Double)

@Serializable
data class PositionSummary(
    val open_positions: Int,
    val floating_pnl: Double,
    val buy_count: Int = 0,
    val sell_count: Int = 0,
)

@Serializable
data class DashboardSummary(
    val accounts: List<AccountOut> = emptyList(),
    val active_account: AccountOut? = null,
    val positions: PositionSummary = PositionSummary(0, 0.0),
    val today_pnl: Double = 0.0,
    val equity_curve: List<EquityPoint> = emptyList(),
    val active_strategies: Int = 0,
    val recent_commands: List<JsonObject> = emptyList(),
    val risk_status: JsonObject? = null,
    val market: List<SymbolOut> = emptyList(),
    val generated_at: String = "",
)

@Serializable
data class SessionOut(val id: String, val created_at: String, val expires_at: String, val ip: String, val user_agent: String = "")

@Serializable
data class MessageOut(val message: String, val details: JsonObject? = null)

@Serializable
data class EaSessionOut(val id: String, val ip: String, val terminal: String, val client_version: String, val connected_at: String, val last_seen_at: String)

/** Generic envelope for live WebSocket messages: {"type": "...", "data": {...}}. */
@Serializable
data class WsEvent(val type: String, val data: JsonElement? = null) {
    val dataObject: JsonObject? get() = (data as? JsonObject)
    fun string(key: String): String? = dataObject?.get(key)?.let { (it as? JsonPrimitive)?.content }
    fun double(key: String): Double? = dataObject?.get(key)?.jsonPrimitive?.let { it.content.toDoubleOrNull() }
    fun bool(key: String): Boolean? = dataObject?.get(key)?.jsonPrimitive?.booleanOrNull
    fun obj(key: String): JsonObject? = dataObject?.get(key)?.jsonObject
}

@Serializable
data class ApiError(val detail: String, val code: String? = null, val extra: JsonObject? = null) {
    val violations: List<String>
        get() = extra?.get("violations")?.jsonArrayOrNull()?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()

    companion object {
        fun parse(body: String?): ApiError? = runCatching { AppJson.decodeFromString<ApiError>(body ?: "") }.getOrNull()
    }
}

private fun JsonElement.jsonArrayOrNull(): JsonArray? = this as? JsonArray

@Serializable
data class BotStatsOut(
    val total_orders: Int = 0,
    val open_positions: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val win_rate: Double = 0.0,
    val realized_profit: Double = 0.0,
    val floating_profit: Double = 0.0,
    val total_profit: Double = 0.0,
    val equity: Double = 0.0,
    val balance: Double = 0.0,
    val consecutive_losses: Int = 0,
    val last_order_at: String? = null,
    val last_entry_price: Double? = null,
    val last_side: String? = null,
    val last_volume: Double? = null,
    val last_closed: String? = null,
    val last_profit: Double? = null,
    val last_loss: Double? = null,
)

@Serializable
data class BotPositionOut(
    val ticket: Long,
    val symbol: String,
    val side: String,
    val volume: Double,
    val entry_price: Double = 0.0,
    val current_price: Double = 0.0,
    val floating_pnl: Double = 0.0,
    val status: String = "open",
    val sl: Double = 0.0,
    val tp: Double = 0.0,
)

@Serializable
data class BotAccountOut(
    val equity: Double = 0.0,
    val balance: Double = 0.0,
    val currency: String = "USD",
    val margin: Double = 0.0,
    val free_margin: Double = 0.0,
    val margin_level: Double = 0.0,
)

@Serializable
data class BotStatusOut(
    val status: String = "stopped",
    val symbol: String = "",
    val strategy: String = "",
    val timeframe: String = "",
    val live_enabled: Boolean = false,
    val started_at: String? = null,
    val duration: String = "",
    val daily_profit_target: Double = 0.0,
    val daily_realized: Double = 0.0,
    val progress_percent: Double = 0.0,
    val time_left_seconds: Long? = null,
    val lots_min: Double = 0.0,
    val lots_max: Double = 0.0,
    val stats: BotStatsOut = BotStatsOut(),
    val positions: List<BotPositionOut> = emptyList(),
    val account: BotAccountOut = BotAccountOut(),
)

@Serializable
data class BotConfigIn(
    val symbol: String = "XAUUSD",
    val strategy: String = "chris1_scalper",
    val timeframe: String = "M1",
    val lot: Double = 0.01,
    val min_lot: Double = 0.01,
    val max_lot: Double = 0.5,
    val risk_percent: Double = 1.0,
    val max_open_positions: Int = 5,
    val max_positions_per_symbol: Int = 3,
    val max_total_lots: Double = 5.0,
    val max_daily_loss_percent: Double = 5.0,
    val max_drawdown_percent: Double = 15.0,
    val max_consecutive_losses: Int = 4,
    val take_profit_points: Double = 0.0,
    val stop_loss_points: Double = 0.0,
    val max_hold_seconds: Double = 300.0,
    val partial_close_points: Double = 0.0,
    val partial_close_ratio: Double = 0.5,
    val close_on_reverse: Boolean = true,
    val daily_profit_target: Double = 300.0,
    val session_start: String? = null,
    val session_end: String? = null,
    val live_enabled: Boolean = false,
)
