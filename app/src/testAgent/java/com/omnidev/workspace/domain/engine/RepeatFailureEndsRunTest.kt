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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A run that repeats one failing call must stop with a reason, not spend its request ceiling two
 * requests at a time. This is the shape the phone hit: a plan existed, the first step's call failed
 * instantly, the run replanned and asked again, and the ninth request was the first thing to notice.
 */
class RepeatFailureEndsRunTest {
    private class FailingTools(private val retryable: Boolean = false) : ToolManager {
        var executed = 0
        override fun getToolDefinitions() = listOf(
            ToolDefinition("open_app", "Open an app", listOf(ToolParameter("package", "string", "Package")))
        )
        override suspend fun executeTool(
            name: String,
            arguments: Map<String, String>,
            scopePath: String?,
            origin: ToolOrigin?
        ): ToolExecutionResult {
            executed++
            return ToolExecutionResult(
                output = "permission denied opening ${arguments["package"]}",
                isError = true,
                classification = "PERMISSION_DENIED",
                retryable = retryable
            )
        }
    }

    private fun openTurn(pkg: String = "com.google.android.youtube") =
        CompletionResponse("", listOf(ToolCall("open", "open_app", mapOf("package" to pkg))))

    private class Run(val events: List<AgentEvent>, val invocations: Int, val tools: FailingTools) {
        val stop: AgentEvent.CeilingReached? get() = events.filterIsInstance<AgentEvent.CeilingReached>().singleOrNull()
        val errors: List<AgentEvent.Error> get() = events.filterIsInstance<AgentEvent.Error>()
        val terminal: TerminalOutcome? get() = errors.firstOrNull { it.terminal != null }?.terminal
    }

    private suspend fun run(script: List<CompletionResponse>, ceiling: Int, retryable: Boolean = false): Run {
        val tools = FailingTools(retryable)
        val provider = ScriptedProvider(script)
        val events = AgentPipeline(
            tools,
            completionProvider = { provider.respond(it) },
            config = AgentConfig(
                maxIterations = 8,
                enableRetry = false,
                enableMemoryTrimming = false,
                maxProviderRequests = ceiling
            )
        ).execute("افتح يوتيوب و دور علي ملخص افلام", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        return Run(events, provider.invocations, tools)
    }

    @Test fun `the same failing call twice ends the run with a reason, not at the ceiling`() = runTest {
        val run = run(List(8) { openTurn() }, ceiling = 8)

        assertNull("the ceiling is never the first thing to notice", run.stop)
        val terminal = run.terminal ?: error("no reason in ${run.events}")
        assertEquals("the reason names the tool that kept failing", TerminalOutcome.Kind.TOOL_FAILURE, terminal.kind)
        assertEquals("open_app", terminal.subject)
        assertTrue("and it says it tried it twice: ${terminal.sentence}", terminal.sentence.contains("twice"))
        assertTrue(
            "the run stopped after two identical attempts, not eight: invocations=${run.invocations}",
            run.invocations <= 3
        )
        assertEquals("and the tool really ran twice, not once", 2, run.tools.executed)
    }

    /**
     * A changed route is a different identity. The run may still end - this harness has no plan, so the
     * single-failure ending is what stops it - but it must not be stopped by the repeat rule, and both
     * attempts must actually have run.
     */
    @Test fun `a changed argument is a second attempt, not the repeat`() = runTest {
        val run = run(
            listOf(openTurn("com.google.android.youtube"), openTurn("com.android.chrome")) +
                List(8) { CompletionResponse("Done.") },
            ceiling = 8
        )

        assertEquals("both attempts ran", 2, run.tools.executed)
        assertTrue(
            "the run was not ended by the repeat rule: ${run.terminal?.sentence}",
            run.terminal?.sentence?.contains("twice") != true
        )
    }

    @Test fun `a retryable failure is not the repeat`() = runTest {
        val run = run(List(12) { openTurn() }, ceiling = 8, retryable = true)

        assertTrue(
            "a tool that says retrying may work is not the same as one that says it cannot: " +
                "${run.terminal?.sentence}",
            run.terminal?.sentence?.contains("twice") != true
        )
    }
}
