package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import com.omnidev.workspace.domain.engine.completion.RunIdentity
import com.omnidev.workspace.domain.taskstate.InMemoryTaskStateStore
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request allowance belongs to one run, not to the session.
 *
 * One pipeline serves every send in the app, so a budget that is never reset means the ninth request
 * of the session is refused forever after: a plain question and every resumed segment end with the
 * ceiling sentence without a provider ever being asked, and the row shows a stale count from earlier
 * runs beside this run's clock.
 */
class RunAllowanceLifetimeTest {
    private class Tools : ToolManager {
        override fun getToolDefinitions() = listOf(
            ToolDefinition("read_file", "Read file", listOf(ToolParameter("path", "string", "File")))
        )
        override suspend fun executeTool(
            name: String,
            arguments: Map<String, String>,
            scopePath: String?,
            origin: ToolOrigin?
        ) = ToolExecutionResult("Read ${arguments["path"]}")
    }

    private val config = AgentConfig(
        maxIterations = 4,
        enableRetry = false,
        enableMemoryTrimming = false,
        enableSelfReflection = false,
        // One request per run: the second run can only pass if it was given its own allowance.
        maxProviderRequests = 1
    )

    @Test fun `each run starts with its whole allowance`() = runBlocking {
        var calls = 0
        val pipeline = AgentPipeline(
            Tools(),
            completionProvider = { calls++; CompletionResponse("It is three o'clock.") },
            config = config,
            taskStateStore = InMemoryTaskStateStore()
        )

        val first = pipeline.execute(
            "What time is it?", modelId = "gpt-4o-mini", scopePath = "/tmp",
            runIdentity = RunIdentity(runId = "first")
        ).toList()
        val second = pipeline.execute(
            "What time is it now?", modelId = "gpt-4o-mini", scopePath = "/tmp",
            runIdentity = RunIdentity(runId = "second")
        ).toList()

        assertTrue(
            "the first run answered: ${first.filterIsInstance<AgentEvent.CeilingReached>()}",
            first.none { it is AgentEvent.CeilingReached }
        )
        assertTrue(
            "the second run is not refused with the first run's spent allowance: " +
                "${second.filterIsInstance<AgentEvent.CeilingReached>()}",
            second.none { it is AgentEvent.CeilingReached }
        )
        assertEquals("both runs reached the provider", 2, calls)
    }

    /**
     * The other half of the fix: a budget that was handed in belongs to whoever handed it over. A Team
     * run gives its workers one budget, and a worker that reset it on start would hand every one of
     * them a fresh allowance and remove the cap entirely.
     */
    @Test fun `a borrowed budget is not reset by the run that borrowed it`() = runBlocking {
        val shared = ProviderRequestBudget(1)
        shared.checkOrRefuse()
        shared.record()
        var calls = 0
        val pipeline = AgentPipeline(
            Tools(),
            completionProvider = { calls++; CompletionResponse("It is three o'clock.") },
            config = config,
            taskStateStore = InMemoryTaskStateStore(),
            sharedRequestBudget = shared
        )

        val events = pipeline.execute(
            "What time is it?", modelId = "gpt-4o-mini", scopePath = "/tmp",
            runIdentity = RunIdentity(runId = "worker")
        ).toList()

        assertTrue(
            "the borrowed allowance is still spent, so the worker was refused: " +
                "${events.filterIsInstance<AgentEvent.CeilingReached>()}",
            events.any { it is AgentEvent.CeilingReached }
        )
        assertEquals("and the provider was never asked", 0, calls)
        assertEquals("the shared count was left as the owner had it", 1, shared.used())
    }
}
