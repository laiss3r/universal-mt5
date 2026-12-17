package com.universalmt5.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.universalmt5.app.data.model.AccountOut
import com.universalmt5.app.data.model.DealOut
import com.universalmt5.app.data.model.PositionOut
import com.universalmt5.app.data.model.StrategyOut

/*
 * Room caches the last server state so the UI renders instantly and survives brief offline periods.
 * The network is always the source of truth; every refresh replaces the cache for the owning account.
 */

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val broker: String,
    val accountLogin: Long,
    val server: String,
    val accountType: String,
    val currency: String,
    val leverage: Int,
    val status: String,
    val eaSecretHint: String,
    val lastHeartbeatAt: String?,
    val lastError: String,
    val tradingEnabled: Boolean,
    val balance: Double,
    val equity: Double,
    val margin: Double,
    val freeMargin: Double,
    val openPositions: Int,
    val dayPnl: Double,
    val createdAt: String,
) {
    fun toModel(): AccountOut = AccountOut(
        id, name, broker, accountLogin, server, accountType, currency, leverage, status, eaSecretHint, lastHeartbeatAt, lastError,
        tradingEnabled, balance, equity, margin, freeMargin, openPositions, dayPnl, createdAt,
    )

    companion object {
        fun from(m: AccountOut) = AccountEntity(
            m.id, m.name, m.broker, m.account_login, m.server, m.account_type, m.currency, m.leverage, m.status, m.ea_secret_hint,
            m.last_heartbeat_at, m.last_error, m.trading_enabled, m.balance, m.equity, m.margin, m.free_margin, m.open_positions,
            m.day_pnl, m.created_at,
        )
    }
}

@Entity(tableName = "positions", indices = [androidx.room.Index("accountId")])
data class PositionEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val ticket: Long,
    val symbol: String,
    val side: String,
    val volume: Double,
    val openPrice: Double,
    val currentPrice: Double,
    val sl: Double,
    val tp: Double,
    val profit: Double,
    val swap: Double,
    val commission: Double,
    val netProfit: Double,
    val magic: Long,
    val comment: String,
    val openedAt: String,
    val updatedAt: String,
) {
    fun toModel() = PositionOut(
        id, accountId, ticket, symbol, side, volume, openPrice, currentPrice, sl, tp, profit, swap, commission, netProfit, magic, comment, openedAt, updatedAt,
    )

    companion object {
        fun from(m: PositionOut) = PositionEntity(
            m.id, m.account_id, m.ticket, m.symbol, m.side, m.volume, m.open_price, m.current_price, m.sl, m.tp, m.profit, m.swap,
            m.commission, m.net_profit, m.magic, m.comment, m.opened_at, m.updated_at,
        )
    }
}

@Entity(tableName = "deals", indices = [androidx.room.Index("accountId"), androidx.room.Index("occurredAt")])
data class DealEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val dealTicket: Long,
    val orderTicket: Long,
    val symbol: String,
    val side: String,
    val entry: String,
    val volume: Double,
    val price: Double,
    val profit: Double,
    val commission: Double,
    val swap: Double,
    val balance: Double,
    val netProfit: Double,
    val magic: Long,
    val comment: String,
    val reason: String,
    val occurredAt: String,
) {
    fun toModel() = DealOut(
        id, accountId, dealTicket, orderTicket, symbol, side, entry, volume, price, profit, commission, swap, balance, netProfit, magic, comment, reason, occurredAt,
    )

    companion object {
        fun from(m: DealOut) = DealEntity(
            m.id, m.account_id, m.deal_ticket, m.order_ticket, m.symbol, m.side, m.entry, m.volume, m.price, m.profit, m.commission, m.swap,
            m.balance, m.net_profit, m.magic, m.comment, m.reason, m.occurred_at,
        )
    }
}

@Entity(tableName = "strategies", indices = [androidx.room.Index("accountId")])
data class StrategyEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val name: String,
    val strategyType: String,
    val timeframe: String,
    val symbolsJson: String,
    val paramsJson: String,
    val mode: String,
    val isActive: Boolean,
    val lastSignalJson: String?,
    val lastSignalBar: Long,
    val lastEvaluatedAt: String?,
    val statsJson: String?,
    val createdAt: String,
    val updatedAt: String,
)

@Entity(tableName = "analyses")
data class AnalysisEntity(
    @PrimaryKey val id: String,
    val accountId: String?,
    val symbol: String,
    val timeframe: String,
    val question: String,
    val provider: String,
    val model: String,
    val resultJson: String,
    val createdAt: String,
)

/** Converters for the few list/JSON columns. */
object RoomConverters {
    fun symbolsToJson(list: List<String>): String = list.joinToString(",")
    fun symbolsFromJson(raw: String): List<String> = if (raw.isBlank()) emptyList() else raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

fun StrategyOut.toEntity(): StrategyEntity = StrategyEntity(
    id = id, accountId = account_id, name = name, strategyType = strategy_type, timeframe = timeframe,
    symbolsJson = RoomConverters.symbolsToJson(symbols), paramsJson = params.toString(), mode = mode, isActive = is_active,
    lastSignalJson = last_signal?.toString(), lastSignalBar = last_signal_bar, lastEvaluatedAt = last_evaluated_at,
    statsJson = stats?.toString(), createdAt = created_at, updatedAt = updated_at,
)
