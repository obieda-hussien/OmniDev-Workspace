package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolFallbackPlanTest {

    @Test
    fun `failed connected search falls back to web search with the same query`() {
        val plan = ToolFallbackPlan.forFailure(
            failedTool = "socialmediavideo.searchyoutube",
            arguments = mapOf("query" to "Instinct AI", "maxresults" to "1"),
            available = setOf("web_search", "read_file"),
            remoteNames = setOf("socialmediavideo.searchyoutube"),
        )

        assertEquals("web_search", plan?.name)
        assertEquals(mapOf("query" to "Instinct AI"), plan?.arguments)
    }

    @Test
    fun `a public web tool may fall back to the other web search`() {
        val plan = ToolFallbackPlan.forFailure(
            failedTool = "web_search_deep",
            arguments = mapOf("q" to "  Omnidev  "),
            available = setOf("web_search", "web_search_deep"),
        )

        assertEquals(mapOf("query" to "Omnidev"), plan?.arguments)
    }

    @Test
    fun `private retrieval tools never send their query to a public provider`() {
        listOf("search_messages", "search_knowledge", "vector_search", "brain_reflexion_search").forEach { tool ->
            assertNull(tool, ToolFallbackPlan.forFailure(tool, mapOf("query" to "my old chat about the lease"), setOf("web_search")))
        }
    }

    @Test
    fun `no plan when the query is missing`() {
        assertNull(ToolFallbackPlan.forFailure("web_search_deep", emptyMap(), setOf("web_search")))
        assertNull(ToolFallbackPlan.forFailure("web_search_deep", mapOf("query" to "   "), setOf("web_search")))
    }

    @Test
    fun `no plan for a tool that is not a search or when web search is unavailable`() {
        assertNull(ToolFallbackPlan.forFailure("read_file", mapOf("query" to "x"), setOf("web_search")))
        assertNull(ToolFallbackPlan.forFailure("web_search_deep", mapOf("query" to "x"), setOf("read_file")))
    }

    @Test
    fun `a failing web search is not replaced by itself`() {
        assertNull(ToolFallbackPlan.forFailure("web_search", mapOf("query" to "x"), setOf("web_search")))
    }
}
