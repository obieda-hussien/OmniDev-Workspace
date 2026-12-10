package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.TokenUsage
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolParameter

/** Authored inputs only: do not replace these with real prompts, traces or provider responses. */
internal object OfflineRecoveryFixture {
    const val PRIVATE_CANARY = "fixture_canary_not_a_credential"
    const val GOAL = "Read the fixture browser document and verify its text"

    val browser = ToolDefinition("headless_browser", "Read a synthetic browser fixture", listOf(
        ToolParameter("action", "string", "Action", allowedValues = listOf("get_dom"))
    ))

    fun malformed() = CompletionResponse(
        """{"omni_tool_call":{"name":"headless_browser","arguments":{"action":"$PRIVATE_CANARY"}""",
        tokensUsed = TokenUsage(promptTokens = 12_000, totalTokens = 12_000)
    )

    fun stalled() = CompletionResponse("", tokensUsed = TokenUsage(promptTokens = 12_000, totalTokens = 12_000))

    fun read() = ToolCall("fixture-read", "headless_browser", mapOf("action" to "get_dom"))

    class FakeTools : ToolManager {
        val dispatched = mutableListOf<String>()
        override fun getToolDefinitions() = listOf(browser)
        override suspend fun executeTool(
            name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?
        ): ToolExecutionResult {
            dispatched += name
            return ToolExecutionResult("Unexpected dispatch in an offline fixture.", isError = true)
        }
    }
}
