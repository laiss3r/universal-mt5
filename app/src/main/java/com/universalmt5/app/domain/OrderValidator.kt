package com.universalmt5.app.domain

import com.universalmt5.app.data.model.AccountOut
import com.universalmt5.app.data.model.RiskProfileOut
import com.universalmt5.app.data.model.SymbolInfoOut

enum class Side { BUY, SELL }

data class OrderDraft(
    val account: AccountOut,
    val symbol: String,
    val side: Side,
    val lots: Double?,
    val stopLossPoints: Double?,
    val takeProfitPoints: Double?,
)

sealed interface OrderProblem {
    val message: String
    data class Blocking(override val message: String) : OrderProblem
    data class Warning(override val message: String) : OrderProblem
}

data class OrderValidation(val problems: List<OrderProblem>) {
    val blocking: List<OrderProblem.Blocking> get() = problems.filterIsInstance<OrderProblem.Blocking>()
    val warnings: List<OrderProblem.Warning> get() = problems.filterIsInstance<OrderProblem.Warning>()
    val isValid: Boolean get() = blocking.isEmpty()
}

/** Client-side pre-flight checks so users get instant feedback before the server's risk engine runs. */
object OrderValidator {
    fun validate(draft: OrderDraft, profile: RiskProfileOut, spec: SymbolInfoOut?, withinSchedule: Boolean): OrderValidation {
        val problems = mutableListOf<OrderProblem>()
        if (draft.symbol.isBlank()) problems += OrderProblem.Blocking("Choose a symbol")
        if (!draft.account.trading_enabled) problems += OrderProblem.Blocking("Trading is disabled for this account")
        if (!draft.account.isOnline()) problems += OrderProblem.Blocking("Account is offline — the EA is not connected")
        if (draft.account.open_positions >= profile.max_open_positions) problems += OrderProblem.Blocking("Maximum open positions reached")
        val needsStop = profile.require_stop_loss && (draft.stopLossPoints == null || draft.stopLossPoints <= 0)
        if (needsStop) problems += OrderProblem.Blocking("A stop loss is required by the risk profile")
        if (profile.sizing_mode == "risk_percent" && spec == null) {
            problems += OrderProblem.Warning("Symbol specifications not synced yet; the server will size the order")
        }
        if (draft.lots != null && (draft.lots < profile.min_lot || draft.lots > profile.max_lot)) {
            problems += OrderProblem.Blocking("Lot size must be between ${profile.min_lot} and ${profile.max_lot}")
        }
        if (draft.lots != null && spec != null && (draft.lots < spec.min_lot || draft.lots > spec.max_lot)) {
            problems += OrderProblem.Blocking("Lot size must be between ${spec.min_lot} and ${spec.max_lot} for ${draft.symbol}")
        }
        if (draft.takeProfitPoints != null && draft.stopLossPoints != null && draft.takeProfitPoints <= 0) {
            problems += OrderProblem.Blocking("Take profit must be positive")
        }
        if (profile.schedule_enabled && !withinSchedule) problems += OrderProblem.Blocking("Outside the trading schedule")
        if (draft.account.account_type == "real") {
            problems += OrderProblem.Warning("This is a live account — orders use real money")
        }
        return OrderValidation(problems)
    }

    /** Stop loss sits on the losing side of the entry, take profit on the winning side. */
    fun absolutePrices(draft: OrderDraft, spec: SymbolInfoOut?): Pair<Double?, Double?> {
        if (spec == null) return null to null
        val entry = if (draft.side == Side.BUY) spec.ask else spec.bid
        val point = spec.point
        val slUp = draft.side == Side.SELL
        val tpUp = draft.side == Side.BUY
        val sl = draft.stopLossPoints?.let { roundToTick(RiskCalculator.priceFromPoints(entry, it, point, up = slUp), spec) }
        val tp = draft.takeProfitPoints?.let { roundToTick(RiskCalculator.priceFromPoints(entry, it, point, up = tpUp), spec) }
        return sl to tp
    }

    fun roundToTick(price: Double, spec: SymbolInfoOut): Double {
        val tick = if (spec.tick_size > 0) spec.tick_size else spec.point
        val ticks = Math.round(price / tick)
        val value = ticks * tick
        val factor = Math.pow(10.0, spec.digits.toDouble())
        return Math.round(value * factor) / factor
    }

    fun AccountOut.isOnline(): Boolean = status.equals("online", ignoreCase = true)
}
