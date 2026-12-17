package com.omnidev.workspace.data.tools

/** One alternative call the loop can make when the primary tool fails. */
data class ToolCallPlan(val name: String, val arguments: Map<String, String>)

/**
 * The second path to try when a search tool fails.
 *
 * A search that cannot reach its service is not the end of the request: the app already has a web
 * search, so the loop tries that with the same query instead of telling the user nothing was found.
 *
 * Only public lookups are substituted, and the rule is per action, never per tool name. A tool is
 * not public because of what it is called; it is public because a named action of it sends that
 * query to a public service. A tool that reads private local data - conversations, saved facts,
 * vectors, files, contacts, account data - must never have its query handed to a public provider,
 * and nothing that changes state is ever substituted.
 *
 * The query itself is inspected before it leaves ([FallbackQueryPolicy]).
 */
object ToolFallbackPlan {

    const val WEB_SEARCH = "web_search"

    /** Tools whose results are public by construction. */
    private val PUBLIC_WEB_TOOLS = setOf("web_search", "web_search_deep")

    /**
     * The public actions that may be re-sent to the app's own web search, by exact tool and action.
     * A YouTube search is public by construction; the tool that performs it is not, by name.
     */
    private val PUBLIC_ACTIONS = mapOf(
        "social_media_video" to setOf("search_youtube"),
    )

    /** Tools whose query must never leave the device, whatever their arguments say. */
    private val PRIVATE_TOOLS = setOf(
        "search_messages", "read_chat_session", "read_chat_message", "list_chat_sessions",
        "search_knowledge", "remember_fact", "update_memory", "delete_memory",
        "vector_search", "vector_similar", "vector_store",
        "brain_reflexion_search", "brain_episode_search", "brain_recent_episodes", "brain_stats",
        "get_trust_profile", "list_earned_capabilities",
        "read_file", "read_file_lines", "create_file", "patch_file_content", "append_to_file",
        "delete_file",
    )

    private val QUERY_KEYS = listOf("query", "q", "searchQuery", "search_query", "term", "keywords", "text")

    /** Tools whose whole job is looking something up, so a web search is a fair substitute. */
    private fun isSearchTool(name: String): Boolean {
        val lower = name.lowercase()
        return lower.contains("search") || lower.contains("find") || lower.contains("lookup")
    }

    /** True when this exact tool and action already sends its query to a public service. */
    private fun isPublicAction(tool: String, arguments: Map<String, String>): Boolean {
        val action = arguments["action"]?.trim()?.lowercase() ?: return false
        return PUBLIC_ACTIONS[tool]?.contains(action) == true
    }

    /**
     * @param available the tool names this run may call.
     * @param remoteNames connected-service tool names; only those, [PUBLIC_WEB_TOOLS] and the
     *   allowlisted public actions qualify.
     */
    fun forFailure(
        failedTool: String,
        arguments: Map<String, String>,
        available: Set<String>,
        remoteNames: Set<String> = emptySet(),
    ): ToolCallPlan? {
        if (failedTool == WEB_SEARCH) return null
        if (WEB_SEARCH !in available) return null
        if (failedTool in PRIVATE_TOOLS) return null
        val publicAction = isPublicAction(failedTool, arguments)
        if (!publicAction && failedTool !in remoteNames && failedTool !in PUBLIC_WEB_TOOLS) return null
        if (!publicAction && !isSearchTool(failedTool)) return null
        val query = QUERY_KEYS
            .firstNotNullOfOrNull { key -> arguments[key]?.trim()?.takeIf { it.isNotEmpty() } }
            ?: return null
        if (!FallbackQueryPolicy.mayLeaveDevice(query)) return null
        return ToolCallPlan(WEB_SEARCH, mapOf("query" to query))
    }
}
