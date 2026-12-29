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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ceiling on provider requests. Measured with the scripted harness, so the number asserted is
 * the number of requests the pipeline actually made rather than a count of events it emitted.
 */
class ProviderRequestCapTest {
    private class Tools : ToolManager {
        val executed = mutableListOf<String>()
        override fun getToolDefinitions() = listOf(
            ToolDefinition("read_file", "Read file", listOf(ToolParameter("path", "string", "File"))),
            ToolDefinition("write_file", "Write file", listOf(ToolParameter("path", "string", "File")))
        )
        override suspend fun executeTool(
            name: String,
            arguments: Map<String, String>,
            scopePath: String?,
            origin: ToolOrigin?
        ) = ToolExecutionResult("Wrote ${arguments["path"]}").also { executed += name }

    }

    private fun config(ceiling: Int) = AgentConfig(
        maxIterations = 8,
        enableRetry = false,
        enableMemoryTrimming = false,
        maxProviderRequests = ceiling
    )

    private fun readTurn() = CompletionResponse("", listOf(ToolCall("read", "read_file", mapOf("path" to "/tmp/Source.kt"))))
    private fun writeTurn() = CompletionResponse("", listOf(ToolCall("write", "write_file", mapOf("path" to "/tmp/Out.kt"))))
    private fun answer() = CompletionResponse("The file has two functions.")

    /** One run, with the tools it touched, so a test can ask what really ran. */
    private class Run(val events: List<AgentEvent>, val invocations: Int, val tools: Tools) {
        val answer: AgentEvent.FinalAnswer? get() = events.filterIsInstance<AgentEvent.FinalAnswer>().singleOrNull()
        val stop: AgentEvent.CeilingReached? get() = events.filterIsInstance<AgentEvent.CeilingReached>().singleOrNull()
        val errors: List<AgentEvent.Error> get() = events.filterIsInstance<AgentEvent.Error>()
        val reflected: Boolean get() = events.any { it is AgentEvent.Reflecting }
    }

