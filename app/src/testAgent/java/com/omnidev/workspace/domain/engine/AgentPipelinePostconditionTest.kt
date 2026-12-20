package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import com.omnidev.workspace.domain.engine.completion.CompletionReport
import com.omnidev.workspace.domain.engine.completion.FinishStatus
import com.omnidev.workspace.domain.engine.completion.FinishTool
import com.omnidev.workspace.domain.engine.completion.RunIdentity
import com.omnidev.workspace.domain.engine.completion.TaskKind
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A click that ran and did not reach its goal cannot be reported as done.
 *
 * The tool here returns exactly what the real `semantic_ui` returns on a failed postcondition, and the
 * assertions are about the pipeline: the model is told what happened, and the finish gate refuses the
 * completion until a later success reaches the same goal.
 */
class AgentPipelinePostconditionTest {

    private class UiTools : ToolManager {
        val executed = mutableListOf<Pair<String, Map<String, String>>>()
        var goalReached = false

        override fun getToolDefinitions() = listOf(
            ToolDefinition(
                "semantic_ui", "Semantic UI control",
                listOf(
                    ToolParameter("action", "string", "Requested action", required = true),
                    ToolParameter("node_id", "string", "Node ID from dump_tree", required = false),
                    ToolParameter(
                        "postcondition", "object", "What must be true after the action",
                        required = false, requiredForActions = listOf("click", "force_click", "tap_xy")
                    )
                )
            )
        )

        override suspend fun executeTool(
            name: String,
            arguments: Map<String, String>,
            scopePath: String?,
            origin: ToolOrigin?
        ): ToolExecutionResult {
            executed += name to arguments
            val node = arguments["node_id"]
            return if (goalReached) {
                ToolExecutionResult(
                    "✅ clicked [$node]; goal confirmed: 'Wi-Fi' appeared after 500ms",
                    verification = "postcondition held: appears:Wi-Fi after 500ms"
                )
            } else {
                ToolExecutionResult(
                    "POSTCONDITION_FAILED: clicked [$node] expecting 'Wi-Fi' on screen; after 2000ms " +
                        "com.android.settings showed: Network & internet",
                    isError = true,
                    classification = "POSTCONDITION_FAILED",
                    retryable = false,
                    verification = "postcondition failed: expected 'Wi-Fi' on screen"
                )
            }
        }
    }

    /**
     * The finish protocol is forced, so these tests are about the goal and not about task classification.
     * ANALYSIS keeps R4 (a non-read action) out of the way: EvidenceKinds has no entry for `semantic_ui`,
     * so a device action is OTHER and an implementation-kind run could never be verified here.
     */
    private val identity = RunIdentity(
        taskKind = TaskKind.ANALYSIS, requireExecution = true, forceFinishProtocol = true
    )

    private val config = AgentConfig(
        maxIterations = 10, enableRetry = false, enableMemoryTrimming = false,
        enableSelfReflection = false, enableParallelToolExecution = false
    )

    private fun click(id: String) = ToolCall(
        id, "semantic_ui",
        mapOf("action" to "click", "node_id" to "N3", "postcondition" to """{"appears":"Wi-Fi"}""")
    )

    private fun finish(id: String, evidence: String) =
        ToolCall(id, FinishTool.NAME, mapOf("status" to "completed", "summary" to "Wi-Fi is on", "evidence" to evidence))

    /** Fails with what actually happened instead of an empty-list exception. */
    private fun report(events: List<AgentEvent>): CompletionReport {
        val final = events.filterIsInstance<AgentEvent.FinalAnswer>().singleOrNull()
        assertNotNull("the run ended without a final answer: " + events.takeLast(3).joinToString(" | "), final)
        return final!!.completion
            ?: throw AssertionError("the run was not bound by the finish protocol: " + events.takeLast(3))
    }

    private suspend fun executeRun(
        tools: UiTools,
        requests: MutableList<CompletionRequest>,
        script: (Int) -> CompletionResponse
    ): List<AgentEvent> {
        val pipeline = AgentPipeline(tools, completionProvider = { request ->
            requests += request
            script(requests.size)
        }, config = config)
        return pipeline.execute(
            "Turn on Wi-Fi in Settings", modelId = "gpt-4o-mini", scopePath = "/tmp",
            preferredToolNames = setOf("semantic_ui"), runIdentity = identity
        ).toList()
    }

    @Test fun `a click that misses its goal is not accepted as done`() = runTest {
        val tools = UiTools()
        val requests = mutableListOf<CompletionRequest>()
        val events = executeRun(tools, requests) { round ->
            when (round) {
                1 -> CompletionResponse("", listOf(click("c1")))
                2 -> CompletionResponse("", listOf(finish("f1", "c1")))
                3 -> {
                    tools.goalReached = true
                    CompletionResponse("", listOf(click("c2")))
                }
                else -> CompletionResponse("", listOf(finish("f2", "c2")))
            }
        }

        val report = report(events)
        assertEquals(2, tools.executed.size)
        assertTrue("the failed click must be rejected at least once", report.stats.rejections >= 1)
        assertEquals(FinishStatus.COMPLETED, report.status)

        val afterFailure = requests.getOrNull(2)?.messages?.joinToString("\n") { it.content }.orEmpty()
        assertTrue(afterFailure.contains("did not reach the goal it declared"))
        assertTrue(afterFailure.contains("Do not repeat the same action blindly"))
    }

    @Test fun `a click whose goal held is accepted without a rejection`() = runTest {
        val tools = UiTools().apply { goalReached = true }
        val requests = mutableListOf<CompletionRequest>()
        val events = executeRun(tools, requests) { round ->
            if (round == 1) CompletionResponse("", listOf(click("c1")))
            else CompletionResponse("", listOf(finish("f1", "c1")))
        }

        val report = report(events)
        assertEquals(FinishStatus.COMPLETED, report.status)
        assertTrue(report.verified)
        assertEquals(0, report.stats.rejections)
    }
}
