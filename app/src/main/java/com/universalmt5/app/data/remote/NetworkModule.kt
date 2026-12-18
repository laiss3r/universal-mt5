package com.universalmt5.app.data.remote

import android.content.Context
import com.universalmt5.app.BuildConfig
import com.universalmt5.app.data.local.LocalAccountStore
import com.universalmt5.app.data.local.SettingsStore
import com.universalmt5.app.data.local.SecureLocalAccountStore
import com.universalmt5.app.data.remote.api.AccountApi
import com.universalmt5.app.data.remote.api.AiApi
import com.universalmt5.app.data.remote.api.AuthApi
import com.universalmt5.app.data.remote.api.BotApi
import com.universalmt5.app.data.remote.api.DashboardApi
import com.universalmt5.app.data.remote.api.MarketApi
import com.universalmt5.app.data.remote.api.RiskApi
import com.universalmt5.app.data.remote.api.StrategyApi
import com.universalmt5.app.data.remote.api.TradingApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

/** Wires OkHttp, Retrofit and the session together. One instance per process (see AppContainer). */
class NetworkModule(
    context: Context,
    val settings: SettingsStore,
    private val json: Json = AppJson,
    accountStoreOverride: LocalAccountStore? = null,
    enableLogging: Boolean = BuildConfig.DEBUG_HTTP,
) {
    val accountStore: LocalAccountStore = accountStoreOverride ?: SecureLocalAccountStore(context)

    /** The interceptor/authenticator only see this delegate; SessionManager is attached right after construction. */
    private class DelegatingTokenProvider : TokenProvider {
        @Volatile var inner: TokenProvider? = null
        override fun accessToken(): String? = inner?.accessToken()
        override suspend fun refreshAccessToken(): String? = inner?.refreshAccessToken()
        override fun onSessionInvalid() { inner?.onSessionInvalid() }
    }

    private val provider = DelegatingTokenProvider()
    private var cachedBaseUrl: String = runBlocking { settings.currentBaseUrl() }

    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .writeTimeout(40, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS) // keeps the live-updates WebSocket alive through NATs
        .retryOnConnectionFailure(true)
        .addInterceptor(AuthInterceptor(provider) { cachedBaseUrl })
        .addInterceptor(HttpLoggingInterceptor().apply { level = if (enableLogging) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE })
        .authenticator(TokenAuthenticator(provider))
        .build()

    private val retrofit: Retrofit = Retrofit.Builder()
        .baseUrl(cachedBaseUrl)
        .client(okHttp)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    val authApi: AuthApi = retrofit.create(AuthApi::class.java)
    val accountApi: AccountApi = retrofit.create(AccountApi::class.java)
    val tradingApi: TradingApi = retrofit.create(TradingApi::class.java)
    val marketApi: MarketApi = retrofit.create(MarketApi::class.java)
    val riskApi: RiskApi = retrofit.create(RiskApi::class.java)
    val strategyApi: StrategyApi = retrofit.create(StrategyApi::class.java)
    val aiApi: AiApi = retrofit.create(AiApi::class.java)
    val dashboardApi: DashboardApi = retrofit.create(DashboardApi::class.java)
    val botApi: BotApi = retrofit.create(BotApi::class.java)

    val session = SessionManager(accountStore, { authApi }).also { provider.inner = it }

    /** Must be called whenever the server URL changes so new requests target the new host. */
    fun onBaseUrlChanged(url: String) {
        cachedBaseUrl = url
    }

    fun currentBaseUrl(): String = cachedBaseUrl

    companion object {
        fun baseUrlFor(url: String): String = SettingsStore.normalizeBaseUrl(url)
    }
}