    /**
     * Runs the task once and reports what the provider actually saw. The ceiling is 8 here, so nothing
     * is refused and the count is the run's own.
     */
    private suspend fun run(
        script: List<CompletionResponse>,
        ceiling: Int,
        reflection: Boolean = false,
        failingAttempts: Int = 0,
        retries: Boolean = false
    ): Run {
        val tools = Tools()
        val provider = ScriptedProvider(script, failingAttempts = failingAttempts)
        val events = AgentPipeline(
            tools,
            completionProvider = { provider.respond(it) },
            config = config(ceiling).copy(
                enableSelfReflection = reflection,
                enableRetry = retries,
                maxRetries = if (retries) 2 else 0,
                baseRetryDelayMs = 0L
            )
        ).execute("How many functions are in /tmp/Source.kt?", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        return Run(events, provider.invocations, tools)
    }

    @Test fun `a ceiling below what the task needs stops the run and says so`() = runTest {
        val stopped = run(listOf(readTurn(), answer()), ceiling = 1)

        assertEquals(
            "the request after the first was refused, not made: invocations=${stopped.invocations}",
            1,
            stopped.invocations
        )
        val stop = stopped.stop ?: error("no ceiling ending in ${stopped.events}")
        assertEquals("the ceiling it stopped at", 1, stop.ceiling)
        assertEquals(
            "the number the row will show (used=${stop.used}) is the number the provider saw " +
                "(invocations=${stopped.invocations}), and the ceiling is ${stop.ceiling}",
            stopped.invocations,
            stop.used
        )
        assertTrue(
            "a ceiling is its own ending, not a failure with a terminal outcome",
            stopped.errors.isEmpty()
        )
        assertNull("and no answer is presented as if the run finished", stopped.answer)
        assertEquals(
            "the sentence names the request that was refused, not just the count",
            "the turn",
            stop.phase
        )
    }

    /**
     * The row's number is the pipeline's own count, and it has to be the same number the provider saw:
     * the ceiling sentence talks about requests, and a run that showed returned calls beside a sentence
     * about requests gave two numbers for one run.
     */
    @Test fun `the answer carries the request count the run actually made`() = runTest {
        val finished = run(listOf(readTurn(), answer()), ceiling = 8)

        val answer = finished.answer ?: error("no answer in ${finished.events}")
        assertEquals(
            "the row's number (requests=${answer.requests}) is exactly what the provider was asked " +
                "for (invocations=${finished.invocations})",
            finished.invocations,
            answer.requests
        )
        assertTrue("and it is a real count, not a placeholder", answer.requests > 0)
        assertFalse("a run that finished under the ceiling is not marked as never checked", answer.factCheckSkipped)
    }

    /**
     * The critic is a request like any other, and it happens after the answer is finished - the call a
     * cap is most likely to miss. Measured rather than assumed: the task runs once with room for the
     * critic, and then again with the ceiling one below the critic's own request, whatever number that
     * turns out to be.
     */
    @Test fun `a critic refused by the ceiling does not cost the answer`() = runTest {
        // The draft names a file the ledger never showed, which is what the critic gate reads as
        // needing a check. Four responses so the critic gets a real one when it is allowed to run.
        val script = listOf(
            writeTurn(),
            CompletionResponse("I wrote /tmp/Out.kt; see /tmp/Other.kt for the change."),
            CompletionResponse("I wrote /tmp/Out.kt; see /tmp/Other.kt for the change."),
            CompletionResponse("VERDICT: APPROVED")
        )
        val allowed = run(script, ceiling = 32, reflection = true)
        assertNull("the run with room did not stop at a ceiling", allowed.stop)
        assertTrue(
            "the critic ran when it was allowed to, so this test is about refusing it",
            allowed.reflected
        )
        val criticRequest = allowed.invocations
        assertTrue("and it was a request", criticRequest > 0)

        val refused = run(script, ceiling = criticRequest - 1, reflection = true)
        val answer = refused.answer ?: error("the answer did not survive the refused critic: ${refused.events}")
        assertTrue("the answer survives a ceiling spent at the critic", answer.content.contains("/tmp/Out.kt"))
        assertEquals(
            "the critic was request #$criticRequest, the ceiling was ${criticRequest - 1}, and the run " +
                "made ${refused.invocations} requests",
            criticRequest - 1,
            refused.invocations
        )
        assertTrue("and the answer says it was never fact-checked", answer.factCheckSkipped)
        assertFalse(
            "and the review is never announced, because it cannot happen",
            refused.reflected
        )
        assertNull("and the run ends with its answer, not with a ceiling stop", refused.stop)
    }

    /**
     * The case a count of returned turns misses: one turn that retries is two requests. Measured the
     * same way - run it with room, then set the ceiling one below the retry, so what is refused is the
     * retry itself and the tool it would have enabled never runs.
     */
    @Test fun `a retried turn counts as two requests`() = runTest {
        val script = listOf(readTurn(), answer())
        val allowed = run(script, ceiling = 32, retries = true, failingAttempts = 1)
        assertNull("the run with room did not stop at a ceiling", allowed.stop)
        assertTrue("the retry happened when it was allowed to", allowed.tools.executed.isNotEmpty())

        // The first request is the attempt that fails and the second is its retry, so a ceiling of one
        // allows the failing attempt and refuses the retry.
        val refused = run(script, ceiling = 1, retries = true, failingAttempts = 1)
        assertEquals(
            "the retry was the request refused, not made: invocations=${refused.invocations}",
            1,
            refused.invocations
        )
        assertTrue("and the run ends at the ceiling", refused.stop != null)
        assertTrue(
            "the failed attempt consumed a slot, which only holds if a retried turn counts twice: " +
                "the tool the retry would have enabled never ran",
            refused.tools.executed.isEmpty()
        )
    }
}
