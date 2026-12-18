package com.universalmt5.app.ui.navigation

object Routes {
    const val LOGIN = "login"
    const val REGISTER = "register"

    const val DASHBOARD = "dashboard"
    const val ACCOUNTS = "accounts"
    const val ACCOUNT_DETAIL = "accounts/{accountId}"
    const val ACCOUNT_FORM = "accounts-form?editId={editId}"
    const val RISK = "risk/{accountId}"
    const val TRADING = "trading"
    const val HISTORY = "history"
    const val STRATEGIES = "strategies"
    const val STRATEGY_FORM = "strategies-form?strategyId={strategyId}&accountId={accountId}"
    const val STRATEGY_DETAIL = "strategies/{strategyId}"
    const val AI = "ai"
    const val SETTINGS = "settings"
    const val QUOTES = "quotes"
    const val CHARTS = "charts"
    const val TRADE = "trade"
    const val MESSAGES = "messages"
    const val BOT = "bot"
    const val CHART = "chart/{symbol}"
    const val FIND_BROKER = "find-broker"
    const val BROKER_LOGIN = "broker-login/{brokerId}"
    const val CONNECT = "connect"

    fun accountDetail(id: String) = "accounts/$id"
    fun accountForm(editId: String? = null) = if (editId == null) "accounts-form" else "accounts-form?editId=$editId"
    fun risk(accountId: String) = "risk/$accountId"
    fun strategyForm(strategyId: String? = null, accountId: String? = null) =
        "strategies-form?strategyId=${strategyId ?: ""}&accountId=${accountId ?: ""}"
    fun strategyDetail(id: String) = "strategies/$id"
    fun chart(symbol: String) = "chart/$symbol"
    fun brokerLogin(brokerId: String) = "broker-login/$brokerId"
}
