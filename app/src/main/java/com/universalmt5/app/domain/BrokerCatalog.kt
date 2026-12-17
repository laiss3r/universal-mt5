package com.universalmt5.app.domain

/**
 * A curated catalog of MT5 brokers and their common trade-server names, used to power
 * search-style suggestions in the account form. The user can always type an exact value;
 * suggestions are a convenience and include servers they've saved before.
 */
object BrokerCatalog {

    /** Common MT5 brokers (keys, lowercase). */
    val brokers: List<String> = listOf(
        "deriv", "exness", "xm", "ic_markets", "pepperstone", "fxpro", "octafx", "fbs",
        "roboforex", "tickmill", "fp_markets", "avatrade", "hfm", "admiral_markets", "vantage",
        "axi", "fusion_markets", "blackbull", "fxcm", "nordfx", "fxopen", "liteforex", "weltrade",
        "alpari", "justforex", "worldforex", "fxgiants", "titanfx", "blueberry", "go_markets",
        "tradersway", "ifc_markets", "profiforex", "fibogroup", "fxglory", "tradeview", "tenkofx",
        "instaforex", "freshforex", "grandcapital", "amarkets", "robo_markets", "exness_technologies",
        "interactive_brokers", "oanda", "forex.com", "plus500", "etoro", "xtb", "saxo",
    )

    /** Common trade-server names per broker (lowercase keys -> display names). */
    private val servers: Map<String, List<String>> = mapOf(
        "deriv" to listOf("Deriv-Demo", "Deriv-Server", "Deriv-Server-02", "Deriv-Server-03", "DerivMT5-Server", "DerivDemo-Server"),
        "exness" to listOf("Exness-Real", "Exness-Demo", "Exness-MT5Real", "Exness-MT5Demo", "Exness-Real02", "Exness-Real03"),
        "xm" to listOf("XMGlobal-MT5", "XMGlobal-MT5 2", "XMGlobal-MT5 3", "XMGlobal-MT5 4", "XMGlobal-Demo"),
        "ic_markets" to listOf("ICMarketsSC-MT5", "ICMarketsSC-MT5-2", "ICMarketsSC-Demo", "ICMarkets-MT5"),
        "pepperstone" to listOf("Pepperstone-MT5-Live01", "Pepperstone-MT5-Live02", "Pepperstone-MT5-Demo01", "Razor-MT5"),
        "fxpro" to listOf("FxPro-MT5", "FxPro-MT5 Live 2", "FxPro-MT5 Demo"),
        "octafx" to listOf("OctaFX-Demo", "OctaFX-Real", "OctaFX-MT5"),
        "fbs" to listOf("FBS-Demo", "FBS-Real", "FBS-MT5"),
        "roboforex" to listOf("RoboForex-MT5", "RoboForex-Demo", "RoboForex-ECN"),
        "tickmill" to listOf("Tickmill-MT5", "Tickmill-Demo", "Tickmill-Live"),
        "fp_markets" to listOf("FPMarkets-Live", "FPMarkets-Demo", "FPMarkets-MT5"),
        "avatrade" to listOf("AvaTrade-MT5", "AvaTrade-Demo", "AvaTrade-Live"),
        "hfm" to listOf("HFM-MT5", "HFM-Demo", "HFM-Live"),
        "admiral_markets" to listOf("AdmiralMarkets-MT5", "AdmiralMarkets-Demo"),
        "vantage" to listOf("Vantage-MT5", "Vantage-Demo", "Vantage-Live"),
        "axi" to listOf("Axi-MT5", "Axi-Demo", "Axi-Live"),
        "fusion_markets" to listOf("FusionMarkets-MT5", "FusionMarkets-Demo"),
        "blackbull" to listOf("BlackBull-MT5", "BlackBull-Demo"),
        "fxcm" to listOf("FXCM-MT5", "FXCM-Demo"),
        "oanda" to listOf("OANDA-MT5", "OANDA-Demo"),
    )

    /** Fuzzy-ish search over the broker list (case-insensitive prefix/contains). */
    fun suggestBrokers(query: String, limit: Int = 6): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return brokers.take(limit)
        val starts = brokers.filter { it.startsWith(q) }
        val contains = brokers.filter { !it.startsWith(q) && it.contains(q) }
        return (starts + contains).take(limit)
    }

    /**
     * Server suggestions: known servers for the selected broker, then any saved servers the user has
     * used before, then (for unknown brokers) just the saved servers. Filtered by the query.
     */
    fun suggestServers(query: String, broker: String, savedServers: List<String> = emptyList(), limit: Int = 6): List<String> {
        val q = query.trim().lowercase()
        val known = servers[broker.trim().lowercase()] ?: emptyList()
        val pool = (known + savedServers).distinct()
        val ranked = pool.sortedBy { it.lowercase() }
        if (q.isEmpty()) return ranked.take(limit)
        val starts = ranked.filter { it.lowercase().startsWith(q) }
        val contains = ranked.filter { !it.lowercase().startsWith(q) && it.lowercase().contains(q) }
        return (starts + contains).take(limit)
    }

    /** Whether a broker key is a recognised/catalogued broker. */
    fun isKnownBroker(broker: String): Boolean = brokers.contains(broker.trim().lowercase())
}
