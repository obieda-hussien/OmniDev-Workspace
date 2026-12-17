package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.TokenUsage
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolExecutionSemantics
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #547 items 1 and 2: a transient tool failure is a terminal, explainable outcome.
 *
 * Authored inputs only: no real prompts, traces or provider responses.
 */
class TransientFailureTerminalTest {
    private val englishGoal = "Search YouTube for the Orion Lab channel and tell me what you find"
    private val arabicGoal = "دور على Orion Lab على يوتيوب و افتح فيديو"

    private val social = ToolDefinition(
        "social_media_video", "Search a video platform", listOf(
            ToolParameter("action", "string", "Action", allowedValues = listOf("search_youtube")),
            ToolParameter("query", "string", "What to search for")
        )
    )
    // No web_search in this run's catalog on purpose: since #547 item 3 a public search that fails
    // continues with the app's own web search when the run exposes one, so a run without it is the
    // case where a transient failure really is the end of the turn.

    /** Every call answers with a temporary remote failure, so a retry can never clear it. */
    private class FailingTools(private val definitions: List<ToolDefinition>) : ToolManager {
        val dispatched = mutableListOf<String>()
        override fun getToolDefinitions() = definitions
        override suspend fun executeTool(
            name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?
        ): ToolExecutionResult {
            dispatched += name
            return ToolExecutionResult(
                "HTTP 503 Service Unavailable", isError = true,
                classification = ToolExecutionSemantics.TRANSIENT_CLASSIFICATION, retryable = true
            )
        }
    }

    private fun searchCall() = ToolCall(
        "fixture-search", "social_media_video", mapOf("action" to "search_youtube", "query" to "Orion Lab")
    )

    private fun tokens() = TokenUsage(promptTokens = 12_000, totalTokens = 12_000)

    /**
     * The model searches once, is told the service is down, and proposes nothing after that. Every
     * response is charged a full attempt's tokens, so the progress budget would have engaged.
     */
    private suspend fun run(goal: String, tools: ToolManager): Pair<List<AgentEvent>, Int> {
        var calls = 0
        val pipeline = AgentPipeline(tools, completionProvider = { _ ->
            if (++calls == 1) CompletionResponse("", toolCalls = listOf(searchCall()), tokensUsed = tokens())
            else CompletionResponse("", tokensUsed = tokens())
        }, config = AgentConfig(maxIterations = 10, enableRetry = false, enableMemoryTrimming = false))
        return pipeline.execute(goal, modelId = "gpt-4o-mini", scopePath = "/tmp").toList() to calls
    }

    @Test fun `a transient failure the model does not act on ends the run as a failure`() = runTest {
        val tools = FailingTools(listOf(social))
        val (events, calls) = run(englishGoal, tools)

        val terminal = events.filterIsInstance<AgentEvent.Error>().single().terminal
        assertNotNull("a transient failure is a known cause", terminal)
        assertEquals(TerminalOutcome.Kind.TRANSIENT_TOOL_FAILURE, terminal!!.kind)
        assertEquals(RunEnding.FAILED, RunEnding.status(terminal))
        assertEquals("the run ends on the first proposal-free turn", 2, calls)
        assertTrue("nothing was opened", terminal.sentence.contains("Nothing was opened or changed"))
        assertTrue(tools.dispatched.all { it == "social_media_video" })
    }

    @Test fun `the delivered sentence carries no runtime diagnostics`() = runTest {
        val (events, _) = run(englishGoal, FailingTools(listOf(social)))
        val error = events.filterIsInstance<AgentEvent.Error>().single()
        val content = RunEnding.message(error.terminal, error.message, "A draft the model had started").content

        assertFalse(content, content.contains("NO_VERIFIED_PROGRESS"))
        assertFalse(content, content.contains("Execution checkpoint"))
        assertFalse(content, content.contains("class="))
        assertFalse(content, content.contains("iteration"))
        assertFalse(content, content.contains("Service Unavailable"))
        assertFalse(content, content.contains("A draft the model had started"))
        assertTrue(events.none { it is AgentEvent.FinalAnswer })
    }

    @Test fun `the Arabic request ends in one plain sentence too`() = runTest {
        val (events, _) = run(arabicGoal, FailingTools(listOf(social)))

        val error = events.filterIsInstance<AgentEvent.Error>().single()
        assertNotNull("a spent step is a known cause", error.terminal)
        assertEquals(RunEnding.FAILED, RunEnding.status(error.terminal))
        val content = RunEnding.message(error.terminal, error.message, null).content
        assertTrue(content, content.isNotBlank())
        assertFalse(content, content.contains("NO_VERIFIED_PROGRESS"))
        assertFalse(content, content.contains("Execution checkpoint"))
        assertTrue(events.none { it is AgentEvent.FinalAnswer })
    }
}
