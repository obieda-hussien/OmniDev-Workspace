package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.model.*
import com.omnidev.workspace.data.tools.*
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AgentPipelineRecoveryTest {
    private class FakeTools(count: Int = 1) : ToolManager {
        val executed = mutableListOf<String>()
        private val definitions = (1..count).map {
            ToolDefinition(if (count == 1) "read_file" else "tool_$it", "operation_$it", listOf(ToolParameter("path", "string", "Path")))
        }
        override fun getToolDefinitions() = definitions
        override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?): ToolExecutionResult {
            executed += name
            return ToolExecutionResult("verified file content")
        }
    }

    private val config = AgentConfig(maxIterations = 10, enableRetry = false, enableMemoryTrimming = false)

    @Test fun `final answer keeps Hebrew quoted from the user message through the pipeline`() = runTest {
        val tools = FakeTools()
        val pipeline = AgentPipeline(tools, completionProvider = {
            CompletionResponse("The Hebrew sentence שלום means hello.")
        }, config = config)
        val events = pipeline.execute("Explain this Hebrew sentence: שלום", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        val final = events.filterIsInstance<AgentEvent.FinalAnswer>().single()
        assertTrue(final.content.contains("שלום"))
        assertEquals(final.content, final.conversationHistory.last().content)
        assertFalse(final.protocolOnly)
    }

    @Test fun `final answer keeps CJK quoted from a tool output through the pipeline`() = runTest {
        val tools = object : ToolManager {
            override fun getToolDefinitions() = listOf(ToolDefinition("read_file", "Read a file", listOf(ToolParameter("path", "string", "Path"))))
            override suspend fun executeTool(name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?) =
                ToolExecutionResult("文件内容")
        }
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = {
            when (++round) {
                1 -> CompletionResponse("", listOf(ToolCall("read-1", "read_file", mapOf("path" to "notes.txt"))))
                else -> CompletionResponse("The file contains 文件内容.")
            }
        }, config = config)
        val events = pipeline.execute("Read notes.txt and explain its contents", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        val final = events.filterIsInstance<AgentEvent.FinalAnswer>().single()
        assertTrue(final.content.contains("文件内容"))
        assertEquals(final.content, final.conversationHistory.last().content)
        assertFalse(final.protocolOnly)
    }

    @Test fun `protocol-only verdict is carried on final event without a second sanitation pass`() = runTest {
        val tools = FakeTools()
        val pipeline = AgentPipeline(tools, completionProvider = { CompletionResponse("""{"omni_tool_call":{"name":"semanticui","arguments":{"query":"chat"}}}""") }, config = config)
        val final = pipeline.execute("hello", modelId = "gpt-4o-mini", scopePath = "/tmp").toList().filterIsInstance<AgentEvent.FinalAnswer>().single()
        assertTrue(final.protocolOnly)
        assertNotNull(final.failureReason)
    }

    @Test fun `a permitted tool that was not loaded is loaded and executed in the same step`() = runTest {
        val tools = FakeTools(count = 80)
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            when (++round) {
                1 -> CompletionResponse("", listOf(ToolCall("c1", "tool_80", mapOf("path" to "a.kt"))))
                else -> {
                    assertFalse(request.messages.last().content.contains("TOOL_NOT_EXPOSED"))
                    CompletionResponse("Verified")
                }
            }
        }, config = config)
        val events = pipeline.execute("Do something unrelated", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals(listOf("tool_80"), tools.executed)
        assertEquals("Verified", events.filterIsInstance<AgentEvent.FinalAnswer>().single().content)
    }

    @Test fun `a tool outside the permitted registry is still rejected`() = runTest {
        val tools = FakeTools()
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            when (++round) {
                1 -> CompletionResponse("", listOf(ToolCall("c1", "not_registered", emptyMap())))
                else -> {
                    if (round == 2) assertTrue(request.messages.last().content.contains("TOOL_NOT_EXPOSED"))
                    CompletionResponse("", listOf(ToolCall("c2", "read_file", mapOf("path" to "a.kt"))))
                }
            }
        }, config = config)
        pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertFalse("not_registered" in tools.executed)
    }

    @Test fun `an empty reply is recovered instead of being published`() = runTest {
        val tools = FakeTools()
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            when (++round) {
                1 -> CompletionResponse("")
                else -> {
                    assertTrue(request.messages.last().content.contains("Omni runtime recovery"))
                    CompletionResponse("Verified result")
                }
            }
        }, config = config)
        val events = pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals("Verified result", events.filterIsInstance<AgentEvent.FinalAnswer>().single().content)
        assertTrue(events.none { it is AgentEvent.Error })
    }

    /**
     * The guarantee is unchanged - the person never gets a blank answer - but the ending changed shape:
     * three empty replies in a row end the run with a sentence that names the model, instead of asking
     * the same silent model again until the request ceiling is spent and blaming the allowance.
     */
    @Test fun `persistent empty replies end by naming the model, not with a blank answer`() = runTest {
        val tools = FakeTools()
        var calls = 0
        val pipeline = AgentPipeline(tools, completionProvider = { calls++; CompletionResponse("") }, config = config)
        val events = pipeline.execute("Read a file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertTrue(
            "no answer is published: ${events.filterIsInstance<AgentEvent.FinalAnswer>()}",
            events.none { it is AgentEvent.FinalAnswer }
        )
        val ending = events.filterIsInstance<AgentEvent.Error>().single()
        assertEquals(TerminalOutcome.Kind.MODEL_EMPTY, ending.terminal?.kind)
        assertTrue("the sentence names the model: ${ending.message}", ending.message.contains("model", ignoreCase = true))
        assertEquals("three empty replies, then it stopped", 3, calls)
    }

    @Test fun `announced work without action is pushed to act`() = runTest {
        val tools = FakeTools()
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            when (++round) {
                1 -> CompletionResponse("I'll start by reading the file:")
                2 -> {
                    assertTrue(request.messages.last().content.contains("did not do it"))
                    CompletionResponse("", listOf(ToolCall("c1", "read_file", mapOf("path" to "a.kt"))))
                }
                else -> CompletionResponse("Verified")
            }
        }, config = config)
        val events = pipeline.execute("Read the file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertEquals(listOf("read_file"), tools.executed)
        assertEquals("Verified", events.filterIsInstance<AgentEvent.FinalAnswer>().single().content)
    }

    @Test fun `a promise that is never kept ends as an explicit incomplete result`() = runTest {
        val tools = FakeTools()
        val pipeline = AgentPipeline(tools, completionProvider = { CompletionResponse("I'll start by reading the file:") }, config = config)
        val events = pipeline.execute("Read the file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        val final = events.filterIsInstance<AgentEvent.FinalAnswer>().single()
        assertTrue(final.content.startsWith("[Incomplete]"))
        assertTrue(tools.executed.isEmpty())
    }


    @Test fun `a repeated identical call is blocked and the run continues instead of being cancelled`() = runTest {
        val tools = FakeTools()
        var round = 0
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            ++round
            if (round <= 4) CompletionResponse("", listOf(ToolCall("c$round", "read_file", mapOf("path" to "a.kt"))))
            else {
                assertTrue(request.messages.any { m -> m.content.contains("DUPLICATE_CALL_BLOCKED") })
                CompletionResponse("Verified from the evidence already gathered")
            }
        }, config = AgentConfig(maxIterations = 10, enableRetry = false, enableMemoryTrimming = false, maxRepeatedToolCalls = 2))
        val events = pipeline.execute("Read the file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        assertTrue(events.none { it is AgentEvent.Error })
        assertEquals("Verified from the evidence already gathered", events.filterIsInstance<AgentEvent.FinalAnswer>().single().content)
        assertEquals(2, tools.executed.size)
    }
}
