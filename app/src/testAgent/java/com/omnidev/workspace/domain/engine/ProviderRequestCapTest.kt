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
 * The ceiling on provider requests. Measured with the scripted harness, so the number asserted is
 * the number of requests the pipeline actually made rather than a count of events it emitted.
 */
class ProviderRequestCapTest {
    private class Tools : ToolManager {
        override fun getToolDefinitions() = listOf(
            ToolDefinition("read_file", "Read file", listOf(ToolParameter("path", "string", "File"))),
            ToolDefinition("write_file", "Write file", listOf(ToolParameter("path", "string", "File")))
        )
        override suspend fun executeTool(
            name: String,
            arguments: Map<String, String>,
            scopePath: String?,
            origin: ToolOrigin?
        ) = ToolExecutionResult("Wrote ${arguments["path"]}")

    }

    private fun config(ceiling: Int) = AgentConfig(
        maxIterations = 8,
        enableRetry = false,
        enableMemoryTrimming = false,
        maxProviderRequests = ceiling
    )

    @Test fun `a ceiling below what the task needs stops the run and says so`() = runTest {
        val provider = ScriptedProvider(
            listOf(
                CompletionResponse("", listOf(ToolCall("read", "read_file", mapOf("path" to "/tmp/Source.kt")))),
                CompletionResponse("The file has two functions.")
            )
        )
        val events = AgentPipeline(
            Tools(),
            completionProvider = { provider.respond(it) },
            config = config(ceiling = 1)
        ).execute("How many functions are in /tmp/Source.kt?", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()

        assertEquals("the second request was refused, not made", 1, provider.invocations)
        val error = events.filterIsInstance<AgentEvent.Error>().single()
        assertTrue(
            "the run ends with the ceiling, in one sentence: ${error.message}",
            error.message.contains("model-call ceiling")
        )
        assertTrue(
            "and no answer is presented as if the run finished",
            events.filterIsInstance<AgentEvent.FinalAnswer>().isEmpty()
        )
    }

    /**
     * The critic is a request like any other, and it happens after the answer is finished - the call
     * a cap is most likely to miss. With the ceiling spent by the answer itself, the critic is
     * refused and the run keeps its answer rather than failing.
     */
    @Test fun `a critic refused by the ceiling does not cost the answer`() = runTest {
        val provider = ScriptedProvider(
            listOf(
                CompletionResponse("", listOf(ToolCall("write", "write_file", mapOf("path" to "/tmp/Out.kt")))),
                CompletionResponse("I wrote /tmp/Out.kt with the new function.")
            )
        )
        val events = AgentPipeline(
            Tools(),
            completionProvider = { provider.respond(it) },
            config = config(ceiling = 2).copy(enableSelfReflection = true)
        ).execute("Write the function to /tmp/Out.kt", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()

        assertEquals("the critic asked for a third request and was refused", 2, provider.invocations)
        val answer = events.filterIsInstance<AgentEvent.FinalAnswer>().single()
        assertTrue(
            "the answer survives the refused critic",
            answer.content.contains("I wrote /tmp/Out.kt")
        )
        assertTrue(
            "and the run did not end as a failure over it",
            events.filterIsInstance<AgentEvent.Error>().none { it.message.contains("model-call ceiling") }
        )
    }

    /**
     * The case a count of returned turns misses: one turn that retries is two requests. With a
     * ceiling of two, the failed attempt and the retry spend it, and the next turn is refused - a
     * cap that counted only returned turns would have let that third request through.
     */
    @Test fun `a retried turn counts as two requests`() = runTest {
        val provider = ScriptedProvider(
            script = listOf(
                CompletionResponse("", listOf(ToolCall("read", "read_file", mapOf("path" to "/tmp/Source.kt")))),
                CompletionResponse("The file has two functions.")
            ),
            failingAttempts = 1
        )
        val events = AgentPipeline(
            Tools(),
            completionProvider = { provider.respond(it) },
            config = AgentConfig(
                maxIterations = 8,
                enableRetry = true,
                maxRetries = 2,
                baseRetryDelayMs = 0L,
                enableMemoryTrimming = false,
                maxProviderRequests = 2
            )
        ).execute("How many functions are in /tmp/Source.kt?", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()

        assertEquals("one failed attempt plus its retry, and the next turn refused", 2, provider.invocations)
        val calls = provider.observe(events.reportedModelCalls()).observedCalls()
        assertTrue("the first attempt is recorded as failed", calls[0].failed)
        assertTrue("the retry is not", !calls[1].failed)
        assertTrue(
            "and the run ends at the ceiling rather than making a third request",
            events.filterIsInstance<AgentEvent.Error>().any { it.message.contains("model-call ceiling") }
        )
    }
}
