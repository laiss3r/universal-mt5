package com.universalmt5.app.data.repo

import com.universalmt5.app.data.local.AccountDao
import com.universalmt5.app.data.local.AccountEntity
import com.universalmt5.app.data.local.AnalysisDao
import com.universalmt5.app.data.local.AnalysisEntity
import com.universalmt5.app.data.local.DealDao
import com.universalmt5.app.data.local.DealEntity
import com.universalmt5.app.data.local.PositionDao
import com.universalmt5.app.data.local.PositionEntity
import com.universalmt5.app.data.local.StrategyDao
import com.universalmt5.app.data.local.StrategyEntity
import com.universalmt5.app.data.local.toEntity
import com.universalmt5.app.data.model.AccountCreateRequest
import com.universalmt5.app.data.model.AccountOut
import com.universalmt5.app.data.model.AnalysisRequest
import com.universalmt5.app.data.model.AnalysisResult
import com.universalmt5.app.data.model.BacktestResult
import com.universalmt5.app.data.model.CandleOut
import com.universalmt5.app.data.model.ClosePositionRequest
import com.universalmt5.app.data.model.CommandOut
import com.universalmt5.app.data.model.DashboardSummary
import com.universalmt5.app.data.model.DealOut
import com.universalmt5.app.data.model.EaSessionOut
import com.universalmt5.app.data.model.EmergencyStopRequest
import com.universalmt5.app.data.model.HistorySummary
import com.universalmt5.app.data.model.ModifyPositionRequest
import com.universalmt5.app.data.model.OrderRequest
import com.universalmt5.app.data.model.PositionOut
import com.universalmt5.app.data.model.RiskProfileOut
import com.universalmt5.app.data.model.RiskStatus
import com.universalmt5.app.data.model.StrategyCreateRequest
import com.universalmt5.app.data.model.StrategyOut
import com.universalmt5.app.data.model.StrategyTypeOut
import com.universalmt5.app.data.model.SymbolInfoOut
import com.universalmt5.app.data.model.SymbolOut
import com.universalmt5.app.data.remote.AppJson
import com.universalmt5.app.data.remote.api.AccountApi
import com.universalmt5.app.data.remote.api.AiApi
import com.universalmt5.app.data.remote.api.ApiException as ApiFailure
import com.universalmt5.app.data.remote.api.DashboardApi
import com.universalmt5.app.data.remote.api.MarketApi
import com.universalmt5.app.data.remote.api.RiskApi
import com.universalmt5.app.data.remote.api.StrategyApi
import com.universalmt5.app.data.remote.api.TradingApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import retrofit2.HttpException
import java.io.IOException

/** Converts transport failures into [ApiException] so ViewModels handle one error type. */
suspend fun <T> apiCall(block: suspend () -> T): T = try {
    block()
} catch (e: HttpException) {
    throw ApiFailure.from(e.response()!!)
} catch (e: IOException) {
    throw ApiFailure.network(e)
} catch (e: IllegalArgumentException) {
    // Retrofit throws IAE for malformed URLs (bad server URL in settings)
    throw ApiFailure(-1, null, "Invalid server URL. Check the address in Settings.")
}

class AccountRepository(private val api: AccountApi, private val dao: AccountDao) {
    val accounts: Flow<List<AccountOut>> = dao.observeAll().map { list -> list.map(AccountEntity::toModel) }

    suspend fun refresh() {
        val remote = apiCall { api.list() }
        dao.upsertAll(remote.map(AccountEntity::from))
        dao.deleteNotIn(remote.map { it.id })
    }

    suspend fun get(id: String): AccountOut = apiCall { api.get(id) }.also { dao.upsertAll(listOf(AccountEntity.from(it))) }
    suspend fun create(body: AccountCreateRequest): AccountOut = apiCall { api.create(body) }.also { refresh() }
    suspend fun update(id: String, body: JsonObject): AccountOut = apiCall { api.update(id, body) }.also { refresh() }
    suspend fun delete(id: String) = apiCall { api.delete(id) }.also { refresh() }
    suspend fun activate(id: String): AccountOut = apiCall { api.activate(id) }.also { refresh() }
    suspend fun rotateSecret(id: String): AccountOut = apiCall { api.rotateSecret(id) }
    suspend fun setTrading(id: String, enabled: Boolean): AccountOut = apiCall { api.setTrading(id, enabled) }.also { refresh() }
    suspend fun eaSessions(id: String): List<EaSessionOut> = apiCall { api.eaSessions(id) }
    suspend fun applyLocal(account: AccountOut) = dao.upsertAll(listOf(AccountEntity.from(account)))
    suspend fun clearCache() = dao.clear()
}

