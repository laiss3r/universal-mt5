package com.universalmt5.app.data.remote.api

import com.universalmt5.app.data.model.ApiError
import com.universalmt5.app.data.model.AccountOut
import com.universalmt5.app.data.model.BotConfigIn
import com.universalmt5.app.data.model.BotStatusOut
import com.universalmt5.app.data.model.AccountToken
import com.universalmt5.app.data.model.PairRequest
import com.universalmt5.app.data.model.PairResponse
import com.universalmt5.app.data.model.TokenRequest
import com.universalmt5.app.data.model.AnalysisRequest
import com.universalmt5.app.data.model.AnalysisResult
import com.universalmt5.app.data.model.AiAnalysisOut
import com.universalmt5.app.data.model.BacktestResult
import com.universalmt5.app.data.model.CandleOut
import com.universalmt5.app.data.model.ClosePositionRequest
import com.universalmt5.app.data.model.CommandOut
import com.universalmt5.app.data.model.DashboardSummary
import com.universalmt5.app.data.model.DealOut
import com.universalmt5.app.data.model.EaSessionOut
import com.universalmt5.app.data.model.EmergencyStopRequest
import com.universalmt5.app.data.model.HistorySummary
import com.universalmt5.app.data.model.MessageOut
import com.universalmt5.app.data.model.ModifyPositionRequest
import com.universalmt5.app.data.model.OrderRequest
import com.universalmt5.app.data.model.PositionOut
import com.universalmt5.app.data.model.RiskProfileOut
import com.universalmt5.app.data.model.RiskStatus
import com.universalmt5.app.data.model.StrategyCreateRequest
import com.universalmt5.app.data.model.StrategyOut
import com.universalmt5.app.data.model.StrategyTypeOut
import com.universalmt5.app.data.model.SymbolInfoOut
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** Local-first auth: pair a trading account, then exchange its on-device secret for a token. */
interface AuthApi {
    @POST("auth/pair")
    suspend fun pair(@Body body: PairRequest): Response<PairResponse>

    @POST("auth/token")
    suspend fun token(@Body body: TokenRequest): Response<AccountToken>

    @GET("auth/me")
    suspend fun me(): AccountOut
}

interface AccountApi {
    @GET("accounts/me")
    suspend fun me(): AccountOut

    @GET("accounts/{id}")
    suspend fun get(@Path("id") id: String): AccountOut

    @PATCH("accounts/{id}")
    suspend fun update(@Path("id") id: String, @Body body: JsonObject): AccountOut

    @DELETE("accounts/{id}")
    suspend fun delete(@Path("id") id: String): MessageOut

    @POST("accounts/{id}/rotate-secret")
    suspend fun rotateSecret(@Path("id") id: String): AccountOut

    @POST("accounts/{id}/trading/{enabled}")
    suspend fun setTrading(@Path("id") id: String, @Path("enabled") enabled: Boolean): AccountOut

    @GET("accounts/{id}/sessions")
    suspend fun eaSessions(@Path("id") id: String): List<EaSessionOut>
}

interface TradingApi {
    @POST("trading/orders")
    suspend fun placeOrder(@Body body: OrderRequest): CommandOut

    @POST("trading/positions/close")
    suspend fun closePosition(@Body body: ClosePositionRequest): CommandOut

    @PATCH("trading/positions/{ticket}")
    suspend fun modifyPosition(@Path("ticket") ticket: Long, @Body body: ModifyPositionRequest): CommandOut

    @POST("trading/emergency-stop")
    suspend fun emergencyStop(@Body body: EmergencyStopRequest): JsonObject

    @GET("trading/commands")
    suspend fun commands(@Query("account_id") accountId: String? = null, @Query("limit") limit: Int = 50): List<CommandOut>

    @GET("trading/commands/{id}")
    suspend fun command(@Path("id") id: String): CommandOut

    @POST("trading/commands/{id}/cancel")
    suspend fun cancel(@Path("id") id: String): CommandOut

    @GET("trading/positions")
    suspend fun positions(@Query("account_id") accountId: String? = null): List<PositionOut>

    @GET("trading/history")
    suspend fun history(@Query("account_id") accountId: String? = null, @Query("limit") limit: Int = 100): List<DealOut>

    @GET("trading/history/summary")
    suspend fun historySummary(@Query("account_id") accountId: String? = null): HistorySummary
}

