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
import org.junit.Assert.assertNotEquals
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

    @Test fun `a simple task is counted call by call`() = runTest {
        val provider = ScriptedProvider(
            listOf(
                CompletionResponse("", listOf(ToolCall("read", "read_file", mapOf("path" to "/tmp/Source.kt")))),
                CompletionResponse("The file has two functions.")
            )
        )
        val pipeline = AgentPipeline(Tools(), completionProvider = { provider.respond(it) }, config = config)
        val events = pipeline.execute("How many functions are in /tmp/Source.kt?", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()

        val calls = provider.observe(events.reportedModelCalls()).observedCalls()
        assertEquals(2, calls.size)
        assertEquals(listOf(1, 2), calls.map { it.index })
        assertTrue("every call carries an input estimate", calls.all { it.inputTokens > 0 })
        assertEquals("the first call has no tool result yet", 0, calls[0].toolResults)
        assertEquals("the second call carries the tool result", 1, calls[1].toolResults)
        assertTrue("the second call sends more input than the first", calls[1].inputTokens > calls[0].inputTokens)
        assertEquals("The file has two functions.", events.filterIsInstance<AgentEvent.FinalAnswer>().single().content)
    }

    @Test fun `a provider the run never reached is unobservable, not zero calls`() {
        val provider = ScriptedProvider(listOf(CompletionResponse("unused")))

        // The run says it made two calls; this provider was never asked for one.
        val observation = provider.observe(reportedModelCalls = 2)
        assertEquals(
            ScriptedProvider.Observation.Unobservable::class.java,
            observation.javaClass
        )
        assertTrue(
            (observation as ScriptedProvider.Observation.Unobservable).reason.contains("2 model calls")
        )

        // And a run that made no call at all is a different sentence, not the same one.
        val quiet = provider.observe(reportedModelCalls = 0)
        assertNotEquals(
            (observation).reason,
            (quiet as ScriptedProvider.Observation.Unobservable).reason
        )
    }

    @Test fun `a script that runs out fails loudly instead of ending quietly`() = runTest {
        val provider = ScriptedProvider(listOf(CompletionResponse("", listOf(ToolCall("read", "read_file", mapOf("path" to "/tmp/Source.kt"))))))
        val pipeline = AgentPipeline(Tools(), completionProvider = { provider.respond(it) }, config = config)
        val failure = runCatching { pipeline.execute("Read the file", modelId = "gpt-4o-mini", scopePath = "/tmp").toList() }
        assertTrue(
            "the harness must say which call it could not answer",
            failure.exceptionOrNull()?.message.orEmpty().contains("model call 2")
        )
    }
}
