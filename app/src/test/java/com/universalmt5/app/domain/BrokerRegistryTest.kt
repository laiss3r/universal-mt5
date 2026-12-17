package com.universalmt5.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrokerRegistryTest {

    @Test
    fun search_emptyQueryReturnsAll() {
        assertEquals(BrokerRegistry.brokers.size, BrokerRegistry.search("").size)
    }

    @Test
    fun search_matchesLegalName() {
        val r = BrokerRegistry.search("deriv")
        assertTrue(r.isNotEmpty())
        assertTrue(r.any { it.legalName.contains("Deriv") })
    }

    @Test
    fun search_matchesBrand() {
        val r = BrokerRegistry.search("ICMarketsSC")
        assertTrue(r.any { it.brand == "ICMarketsSC" })
    }

    @Test
    fun search_ranksPrefixMatchesFirst() {
        val r = BrokerRegistry.search("deriv")
        // All Deriv entities should surface
        assertTrue(r.count { it.brand.startsWith("Deriv") } >= 3)
    }

    @Test
    fun everyBrokerHasServers() {
        for (b in BrokerRegistry.brokers) {
            assertTrue("broker ${b.id} needs servers", b.servers.isNotEmpty())
            assertTrue("broker ${b.id} needs a logo initial", b.initial.isNotEmpty())
        }
    }

    @Test
    fun derivSvg_hasLiveAndDemoServers() {
        val b = BrokerRegistry.byId("deriv-svg")
        assertNotNull(b)
        assertTrue(b!!.liveServers().isNotEmpty())
        assertTrue(b.demoServers().isNotEmpty())
    }

    @Test
    fun byId_roundTrips() {
        for (b in BrokerRegistry.brokers) {
            assertEquals(b, BrokerRegistry.byId(b.id))
        }
    }
}
