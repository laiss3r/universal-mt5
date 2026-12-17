package com.universalmt5.app.di

import android.content.Context
import com.universalmt5.app.BuildConfig
import com.universalmt5.app.data.local.AppDatabase
import com.universalmt5.app.data.local.SettingsStore
import com.universalmt5.app.data.remote.LiveUpdatesSocket
import com.universalmt5.app.data.MarketFeed
import com.universalmt5.app.data.demo.DemoMarketService
import com.universalmt5.app.data.remote.NetworkModule
import com.universalmt5.app.data.remote.metaapi.MetaApiFeed
import com.universalmt5.app.data.remote.metaapi.MetaApiService
import com.universalmt5.app.data.repo.AccountRepository
import com.universalmt5.app.data.repo.AiRepository
import com.universalmt5.app.data.repo.DashboardRepository
import com.universalmt5.app.data.repo.MarketRepository
import com.universalmt5.app.data.repo.RiskRepository
import com.universalmt5.app.data.repo.StrategyRepository
import com.universalmt5.app.data.repo.TradingRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Manual dependency graph. One instance per process, created in [com.universalmt5.app.UniversalMt5App]. */
class AppContainer(context: Context) {
    private val log = java.util.logging.Logger.getLogger("umt5.container")
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings: SettingsStore = SettingsStore(context.applicationContext).also {
        SettingsStore.DEFAULT_BASE_URL = BuildConfig.DEFAULT_BASE_URL
    }
    val network: NetworkModule = NetworkModule(context.applicationContext, settings)
    val db: AppDatabase = AppDatabase.build(context.applicationContext)

    val accounts: AccountRepository = AccountRepository(network.accountApi, db.accountDao())
    val trading: TradingRepository = TradingRepository(network.tradingApi, db.positionDao(), db.dealDao())
    val market: MarketRepository = MarketRepository(network.marketApi)
    val risk: RiskRepository = RiskRepository(network.riskApi)
    val strategies: StrategyRepository = StrategyRepository(network.strategyApi, db.strategyDao())
    val ai: AiRepository = AiRepository(network.aiApi, db.analysisDao())
    val dashboard: DashboardRepository = DashboardRepository(network.dashboardApi)

    val session get() = network.session

    /**
     * The terminal's market feed. If a MetaApi connection is configured it connects to a live MT5
     * broker; otherwise the built-in simulator runs the terminal (demo). Both expose [MarketFeed].
     */
    val demo: MarketFeed = buildFeed()

    /** True when no live account is connected — the terminal runs on simulated data. */
    val demoMode: Boolean get() = session.activeAccount.value == null
    val live: LiveUpdatesSocket = LiveUpdatesSocket(network.okHttp, session, { network.currentBaseUrl() }, appScope)

    init {
        demo.startTicking()
        if (demo is MetaApiFeed) log.info("terminal feed: MetaApi live broker") else log.info("terminal feed: built-in demo simulator")
        appScope.launch {
            settings.baseUrl.collect { url ->
                if (url != network.currentBaseUrl()) {
                    network.onBaseUrlChanged(url)
                    live.restart()
                }
            }
        }
    }

    private fun buildFeed(): MarketFeed {
        val cfg = runBlocking { settings.metaApiConfig() }
        val token = cfg.first
        val accountId = cfg.second
        return if (token.isNotBlank() && accountId.isNotBlank()) {
            MetaApiFeed(appScope, MetaApiService(token, network.okHttp), accountId)
        } else {
            DemoMarketService(appScope)
        }
    }

    suspend fun setBaseUrl(raw: String): String {
        val normalized = settings.setBaseUrl(raw)
        return normalized
    }

    /** Clears cached data when the session ends so a different user never sees the previous user's data. */
    suspend fun clearUserData() {
        db.accountDao().clear()
        db.positionDao().clear()
        db.dealDao().clear()
        db.strategyDao().clear()
        db.analysisDao().clear()
        risk.invalidate()
        market.invalidate()
    }
}
