package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionRequest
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
 * #547 item 3, acceptance B: the agent's own tool batch continues a failed public search with the
 * app's web search instead of ending the run, and a private lookup keeps its failure.
 */
class AgentBatchSearchFallbackTest {
    private val goal = "Find the newest video about the Orion Lab launch and open it"

    private val video = ToolDefinition(
        "social_media_video", "Search and play public social video",
        listOf(
            ToolParameter("action", "string", "What to do"),
            ToolParameter("query", "string", "What to search for"),
        )
    )
    private val webSearch = ToolDefinition(
        "web_search", "Search the public web", listOf(ToolParameter("query", "string", "What to search for"))
    )
    private val semanticUi = ToolDefinition(
        "semantic_ui", "Inspect and drive the current screen",
        listOf(
            ToolParameter("action", "string", "What to do"),
            ToolParameter("query", "string", "What to look for"),
        )
    )
    private val messages = ToolDefinition(
        "search_messages", "Search the user's own conversations",
        listOf(ToolParameter("query", "string", "What to search for"))
    )

    private class ScriptedTools(
        private val definitions: List<ToolDefinition>,
        private val answer: (String, Map<String, String>) -> ToolExecutionResult,
    ) : ToolManager {
        val dispatched = mutableListOf<String>()
        override fun getToolDefinitions() = definitions
        override suspend fun executeTool(
            name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?
        ): ToolExecutionResult {
            dispatched += name
            return answer(name, arguments)
        }
    }

    private fun unavailable() = ToolExecutionResult(
        "HTTP 503 Service Unavailable", true, classification = "TOOL_TRANSPORT_FAILURE", retryable = true
    )

    private suspend fun run(tools: ToolManager, script: (Int, CompletionRequest) -> CompletionResponse): List<AgentEvent> {
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = { request -> script(++round, request) },
            config = AgentConfig(maxIterations = 6, enableRetry = false, enableMemoryTrimming = false))
        return pipeline.execute(goal, modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
    }

    @Test
    fun `a failing video search continues as a web search and the run finishes`() = runTest {
        val requests = mutableListOf<CompletionRequest>()
        val tools = ScriptedTools(listOf(video, webSearch, semanticUi)) { name, arguments ->
            when (name) {
                "social_media_video" -> unavailable()
                "web_search" -> ToolExecutionResult(
                    "1. Orion Lab launch, full stream - https://www.youtube.com/watch?v=orionlab1\n" +
                        "2. Orion Lab highlights - https://www.youtube.com/watch?v=orionlab2"
                )
                "semantic_ui" -> ToolExecutionResult("tree: VideoPlayerView title=\"Orion Lab launch\" url=https://www.youtube.com/watch?v=orionlab1")
                else -> error("unexpected tool $name with $arguments")
            }
        }

        val events = run(tools) { round, request ->
            requests += request
            when (round) {
                1 -> CompletionResponse(
                    "", toolCalls = listOf(ToolCall("c1", "social_media_video", mapOf("action" to "search_youtube", "query" to "Orion Lab launch"))),
                    tokensUsed = TokenUsage(promptTokens = 500, totalTokens = 500)
                )
                2 -> CompletionResponse(
                    "", toolCalls = listOf(ToolCall("c2", "semantic_ui", mapOf("action" to "dump_tree", "query" to "Orion Lab launch"))),
                    tokensUsed = TokenUsage(promptTokens = 600, totalTokens = 600)
                )
                else -> CompletionResponse("Opened the Orion Lab launch video.", tokensUsed = TokenUsage(promptTokens = 700, totalTokens = 700))
            }
        }

        assertEquals(
            "the failing search is followed by the web search, then the screen read",
            listOf("social_media_video", "web_search", "semantic_ui"), tools.dispatched
        )
        val observation = requests[1].messages.joinToString("\n") { it.content.orEmpty() }
        assertTrue(observation, observation.contains("Result from web_search, used because social_media_video failed"))
        assertTrue(observation, observation.contains("https://www.youtube.com/watch?v=orionlab1"))
        assertTrue("the run finished with an answer", events.any { it is AgentEvent.FinalAnswer })
        assertTrue(
            "a recovered search must not end the run as a failure",
            events.none { it is AgentEvent.Error && it.terminal != null }
        )
    }

    @Test
    fun `a failure the app does not call retryable is never substituted`() = runTest {
        // The tool answered and refused the query on its merits: nothing left the device for us to
        // repeat somewhere else.
        val refused = ToolExecutionResult(
            "query not supported by this service", true, classification = "TOOL_POLICY_DENIED", retryable = false
        )
        val tools = ScriptedTools(listOf(video, webSearch)) { name, _ ->
            if (name == "web_search") ToolExecutionResult("public results") else refused
        }

        val events = run(tools) { round, _ ->
            if (round == 1) CompletionResponse(
                "", toolCalls = listOf(ToolCall("c1", "social_media_video", mapOf("action" to "search_youtube", "query" to "Orion Lab launch"))),
                tokensUsed = TokenUsage(promptTokens = 400, totalTokens = 400)
            ) else CompletionResponse("The video service refused that search.", tokensUsed = TokenUsage(promptTokens = 500, totalTokens = 500))
        }

        assertEquals("a refusal is not a service outage", listOf("social_media_video"), tools.dispatched)
        assertTrue(events.filterIsInstance<AgentEvent.ToolResult>().first { it.toolName == "social_media_video" }.isError)
    }

