package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The harness the call cap will be measured with. It counts model calls and the input each one
 * carried, and it refuses to confuse "the provider was called zero times" with "the harness could
 * not see the provider" - the second is a wiring fact and has to fail as one.
 */
class ScriptedProviderHarnessTest {
    private val config = AgentConfig(maxIterations = 8, enableRetry = false, enableMemoryTrimming = false)

    private class Tools : ToolManager {
        override fun getToolDefinitions() = listOf(
            ToolDefinition("read_file", "Read file", listOf(ToolParameter("path", "string", "File")))
        )
        override suspend fun executeTool(
            name: String,
            arguments: Map<String, String>,
            scopePath: String?,
            origin: ToolOrigin?
        ) = ToolExecutionResult("Read ${arguments["path"]}: two functions")
    }

    private fun pipeline(provider: ScriptedProvider) =
        AgentPipeline(Tools(), completionProvider = { provider.respond(it) }, config = config)

    @Test fun `a simple task is counted call by call`() = runTest {
        val provider = ScriptedProvider(
            listOf(
                CompletionResponse("", listOf(ToolCall("read", "read_file", mapOf("path" to "/tmp/Source.kt")))),
                CompletionResponse("The file has two functions.")
            )
        )
        val events = pipeline(provider)
            .execute("How many functions are in /tmp/Source.kt?", modelId = "gpt-4o-mini", scopePath = "/tmp")
            .toList()

        val calls = provider.observe(events.reportedModelCalls()).observedCalls()
        assertEquals(2, calls.size)
        assertEquals(listOf(1, 2), calls.map { it.index })
        assertTrue("every call carries an input estimate", calls.all { it.inputTokens > 0 })
        assertEquals("the first call has no tool result yet", 0, calls[0].toolResults)
        assertEquals("the second call carries the tool result", 1, calls[1].toolResults)
        assertTrue("the second call sends more input than the first", calls[1].inputTokens > calls[0].inputTokens)
        assertEquals(
            "the run's own count and the provider's agree",
            events.reportedModelCalls(),
            provider.invocations
        )
        assertEquals("The file has two functions.", events.filterIsInstance<AgentEvent.FinalAnswer>().single().content)
    }

    /**
     * The regression that matters: a harness built with one provider and reading another. The run
     * happens, the provider it did not use is asked what it saw, and the answer is a wiring failure
     * rather than zero calls.
     */
    @Test fun `a provider the run never reached is a wiring failure, not zero calls`() = runTest {
        val used = ScriptedProvider(listOf(CompletionResponse("The file has two functions.")))
        val events = pipeline(used)
            .execute("How many functions are in /tmp/Source.kt?", modelId = "gpt-4o-mini", scopePath = "/tmp")
            .toList()
        val reported = events.reportedModelCalls()
        assertEquals(1, reported)
        assertEquals(1, used.invocations)

        val unused = ScriptedProvider(listOf(CompletionResponse("never asked")))
        val observation = unused.observe(reported)
        assertTrue(
            "a run that made calls and a provider that saw none is NeverReached",
            observation is ScriptedProvider.Observation.NeverReached
        )
        assertEquals(reported, (observation as ScriptedProvider.Observation.NeverReached).reportedModelCalls)
        assertTrue(
            "and reading it as calls fails instead of returning an empty list",
            runCatching { observation.observedCalls() }.isFailure
        )
    }

    @Test fun `a run that made no call at all is its own outcome`() {
        val observation = ScriptedProvider(listOf(CompletionResponse("unused"))).observe(reportedModelCalls = 0)
        assertEquals(ScriptedProvider.Observation.NoCalls, observation)
    }

    @Test fun `a script that runs out fails loudly instead of ending quietly`() = runTest {
        val provider = ScriptedProvider(
            listOf(CompletionResponse("", listOf(ToolCall("read", "read_file", mapOf("path" to "/tmp/Source.kt")))))
        )
        val failure = runCatching {
            pipeline(provider).execute("Read the file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        }
        assertTrue(
            "the harness must say which call it could not answer",
            failure.exceptionOrNull()?.message.orEmpty().contains("model call 2")
        )
    }
}