interface MarketApi {
    @GET("market/symbols")
    suspend fun symbols(@Query("account_id") accountId: String? = null): JsonObject

    @GET("market/candles")
    suspend fun candles(
        @Query("symbol") symbol: String,
        @Query("timeframe") timeframe: String,
        @Query("limit") limit: Int = 200,
        @Query("account_id") accountId: String? = null,
    ): List<CandleOut>

    @GET("market/symbols/{symbol}/info")
    suspend fun symbolInfo(@Path("symbol") symbol: String, @Query("account_id") accountId: String? = null): SymbolInfoOut
}

interface RiskApi {
    @GET("risk/{accountId}")
    suspend fun profile(@Path("accountId") accountId: String): RiskProfileOut

    @PUT("risk/{accountId}")
    suspend fun update(@Path("accountId") accountId: String, @Body body: RiskProfileOut): RiskProfileOut

    @GET("risk/{accountId}/status")
    suspend fun status(@Path("accountId") accountId: String): RiskStatus

    @POST("risk/{accountId}/resume")
    suspend fun resume(@Path("accountId") accountId: String): MessageOut
}

interface StrategyApi {
    @GET("strategies/types")
    suspend fun types(): List<StrategyTypeOut>

    @GET("strategies")
    suspend fun list(): List<StrategyOut>

    @POST("strategies")
    suspend fun create(@Body body: StrategyCreateRequest): StrategyOut

    @GET("strategies/{id}")
    suspend fun get(@Path("id") id: String): StrategyOut

    @PATCH("strategies/{id}")
    suspend fun update(@Path("id") id: String, @Body body: JsonObject): StrategyOut

    @DELETE("strategies/{id}")
    suspend fun delete(@Path("id") id: String): MessageOut

    @POST("strategies/{id}/activate")
    suspend fun activate(@Path("id") id: String): StrategyOut

    @POST("strategies/{id}/deactivate")
    suspend fun deactivate(@Path("id") id: String): StrategyOut

    @POST("strategies/{id}/backtest")
    suspend fun backtest(@Path("id") id: String, @Query("symbol") symbol: String? = null, @Query("bars") bars: Int = 1000): BacktestResult

    @POST("strategies/{id}/evaluate")
    suspend fun evaluate(@Path("id") id: String): JsonElement
}

interface AiApi {
    @GET("ai/config")
    suspend fun config(): JsonObject

    @POST("ai/analyze")
    suspend fun analyze(@Body body: AnalysisRequest): AnalysisResult

    @GET("ai/analyses")
    suspend fun analyses(@Query("limit") limit: Int = 20): List<AiAnalysisOut>
}

interface DashboardApi {
    @GET("dashboard")
    suspend fun dashboard(@Query("account_id") accountId: String? = null): DashboardSummary

    @GET("audit/logs")
    suspend fun auditLogs(@Query("limit") limit: Int = 50): JsonElement
}

/** A failed call: HTTP status, parsed API error body (when present) and a user-facing message. */
class ApiException(
    val statusCode: Int,
    val error: ApiError?,
    message: String,
) : Exception(message) {
    val isUnauthorized: Boolean get() = statusCode == 401
    val isNetwork: Boolean get() = statusCode == -1
    val violations: List<String> get() = error?.violations ?: emptyList()

    companion object {
        fun from(response: Response<*>): ApiException {
            val raw = runCatching { response.errorBody()?.string() }.getOrNull()
            val parsed = ApiError.parse(raw)
            val detail = parsed?.detail ?: raw?.take(200)?.ifBlank { null } ?: "Request failed (HTTP ${response.code()})"
            return ApiException(response.code(), parsed, detail)
        }

        fun network(cause: Throwable): ApiException =
            ApiException(-1, null, "Cannot reach the trading server. Check your connection and server URL.")
    }
}

interface BotApi {
    @GET("bot/status")
    suspend fun status(): BotStatusOut

    @GET("bot/config")
    suspend fun config(): BotConfigIn

    @PUT("bot/config")
    suspend fun updateConfig(@Body body: BotConfigIn): BotConfigIn

    @POST("bot/start")
    suspend fun start(): BotStatusOut

    @POST("bot/{action}")
    suspend fun control(@Path("action") action: String): BotStatusOut
}
