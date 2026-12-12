package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolFallbackPlanTest {

    @Test
    fun `failed search falls back to web search with the same query`() {
        val plan = ToolFallbackPlan.forFailure(
            failedTool = "socialmediavideo.searchyoutube",
            arguments = mapOf("query" to "Instinct AI", "maxresults" to "1"),
            available = setOf("web_search", "read_file"),
        )

        assertEquals("web_search", plan?.name)
        assertEquals(mapOf("query" to "Instinct AI"), plan?.arguments)
    }

    @Test
    fun `query is read from any known key`() {
        val plan = ToolFallbackPlan.forFailure("brain_reflexion_search", mapOf("q" to "  Omnidev  "), setOf("web_search"))

        assertEquals(mapOf("query" to "Omnidev"), plan?.arguments)
    }

    @Test
    fun `no plan when the query is missing`() {
        assertNull(ToolFallbackPlan.forFailure("brain_reflexion_search", emptyMap(), setOf("web_search")))
        assertNull(ToolFallbackPlan.forFailure("brain_reflexion_search", mapOf("query" to "   "), setOf("web_search")))
    }

    @Test
    fun `no plan for a tool that is not a search or when web search is unavailable`() {
        assertNull(ToolFallbackPlan.forFailure("read_file", mapOf("query" to "x"), setOf("web_search")))
        assertNull(ToolFallbackPlan.forFailure("brain_reflexion_search", mapOf("query" to "x"), setOf("read_file")))
    }

    @Test
    fun `a failing web search is not replaced by itself`() {
        assertNull(ToolFallbackPlan.forFailure("web_search", mapOf("query" to "x"), setOf("web_search")))
    }
}
