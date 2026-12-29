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
 * The run that spent its request budget being told "not a plan" and then reported the budget.
 *
 * A model that will not answer the planning request with a plan used to be asked again on every
 * turn: two attempts per episode, up to three episodes, each one counted against the ceiling, and
 * none of them ever reaching the conversation. The run then ended with "stopped at the call
 * ceiling", which was true and hid the only thing worth knowing.
 *
 * A planning failure that the harness does not retry now ends the run with its own reason, and it
 * gets there before the ceiling can be reached at all.
 */
class PlanningFailureEndsRunTest {
    private class Tools : ToolManager {
        val executed = mutableListOf<String>()
        override fun getToolDefinitions() = listOf(
            ToolDefinition("read_file", "Read file", listOf(ToolParameter("path", "string", "File")))
        )
        override suspend fun executeTool(
            name: String,
            arguments: Map<String, String>,
            scopePath: String?,
            origin: ToolOrigin?
        ) = ToolExecutionResult("Read ${arguments["path"]}").also { executed += name }
    }

    private val config = AgentConfig(
        maxIterations = 8,
        enableRetry = false,
        enableMemoryTrimming = false,
        enableSelfReflection = false,
        // Small on purpose: the old behaviour reached this ceiling through planning alone, so a run
        // that ends with the planning reason here cannot have reached the ceiling first.
        maxProviderRequests = 3
    )

    private val prose = "Sure! I will open YouTube for you."

    @Test fun `a model that will not produce a plan ends the run naming planning, not the ceiling`() = runBlocking {
        val store = InMemoryTaskStateStore()
        val tools = Tools()
        var planningRequests = 0
        var turnRequests = 0

        val events = AgentPipeline(
            tools,
            completionProvider = { request ->
                if (request.systemPrompt?.startsWith("OMNI_STRUCTURED_PLAN_V1") == true) {
                    planningRequests++
                    // What a model that ignores the JSON-only instruction returns: prose, twice.
                    CompletionResponse(prose)
                } else {
                    turnRequests++
                    CompletionResponse("Opened YouTube.")
                }
            },
            config = config,
            taskStateStore = store
        ).execute(
            "Open YouTube",
            modelId = "gpt-4o-mini",
            scopePath = "/tmp",
            // Two things make this reach the planner at all, and both are how a real task gets there:
            // the finish protocol is forced (a two-word request is otherwise scored as plain chat), and
            // three acceptance criteria defer the recorder's own one-step plan, so planning is the
            // structured request that has to come back with a plan.
            runIdentity = RunIdentity(
                runId = "planning-failure",
                sessionId = 7,
                acceptance = listOf(
                    "The YouTube app is in the foreground",
                    "The requested search is on screen",
                    "The first result is reported"
                ),
                forceFinishProtocol = true
            )
        ).toList()

        val ceiling = events.filterIsInstance<AgentEvent.CeilingReached>()
        assertTrue("the ceiling is not this run's ending: $ceiling", ceiling.isEmpty())

        val ending = events.filterIsInstance<AgentEvent.Error>().singleOrNull()
            ?: error("no ending in $events")
        assertEquals(
            "the ending says planning failed, in a kind the rest of the runtime can read",
            TerminalOutcome.Kind.PLANNING_FAILED,
            ending.terminal?.kind
        )
        assertTrue(
            "the sentence names the plan, not a limit: ${ending.message}",
            ending.message.contains("plan", ignoreCase = true)
        )
        assertTrue(
            "and it does not claim the run reached a ceiling: ${ending.message}",
            !ending.message.contains("ceiling", ignoreCase = true)
        )
        assertTrue(
            "the ending says which part of planning failed, so the next one needs no guessing: ${ending.message}",
            ending.message.contains("MALFORMED_JSON")
        )

        assertEquals(
            "the run stopped at the planning attempt the generator makes twice, not after spending the budget",
            2,
            planningRequests
        )
        assertEquals("and never asked for a turn it could not plan", 0, turnRequests)
        assertTrue("no tool ran on a run that was never planned", tools.executed.isEmpty())
        assertTrue("nothing was published as an answer", events.none { it is AgentEvent.FinalAnswer })
    }
}
