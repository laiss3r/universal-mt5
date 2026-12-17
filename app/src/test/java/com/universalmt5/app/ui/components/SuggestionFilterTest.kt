package com.universalmt5.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionFilterTest {

    @Test
    fun emptyQueryReturnsAll() {
        assertEquals(listOf("a", "b"), defaultFilter("", listOf("a", "b")))
    }

    @Test
    fun prefixMatchesRankBeforeContains() {
        val r = defaultFilter("ex", listOf("extra", "hex", "exness", "export"))
        // All prefix matches come before contains matches (input order preserved within each group).
        assertEquals("extra", r.first())
        assertTrue(r.contains("exness") && r.contains("export") && r.contains("hex"))
        assertTrue(r.indexOf("hex") > r.indexOf("export"))
    }

    @Test
    fun excludesExactMatch() {
        val r = defaultFilter("exness", listOf("exness", "exness-real"))
        assertFalse(r.contains("exness"))
        assertTrue(r.contains("exness-real"))
    }

    @Test
    fun caseInsensitive() {
        val r = defaultFilter("DERIV", listOf("deriv-demo", "exness"))
        assertTrue(r.contains("deriv-demo"))
    }
}
