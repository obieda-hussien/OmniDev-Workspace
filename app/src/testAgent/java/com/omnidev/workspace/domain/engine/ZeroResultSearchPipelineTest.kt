package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.TokenUsage
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import com.omnidev.workspace.data.tools.SearchObservations
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #550 at the pipeline: a search that ran and matched nothing reaches the model as an observation,
 * not as a failed tool call that starts the recovery chain.
 */
class ZeroResultSearchPipelineTest {
    private val goal = "Search the web for the Orion Lab channel and tell me what you find"

    private val search = ToolDefinition(
        "web_search", "Search the public web", listOf(ToolParameter("query", "string", "What to search for"))
    )

    private class EmptySearchTools(
        private val definitions: List<ToolDefinition>,
        private val answer: (String) -> ToolExecutionResult = { query -> SearchObservations.noResults(query) },
    ) : ToolManager {
        val dispatched = mutableListOf<String>()
        override fun getToolDefinitions() = definitions
        override suspend fun executeTool(
            name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?
        ): ToolExecutionResult {
            dispatched += name
            return answer(arguments["query"].orEmpty())
        }
    }

    private suspend fun eventsFor(tools: ToolManager): List<AgentEvent> {
        var calls = 0
        val pipeline = AgentPipeline(tools, completionProvider = { _ ->
            if (++calls == 1) CompletionResponse(
                "", toolCalls = listOf(ToolCall("fixture-search", "web_search", mapOf("query" to "Orion Lab"))),
                tokensUsed = TokenUsage(promptTokens = 500, totalTokens = 500)
            ) else CompletionResponse("I found nothing for that search.", tokensUsed = TokenUsage(promptTokens = 600, totalTokens = 600))
        }, config = AgentConfig(maxIterations = 6, enableRetry = false, enableMemoryTrimming = false))
        return pipeline.execute(goal, modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
    }

    @Test fun `an empty search reaches the model as a successful observation`() = runTest {
        val tools = EmptySearchTools(listOf(search))
        val events = eventsFor(tools)

        assertEquals(listOf("web_search"), tools.dispatched)
        val observed = events.filterIsInstance<AgentEvent.ToolResult>().first { it.toolName == "web_search" }
        assertFalse("an empty result is not a tool failure", observed.isError)
        assertTrue(observed.output, observed.output.contains("NO_MATCHES"))
        assertTrue(
            "no typed tool-failure terminal may be reached from an empty search",
            events.none { it is AgentEvent.Error && it.terminal != null }
        )
    }

    @Test fun `a search that reached no provider stays a failure with a true reason`() = runTest {
        val tools = EmptySearchTools(listOf(search)) { query -> SearchObservations.unreachable(query) }
        val events = eventsFor(tools)

        val observed = events.filterIsInstance<AgentEvent.ToolResult>().first { it.toolName == "web_search" }
        assertTrue("an unreachable provider is a real failure", observed.isError)
        assertFalse(observed.output, observed.output.contains("NO_MATCHES"))

        val terminal = events.filterIsInstance<AgentEvent.Error>().single().terminal
        assertEquals(TerminalOutcome.Kind.TRANSIENT_TOOL_FAILURE, terminal?.kind)
    }
}