    @Test
    fun `the substituted result is reported under the tool that produced it`() = runTest {
        val tools = ScriptedTools(listOf(video, webSearch)) { name, _ ->
            if (name == "web_search") ToolExecutionResult("1. Orion Lab launch - https://www.youtube.com/watch?v=orionlab1")
            else unavailable()
        }

        val events = run(tools) { round, _ ->
            if (round == 1) CompletionResponse(
                "", toolCalls = listOf(ToolCall("c1", "social_media_video", mapOf("action" to "search_youtube", "query" to "Orion Lab launch"))),
                tokensUsed = TokenUsage(promptTokens = 400, totalTokens = 400)
            ) else CompletionResponse("Found it.", tokensUsed = TokenUsage(promptTokens = 500, totalTokens = 500))
        }

        val results = events.filterIsInstance<AgentEvent.ToolResult>()
        assertTrue("the search that answered is named", results.any { it.toolName == "web_search" && !it.isError })
        assertTrue("the tool that failed is not relabelled as a success",
            results.none { it.toolName == "social_media_video" && !it.isError })
    }

    @Test
    fun `a public search carrying an email is never handed to the web search`() = runTest {
        // The leak test end to end: the action is public, the query is not, so the fallback refuses
        // it. The original call still reaches the video service, which is what #556 does not change.
        val tools = ScriptedTools(listOf(video, webSearch)) { name, _ ->
            if (name == "web_search") ToolExecutionResult("public results") else unavailable()
        }

        val events = run(tools) { round, _ ->
            if (round == 1) CompletionResponse(
                "", toolCalls = listOf(
                    ToolCall("c1", "social_media_video", mapOf("action" to "search_youtube", "query" to "video for sara@example.com"))
                ),
                tokensUsed = TokenUsage(promptTokens = 400, totalTokens = 400)
            ) else CompletionResponse("I could not search for that.", tokensUsed = TokenUsage(promptTokens = 500, totalTokens = 500))
        }

        // The original call still goes to the video service, which forwards the query itself; what
        // this proves is that the fallback does not send it to a second provider.
        assertEquals("the fallback adds no second provider", listOf("social_media_video"), tools.dispatched)
        assertTrue(events.filterIsInstance<AgentEvent.ToolResult>().first { it.toolName == "social_media_video" }.isError)
    }

    @Test
    fun `a call rejected before dispatch is never substituted`() = runTest {
        val tools = ScriptedTools(listOf(video, webSearch)) { name, _ ->
            if (name == "web_search") ToolExecutionResult("public results") else unavailable()
        }

        val events = run(tools) { round, _ ->
            if (round == 1) CompletionResponse(
                "", toolCalls = listOf(
                    ToolCall("c1", "social_media_video", mapOf("action" to "search_youtube", "query" to "Orion Lab launch", "bogus" to "x"))
                ),
                tokensUsed = TokenUsage(promptTokens = 400, totalTokens = 400)
            ) else CompletionResponse("I could not search the video service.", tokensUsed = TokenUsage(promptTokens = 500, totalTokens = 500))
        }

        assertEquals("a call the tool never received must not send its query anywhere", emptyList<String>(), tools.dispatched)
        val rejected = events.filterIsInstance<AgentEvent.ToolResult>().first { it.toolName == "social_media_video" }
        assertTrue(rejected.output, rejected.isError)
    }

    @Test
    fun `a failing private lookup is never handed to a public search`() = runTest {
        val tools = ScriptedTools(listOf(messages, webSearch)) { name, _ ->
            if (name == "search_messages") unavailable() else ToolExecutionResult("public results")
        }

        val events = run(tools) { round, _ ->
            if (round == 1) CompletionResponse(
                "", toolCalls = listOf(ToolCall("c1", "search_messages", mapOf("query" to "rent receipt from Sami"))),
                tokensUsed = TokenUsage(promptTokens = 400, totalTokens = 400)
            ) else CompletionResponse("I could not read your messages.", tokensUsed = TokenUsage(promptTokens = 500, totalTokens = 500))
        }

        assertEquals("the user's own messages never leave the device", listOf("search_messages"), tools.dispatched)
        val failed = events.filterIsInstance<AgentEvent.ToolResult>().first { it.toolName == "search_messages" }
        assertTrue(failed.output, failed.isError)
        assertNotNull("the failure is reported as the reason the run stopped",
            events.filterIsInstance<AgentEvent.Error>().firstOrNull()?.terminal)
    }
}
