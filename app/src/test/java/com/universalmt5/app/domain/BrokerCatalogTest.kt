package com.universalmt5.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrokerCatalogTest {

    @Test
    fun suggestBrokers_matchesPrefixFirst() {
        val r = BrokerCatalog.suggestBrokers("ex")
        assertEquals("exness", r.first())
        assertTrue(r.any { it == "exness" })
        assertTrue(r.size <= 6)
    }

    @Test
    fun suggestBrokers_emptyQueryReturnsTop() {
        val r = BrokerCatalog.suggestBrokers("")
        assertTrue(r.isNotEmpty() && r.size <= 6)
    }

    @Test
    fun suggestBrokers_isCaseInsensitive() {
        val r = BrokerCatalog.suggestBrokers("DERIV")
        assertTrue(r.contains("deriv"))
    }

    @Test
    fun suggestServers_usesBrokerCatalog() {
        val r = BrokerCatalog.suggestServers("", "deriv")
        assertTrue(r.any { it.startsWith("Deriv") })
    }

    @Test
    fun suggestServers_filtersByQuery() {
        val r = BrokerCatalog.suggestServers("demo", "deriv", listOf("My-Custom-Demo"))
        // known Deriv demo servers + the saved custom demo server
        assertTrue(r.any { it.contains("Demo", ignoreCase = true) })
        assertTrue(r.contains("My-Custom-Demo"))
    }

    @Test
    fun suggestServers_includesSavedServersForUnknownBroker() {
        val r = BrokerCatalog.suggestServers("", "some_unknown_broker", listOf("Saved-Server-01"))
        assertEquals(listOf("Saved-Server-01"), r)
    }

    @Test
    fun suggestServers_caseInsensitive() {
        val r = BrokerCatalog.suggestServers("EXNESS-REAL", "exness")
        assertTrue(r.any { it.equals("Exness-Real", ignoreCase = true) })
    }

    @Test
    fun isKnownBroker() {
        assertTrue(BrokerCatalog.isKnownBroker("Exness"))
        assertFalse(BrokerCatalog.isKnownBroker("not_a_real_broker_xyz"))
    }
}
