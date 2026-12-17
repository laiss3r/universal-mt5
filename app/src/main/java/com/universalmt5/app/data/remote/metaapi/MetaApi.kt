package com.universalmt5.app.data.remote.metaapi

import com.universalmt5.app.data.remote.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * A minimal client for the MetaApi cloud REST API (metaapi.cloud) — the service that speaks the
 * proprietary MT5 broker protocol so any app can connect to an MT5 account from the cloud.
 *
 * Endpoints follow the documented MetaApi client API (new-york region):
 *   GET  /users/current/accounts/{id}/account-information
 *   GET  /users/current/accounts/{id}/positions
 *   POST /users/current/accounts/{id}/trade
 *   GET  /users/current/accounts/{id}/history-deals/time/{start}/{end}
 *
 * A real MetaApi token is required to use this; without one the app falls back to the built-in
 * demo feed. Region endpoints other than new-york are on the MetaApi "API access" page.
 */
@Serializable
data class MetaAccountInfo(
    val broker: String = "",
    val currency: String = "USD",
    val server: String = "",
    val balance: Double = 0.0,
    val equity: Double = 0.0,
    val margin: Double = 0.0,
    @SerialName("freeMargin") val freeMargin: Double = 0.0,
    val leverage: Int = 0,
    @SerialName("tradeAllowed") val tradeAllowed: Boolean = true,
    val name: String = "",
    val login: Long = 0L,
    val type: String = "",
)

@Serializable
data class MetaPosition(
    val id: String = "",
    val type: String = "",           // POSITION_TYPE_BUY / POSITION_TYPE_SELL
    val symbol: String = "",
    val time: String = "",
    @SerialName("openPrice") val openPrice: Double = 0.0,
    @SerialName("currentPrice") val currentPrice: Double = 0.0,
    @SerialName("stopLoss") val stopLoss: Double = 0.0,
    @SerialName("takeProfit") val takeProfit: Double = 0.0,
    val volume: Double = 0.0,
    val swap: Double = 0.0,
    val profit: Double = 0.0,
    val commission: Double = 0.0,
    val magic: Long = 0L,
    val comment: String = "",
)

@Serializable
data class MetaDeal(
    val ticket: String = "",
    val symbol: String = "",
    val type: String = "",
    val volume: Double = 0.0,
    val price: Double = 0.0,
    val profit: Double = 0.0,
    val commission: Double = 0.0,
    val swap: Double = 0.0,
    val time: String = "",
    val comment: String = "",
)

@Serializable
data class MetaTradeResponse(
    @SerialName("orderId") val orderId: String? = null,
    @SerialName("positionId") val positionId: String? = null,
    @SerialName("stringCode") val stringCode: String? = null,
    val error: String? = null,
)

class MetaApiService(
    private val apiToken: String,
    private val http: OkHttpClient,
    private val json: Json = AppJson,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    companion object {
        const val DEFAULT_BASE_URL = "https://mt-client-api-v1.new-york.agiliumtrade.ai"
    }

    private suspend fun call(method: String, path: String, body: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val requestBuilder = Request.Builder()
                    .url(baseUrl + path)
                    .header("auth-token", apiToken)
                    .header("Accept", "application/json")
                if (body != null) {
                    requestBuilder.header("Content-Type", "application/json")
                    requestBuilder.method(method, body.toRequestBody("application/json".toMediaType()))
                } else {
                    requestBuilder.method(method, null)
                }
                http.newCall(requestBuilder.build()).execute().use { resp ->
                    val text = resp.body?.string() ?: ""
                    if (resp.code in 200..299) text
                    else throw MetaApiException(resp.code, text)
                }
            }
        }

    suspend fun accountInformation(accountId: String): Result<MetaAccountInfo> =
        call("GET", "/users/current/accounts/$accountId/account-information").mapCatching {
            json.decodeFromString(MetaAccountInfo.serializer(), it)
        }

    suspend fun positions(accountId: String): Result<List<MetaPosition>> =
        call("GET", "/users/current/accounts/$accountId/positions").mapCatching {
            json.decodeFromString(ListSerializer(MetaPosition.serializer()), it)
        }

    suspend fun historyDeals(accountId: String, startIso: String, endIso: String): Result<List<MetaDeal>> =
        call("GET", "/users/current/accounts/$accountId/history-deals/time/$startIso/$endIso").mapCatching {
            json.decodeFromString(ListSerializer(MetaDeal.serializer()), it)
        }

    suspend fun marketOrder(accountId: String, side: String, symbol: String, volume: Double, sl: Double?, tp: Double?): Result<MetaTradeResponse> {
        val actionType = if (side == "buy") "ORDER_TYPE_BUY" else "ORDER_TYPE_SELL"
        val payload = buildTrade(actionType, symbol = symbol, volume = volume, sl = sl, tp = tp)
        return trade(accountId, payload)
    }

    suspend fun closePosition(accountId: String, positionId: String, volume: Double? = null): Result<MetaTradeResponse> {
        val payload = buildJson(
            "actionType" to "\"POSITION_CLOSE\"",
            "positionId" to "\"$positionId\"",
            "volume" to (volume?.toString() ?: "null"),
        )
        return trade(accountId, payload)
    }

    suspend fun modifyPosition(accountId: String, positionId: String, sl: Double?, tp: Double?): Result<MetaTradeResponse> {
        val payload = buildJson(
            "actionType" to "\"POSITION_MODIFY\"",
            "positionId" to "\"$positionId\"",
            "stopLoss" to (sl?.toString() ?: "null"),
            "takeProfit" to (tp?.toString() ?: "null"),
        )
        return trade(accountId, payload)
    }

    private suspend fun trade(accountId: String, payload: String): Result<MetaTradeResponse> =
        call("POST", "/users/current/accounts/$accountId/trade", payload).mapCatching {
            json.decodeFromString(MetaTradeResponse.serializer(), it)
        }

    private fun buildTrade(actionType: String, symbol: String, volume: Double, sl: Double?, tp: Double?): String =
        buildJson(
            "actionType" to "\"$actionType\"",
            "symbol" to "\"$symbol\"",
            "volume" to volume.toString(),
            "stopLoss" to (sl?.toString() ?: "null"),
            "takeProfit" to (tp?.toString() ?: "null"),
        )

    private fun buildJson(vararg pairs: Pair<String, String>): String =
        pairs.joinToString(",", "{", "}") { (k, v) -> "\"$k\":$v" }
}

class MetaApiException(val status: Int, message: String) : Exception(message)
