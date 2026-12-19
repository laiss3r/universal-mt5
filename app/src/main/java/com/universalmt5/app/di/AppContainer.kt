package com.universalmt5.app.di

import android.content.Context
import com.universalmt5.app.BuildConfig
import com.universalmt5.app.data.local.AppDatabase
import com.universalmt5.app.data.local.SettingsStore
import com.universalmt5.app.data.remote.LiveUpdatesSocket
import com.universalmt5.app.data.MarketFeed
import com.universalmt5.app.data.demo.DemoMarketService
import com.universalmt5.app.data.remote.NetworkModule
import com.universalmt5.app.data.repo.AccountRepository
import com.universalmt5.app.data.repo.MarketRepository
import com.universalmt5.app.data.repo.RiskRepository
import com.universalmt5.app.data.repo.TradingRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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

    val session get() = network.session

    /**
     * The terminal's built-in market simulator (demo mode). Real account data — quotes, positions,
     * balances — comes from the user's own MT5 terminal through the backend + EA bridge; the
     * simulator only fills the terminal when no account is connected. There is no paid feed.
     */
    val demo: MarketFeed = DemoMarketService(appScope)

    /** True when no live account is connected — the terminal runs on simulated data. */
    val demoMode: Boolean get() = session.activeAccount.value == null
    val live: LiveUpdatesSocket = LiveUpdatesSocket(network.okHttp, session, { network.currentBaseUrl() }, appScope)

    init {
        demo.startTicking()
        log.info("terminal feed: built-in demo simulator (live data comes from the EA bridge)")
        appScope.launch {
            settings.baseUrl.collect { url ->
                if (url != network.currentBaseUrl()) {
                    network.onBaseUrlChanged(url)
                    live.restart()
                }
            }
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