class TradingRepository(private val api: TradingApi, private val positions: PositionDao, private val deals: DealDao) {
    fun positionsFor(accountId: String?): Flow<List<PositionOut>> {
        val source = if (accountId == null) positions.observeAll() else positions.observeForAccount(accountId)
        return source.map { list -> list.map(PositionEntity::toModel) }
    }

    fun dealsFor(accountId: String): Flow<List<DealOut>> = deals.observeForAccount(accountId).map { list -> list.map(DealEntity::toModel) }

    private val _commands = MutableStateFlow<List<CommandOut>>(emptyList())
    val commands: StateFlow<List<CommandOut>> = _commands.asStateFlow()

    suspend fun refreshPositions(accountId: String? = null) {
        val remote = apiCall { api.positions(accountId) }
        positions.clear()
        positions.upsertAll(remote.map(PositionEntity::from))
    }

    suspend fun refreshDeals(accountId: String? = null, limit: Int = 150) {
        val remote = apiCall { api.history(accountId, limit) }
        deals.clear()
        deals.upsertAll(remote.map(DealEntity::from))
    }

    suspend fun refreshCommands(accountId: String? = null) {
        _commands.value = apiCall { api.commands(accountId) }
    }

    suspend fun placeOrder(body: OrderRequest): CommandOut = apiCall { api.placeOrder(body) }.also { refreshCommands(body.account_id) }
    suspend fun closePosition(body: ClosePositionRequest): CommandOut = apiCall { api.closePosition(body) }.also { refreshCommands(body.account_id) }
    suspend fun modifyPosition(ticket: Long, body: ModifyPositionRequest): CommandOut = apiCall { api.modifyPosition(ticket, body) }.also { refreshCommands(body.account_id) }
    suspend fun cancel(commandId: String): CommandOut = apiCall { api.cancel(commandId) }.also { refreshCommands() }
    suspend fun emergencyStop(accountId: String?, closeAll: Boolean): JsonObject = apiCall { api.emergencyStop(EmergencyStopRequest(accountId, closeAll)) }
    suspend fun historySummary(accountId: String?): HistorySummary = apiCall { api.historySummary(accountId) }
    suspend fun clearCache() { positions.clear(); deals.clear(); _commands.value = emptyList() }
}

class MarketRepository(private val api: MarketApi) {
    private val _symbols = MutableStateFlow<List<SymbolOut>>(emptyList())
    val symbols: StateFlow<List<SymbolOut>> = _symbols.asStateFlow()

    private val candleCache = HashMap<String, List<CandleOut>>()
    private val cacheMutex = Mutex()

    suspend fun refreshSymbols(accountId: String? = null) {
        val raw = apiCall { api.symbols(accountId) }
        val list = (raw["symbols"] as? JsonArray)?.mapNotNull { runCatching { AppJson.decodeFromString(SymbolOut.serializer(), it.toString()) }.getOrNull() } ?: emptyList()
        _symbols.value = list
    }

    suspend fun candles(symbol: String, timeframe: String, limit: Int = 200, accountId: String? = null, allowCache: Boolean = true): List<CandleOut> {
        val key = "$symbol:$timeframe"
        cacheMutex.withLock { if (allowCache) candleCache[key]?.let { return it } }
        val fresh = apiCall { api.candles(symbol, timeframe, limit, accountId) }
        cacheMutex.withLock { candleCache[key] = fresh }
        return fresh
    }

    suspend fun invalidate(symbol: String? = null) = cacheMutex.withLock { if (symbol == null) candleCache.clear() else candleCache.keys.removeAll { it.startsWith("$symbol:") } }

    suspend fun symbolInfo(symbol: String, accountId: String? = null): SymbolInfoOut = apiCall { api.symbolInfo(symbol, accountId) }
}

class RiskRepository(private val api: RiskApi) {
    private val profiles = HashMap<String, RiskProfileOut>()
    private val mutex = Mutex()

