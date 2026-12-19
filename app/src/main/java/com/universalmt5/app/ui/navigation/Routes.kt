package com.universalmt5.app.ui.navigation

object Routes {
    // MT5 terminal
    const val QUOTES = "quotes"
    const val CHARTS = "charts"
    const val CHART = "chart/{symbol}"
    const val TRADE = "trade"
    const val HISTORY = "history"
    const val MESSAGES = "messages"

    // Automation & connection
    const val BOT = "bot"
    const val CONNECT = "connect"
    const val FIND_BROKER = "find-broker"
    const val BROKER_LOGIN = "broker-login/{brokerId}"
    const val SETTINGS = "settings"

    fun chart(symbol: String) = "chart/$symbol"
    fun brokerLogin(brokerId: String) = "broker-login/$brokerId"
}
