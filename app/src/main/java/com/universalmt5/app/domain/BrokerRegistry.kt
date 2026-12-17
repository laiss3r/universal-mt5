package com.universalmt5.app.domain

/**
 * A structured registry of MT5 brokerage companies, modelled on the broker search in the MT5
 * mobile app: each broker has a legal entity name, a brand, and its official trade servers. The app
 * searches this registry and then presents a broker login screen with a server picker.
 *
 * (MetaQuotes' own broker directory is a proprietary service; this is a curated local registry with
 * the same shape and behaviour, plus the user's own saved servers.)
 */
data class BrokerServer(
    val name: String,
    val demo: Boolean = false,
)

data class Broker(
    val id: String,
    val legalName: String,
    val brand: String,
    val servers: List<BrokerServer>,
    val accent: Long,
    val initial: String,
) {
    fun liveServers(): List<BrokerServer> = servers.filter { !it.demo }
    fun demoServers(): List<BrokerServer> = servers.filter { it.demo }
}

object BrokerRegistry {

    val brokers: List<Broker> = listOf(
        Broker("metaquotes", "MetaQuotes Ltd.", "MetaQuotes", listOf(BrokerServer("MetaQuotes-Demo", true)), 0xFF2B6CB0, "5"),
        Broker("deriv-svg", "Deriv (SVG) LLC", "DerivSVG", listOf(BrokerServer("DerivSVG-Server"), BrokerServer("DerivSVG-Demo", true)), 0xFFE53E3E, "D"),
        Broker("deriv-com", "Deriv.com Limited", "Deriv", listOf(BrokerServer("Deriv-Server"), BrokerServer("Deriv-Demo", true)), 0xFFE53E3E, "D"),
        Broker("deriv-vu", "Deriv (V) Ltd", "DerivVU", listOf(BrokerServer("DerivVU-Server"), BrokerServer("DerivVU-Demo", true)), 0xFFE53E3E, "D"),
        Broker("deriv-ky", "Deriv Investments (Cayman) Limited", "DerivKY", listOf(BrokerServer("DerivKY-Server")), 0xFFE53E3E, "D"),
        Broker("threetrader", "ThreeTrader Global Limited", "ThreeTrader", listOf(BrokerServer("ThreeTrader-Server"), BrokerServer("ThreeTrader-Demo", true)), 0xFF3B82F6, "3"),
        Broker("tradershub", "Traders Hub Prime Ltd.", "TradersHubPrime", listOf(BrokerServer("TradersHubPrime-Server")), 0xFFF59E0B, "T"),
        Broker("exness", "Exness Technologies Ltd", "Exness", listOf(BrokerServer("Exness-MT5Real"), BrokerServer("Exness-MT5Demo", true), BrokerServer("Exness-Real02")), 0xFF10B981, "E"),
        Broker("xm-global", "XM Global Limited", "XMGlobal", listOf(BrokerServer("XMGlobal-MT5"), BrokerServer("XMGlobal-MT5 2"), BrokerServer("XMGlobal-Demo", true)), 0xFFEF4444, "X"),
        Broker("ic-markets", "IC Markets (SC) Ltd", "ICMarketsSC", listOf(BrokerServer("ICMarketsSC-MT5"), BrokerServer("ICMarketsSC-MT5-2"), BrokerServer("ICMarketsSC-Demo", true)), 0xFF6366F1, "I"),
        Broker("pepperstone", "Pepperstone Group Limited", "Pepperstone", listOf(BrokerServer("Pepperstone-MT5-Live01"), BrokerServer("Pepperstone-MT5-Demo01", true)), 0xFF0EA5E9, "P"),
        Broker("fxpro", "FxPro Financial Services Ltd", "FxPro", listOf(BrokerServer("FxPro-MT5"), BrokerServer("FxPro-MT5-Demo", true)), 0xFF14B8A6, "F"),
        Broker("octa", "Octa Markets Incorporated", "OctaFX", listOf(BrokerServer("OctaFX-Real"), BrokerServer("OctaFX-Demo", true)), 0xFFF97316, "O"),
        Broker("fbs", "FBS Markets Inc", "FBS", listOf(BrokerServer("FBS-Real"), BrokerServer("FBS-Demo", true)), 0xFF3B82F6, "F"),
        Broker("roboforex", "RoboForex Ltd", "RoboForex", listOf(BrokerServer("RoboForex-MT5"), BrokerServer("RoboForex-Demo", true)), 0xFF22C55E, "R"),
        Broker("tickmill", "Tickmill Ltd", "Tickmill", listOf(BrokerServer("Tickmill-MT5"), BrokerServer("Tickmill-Demo", true)), 0xFF8B5CF6, "T"),
        Broker("fp-markets", "First Prudential Markets Ltd", "FPMarkets", listOf(BrokerServer("FPMarkets-Live"), BrokerServer("FPMarkets-Demo", true)), 0xFF0F766E, "F"),
        Broker("avatrade", "Ava Trade Ltd", "AvaTrade", listOf(BrokerServer("AvaTrade-MT5"), BrokerServer("AvaTrade-Demo", true)), 0xFF2563EB, "A"),
        Broker("hfm", "HF Markets (SV) Ltd", "HFM", listOf(BrokerServer("HFM-MT5"), BrokerServer("HFM-Demo", true)), 0xFFDC2626, "H"),
        Broker("admirals", "Admiral Markets AS", "Admirals", listOf(BrokerServer("Admirals-MT5"), BrokerServer("Admirals-Demo", true)), 0xFF1D4ED8, "A"),
        Broker("vantage", "Vantage Global Prime Pty Ltd", "Vantage", listOf(BrokerServer("Vantage-MT5"), BrokerServer("Vantage-Demo", true)), 0xFF7C3AED, "V"),
        Broker("axi", "AxiCorp Financial Services Pty Ltd", "Axi", listOf(BrokerServer("Axi-MT5"), BrokerServer("Axi-Demo", true)), 0xFF0891B2, "A"),
        Broker("fusion", "Fusion Markets Pty Ltd", "FusionMarkets", listOf(BrokerServer("FusionMarkets-MT5"), BrokerServer("FusionMarkets-Demo", true)), 0xFF16A34A, "F"),
        Broker("blackbull", "Black Bull Markets Limited", "BlackBull", listOf(BrokerServer("BlackBull-MT5"), BrokerServer("BlackBull-Demo", true)), 0xFF111827, "B"),
        Broker("fxcm", "FXCM Markets LLC", "FXCM", listOf(BrokerServer("FXCM-MT5"), BrokerServer("FXCM-Demo", true)), 0xFFB91C1C, "F"),
        Broker("oanda", "OANDA Corporation", "OANDA", listOf(BrokerServer("OANDA-MT5"), BrokerServer("OANDA-Demo", true)), 0xFF0369A1, "O"),
        Broker("forex-com", "StoneX Financial Ltd", "Forex.com", listOf(BrokerServer("FOREX.com-MT5"), BrokerServer("FOREX.com-Demo", true)), 0xFFBE123C, "F"),
        Broker("interactive-brokers", "Interactive Brokers LLC", "InteractiveBrokers", listOf(BrokerServer("IBKR-MT5")), 0xFFDC2626, "I"),
    )

    /** Search brokers by legal name or brand (case-insensitive). */
    fun search(query: String): List<Broker> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return brokers
        val starts = brokers.filter { it.legalName.lowercase().startsWith(q) || it.brand.lowercase().startsWith(q) }
        val contains = brokers.filter {
            !starts.contains(it) && (it.legalName.lowercase().contains(q) || it.brand.lowercase().contains(q))
        }
        return starts + contains
    }

    fun byId(id: String): Broker? = brokers.firstOrNull { it.id == id }
}