    suspend fun profile(accountId: String): RiskProfileOut = mutex.withLock { profiles[accountId] }
        ?: apiCall { api.profile(accountId) }.also { fetched -> mutex.withLock { profiles[accountId] = fetched } }

    suspend fun update(accountId: String, body: RiskProfileOut): RiskProfileOut = apiCall { api.update(accountId, body) }.also { saved -> mutex.withLock { profiles[accountId] = saved } }
    suspend fun status(accountId: String): RiskStatus = apiCall { api.status(accountId) }
    suspend fun resume(accountId: String) = apiCall { api.resume(accountId) }
    suspend fun invalidate(accountId: String? = null) = mutex.withLock { if (accountId == null) profiles.clear() else profiles.remove(accountId) }
}

class StrategyRepository(private val api: StrategyApi, private val dao: StrategyDao) {
    val strategies: Flow<List<StrategyOut>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    private val _types = MutableStateFlow<List<StrategyTypeOut>>(emptyList())
    val types: StateFlow<List<StrategyTypeOut>> = _types.asStateFlow()

    private fun StrategyEntity.toModel() = StrategyOut(
        id = id, account_id = accountId, name = name, strategy_type = strategyType, timeframe = timeframe,
        symbols = symbolsJson.split(",").map { it.trim() }.filter { it.isNotEmpty() },
        params = runCatching { AppJson.parseToJsonElement(paramsJson) as JsonObject }.getOrDefault(JsonObject(emptyMap())),
        mode = mode, is_active = isActive,
        last_signal = lastSignalJson?.let { runCatching { AppJson.parseToJsonElement(it) as JsonObject }.getOrNull() },
        last_signal_bar = lastSignalBar, last_evaluated_at = lastEvaluatedAt,
        stats = statsJson?.let { runCatching { AppJson.parseToJsonElement(it) as JsonObject }.getOrNull() },
        created_at = createdAt, updated_at = updatedAt,
    )

    suspend fun refreshTypes() { _types.value = apiCall { api.types() } }
    suspend fun refresh() {
        val remote = apiCall { api.list() }
        dao.upsertAll(remote.map { it.toEntity() })
        dao.deleteNotIn(remote.map { it.id })
    }
    suspend fun get(id: String): StrategyOut = apiCall { api.get(id) }
    suspend fun create(body: StrategyCreateRequest): StrategyOut = apiCall { api.create(body) }.also { refresh() }
    suspend fun update(id: String, body: JsonObject): StrategyOut = apiCall { api.update(id, body) }.also { refresh() }
    suspend fun delete(id: String) = apiCall { api.delete(id) }.also { refresh() }
    suspend fun activate(id: String): StrategyOut = apiCall { api.activate(id) }.also { refresh() }
    suspend fun deactivate(id: String): StrategyOut = apiCall { api.deactivate(id) }.also { refresh() }
    suspend fun backtest(id: String, symbol: String? = null): BacktestResult = apiCall { api.backtest(id, symbol) }
    suspend fun clearCache() = dao.clear()
}

class AiRepository(private val api: AiApi, private val dao: AnalysisDao) {
    val history: Flow<List<Pair<AnalysisEntity, AnalysisResult?>>> = dao.observeRecent().map { list ->
        list.map { it to runCatching { AppJson.decodeFromString(AnalysisResult.serializer(), it.resultJson) }.getOrNull() }
    }

    suspend fun analyze(request: AnalysisRequest): AnalysisResult {
        val result = apiCall { api.analyze(request) }
        dao.insert(
            AnalysisEntity(
                id = "${request.symbol}-${System.nanoTime()}",
                accountId = request.account_id, symbol = result.symbol, timeframe = result.timeframe, question = request.question,
                provider = result.provider, model = result.model, resultJson = AppJson.encodeToString(AnalysisResult.serializer(), result),
                createdAt = result.generated_at,
            ),
        )
        return result
    }

    suspend fun clearCache() = dao.clear()
}

class DashboardRepository(private val api: DashboardApi) {
    suspend fun load(accountId: String?): DashboardSummary = apiCall { api.dashboard(accountId) }
}

/** Convenience so ViewModels can surface "not connected" without special-casing. */
val AccountOut.isOnline: Boolean get() = status.equals("online", ignoreCase = true)
