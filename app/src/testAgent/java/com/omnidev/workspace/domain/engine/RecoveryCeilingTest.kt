package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.TokenUsage
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #547 item 5, against the numbers in #553: one failed step burned 68,541 tokens across eight
 * thinking-only turns because nothing charged the retrieval and governor turns, and the stall check
 * only fired on blank or promise-shaped text.
 */
class RecoveryCeilingTest {
    private val goal = "Read the Orion Lab page and open the newest video"

    private val reader = ToolDefinition(
        "page_reader", "Read a public page", listOf(ToolParameter("url", "string", "Page to read"))
    )
    private val video = ToolDefinition(
        "social_media_video", "Search public social video",
        listOf(
            ToolParameter("action", "string", "What to do"),
            ToolParameter("query", "string", "What to search for"),
        )
    )

    /** The first call fails; every later call answers with prose the stall detector cannot classify. */
    private class ProseTools(
        private val definitions: List<ToolDefinition>,
        private val failure: ToolExecutionResult,
    ) : ToolManager {
        var dispatched = 0
        override fun getToolDefinitions() = definitions
        override suspend fun executeTool(
            name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?
        ): ToolExecutionResult {
            dispatched++
            return failure
        }
    }

    private fun permanentFailure() = ToolExecutionResult(
        "The page returned no readable article", isError = true,
        classification = "TOOL_FAILURE", retryable = false
    )

    private fun transientFailure() = ToolExecutionResult(
        "HTTP 503 Service Unavailable", isError = true,
        classification = "TOOL_TRANSPORT_FAILURE", retryable = true
    )

    /** Every answer after the failed batch is 9,000 tokens of thinking-only prose. */
    private suspend fun run(tools: ToolManager, firstCall: ToolCall): Pair<List<AgentEvent>, Int> {
        var calls = 0
        val pipeline = AgentPipeline(tools, completionProvider = { _ ->
            calls++
            if (calls == 1) CompletionResponse("", toolCalls = listOf(firstCall),
                tokensUsed = TokenUsage(promptTokens = 9_000, totalTokens = 9_000))
            else CompletionResponse(
                "I am still working through the page and will report once I have something useful to say.",
                tokensUsed = TokenUsage(promptTokens = 9_000, totalTokens = 9_000)
            )
        }, config = AgentConfig(maxIterations = 20, enableRetry = false, enableMemoryTrimming = false))
        return pipeline.execute(goal, modelId = "gpt-4o-mini", scopePath = "/tmp").toList() to calls
    }

    @Test
    fun `a step that keeps writing prose stops at the ceiling instead of burning the run`() = runTest {
        val tools = ProseTools(listOf(reader, video), permanentFailure())

        val (events, calls) = run(tools, ToolCall("c1", "page_reader", mapOf("url" to "https://example.test/orion")))

        // 32,000 tokens of ceiling at 9,000 a turn: the fifth turn cannot start.
        assertTrue("provider calls were $calls", calls <= 5)
        val spent = events.filterIsInstance<AgentEvent.TokenUsageUpdate>().last().totalTokens
        assertTrue("#553 spent 68,541 tokens on this shape; this run spent $spent", spent <= 45_000)
        val terminal = events.filterIsInstance<AgentEvent.Error>().single().terminal
        assertNotNull("a spent ceiling is a known cause, not an interruption", terminal)
        assertEquals(RunEnding.FAILED, RunEnding.status(terminal))
    }

    @Test
    fun `a transient failure the model answers with prose still ends the run as a failure`() = runTest {
        val tools = ProseTools(listOf(video), transientFailure())

        val (events, calls) = run(tools, ToolCall("c1", "social_media_video", mapOf("action" to "search_youtube", "query" to "Orion Lab")))

        assertEquals("no retrieval or strategy turn may be spent on a service outage", 2, calls)
        val terminal = events.filterIsInstance<AgentEvent.Error>().single().terminal
        assertNotNull(terminal)
        assertEquals(TerminalOutcome.Kind.TRANSIENT_TOOL_FAILURE, terminal!!.kind)
        assertEquals(RunEnding.FAILED, RunEnding.status(terminal))
    }

    @Test
    fun `failing calls cannot spend past the ceiling either`() = runTest {
        val tools = ProseTools(listOf(reader, video), permanentFailure())

        // A different failing call every turn: no duplicate guard, no prose, only the ceiling.
        var calls = 0
        val pipeline = AgentPipeline(tools, completionProvider = { _ ->
            calls++
            CompletionResponse("", toolCalls = listOf(
                ToolCall("c$calls", "page_reader", mapOf("url" to "https://example.test/page$calls"))
            ), tokensUsed = TokenUsage(promptTokens = 9_000, totalTokens = 9_000))
        }, config = AgentConfig(maxIterations = 20, enableRetry = false, enableMemoryTrimming = false))
        val events = pipeline.execute(goal, modelId = "gpt-4o-mini", scopePath = "/tmp").toList()

        assertTrue("provider calls were $calls", calls <= 5)
        val terminal = events.filterIsInstance<AgentEvent.Error>().single().terminal
        assertNotNull("a spent ceiling is a known cause", terminal)
        assertEquals(RunEnding.FAILED, RunEnding.status(terminal))
    }

    @Test
    fun `the delivered sentence carries no runtime diagnostics`() = runTest {
        val tools = ProseTools(listOf(reader, video), permanentFailure())
        val (events, _) = run(tools, ToolCall("c1", "page_reader", mapOf("url" to "https://example.test/orion")))

        val error = events.filterIsInstance<AgentEvent.Error>().single()
        val content = RunEnding.message(error.terminal, error.message, null).content
        assertTrue(content, content.isNotBlank())
        assertTrue(content, !content.contains("NO_VERIFIED_PROGRESS"))
        assertTrue(content, !content.contains("Execution checkpoint"))
    }
}
