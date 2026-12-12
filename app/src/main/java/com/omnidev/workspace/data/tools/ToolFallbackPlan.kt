package com.omnidev.workspace.data.tools

/** One alternative call the loop can make when the primary tool fails. */
data class ToolCallPlan(val name: String, val arguments: Map<String, String>)

/**
 * The second path to try when a search tool fails.
 *
 * A search that cannot reach its service is not the end of the request: the app already has a web
 * search, so the loop tries that with the same query instead of telling the user nothing was found.
 * Only read-only searches are planned here; nothing that changes state is ever substituted.
 */
object ToolFallbackPlan {

    const val WEB_SEARCH = "web_search"

    private val QUERY_KEYS = listOf("query", "q", "searchQuery", "search_query", "term", "keywords", "text")

    /** Tools whose whole job is looking something up, so a web search is a fair substitute. */
    private fun isSearchTool(name: String): Boolean {
        val lower = name.lowercase()
        return lower.contains("search") || lower.contains("find") || lower.contains("lookup")
    }

    fun forFailure(
        failedTool: String,
        arguments: Map<String, String>,
        available: Set<String>,
    ): ToolCallPlan? {
        if (!isSearchTool(failedTool)) return null
        if (failedTool == WEB_SEARCH) return null
        if (WEB_SEARCH !in available) return null
        val query = QUERY_KEYS
            .firstNotNullOfOrNull { key -> arguments[key]?.trim()?.takeIf { it.isNotEmpty() } }
            ?: return null
        return ToolCallPlan(WEB_SEARCH, mapOf("query" to query))
    }
}
