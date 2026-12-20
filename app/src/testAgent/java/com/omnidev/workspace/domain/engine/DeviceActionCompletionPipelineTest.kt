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
import com.omnidev.workspace.domain.engine.completion.FinalizationPolicy
import com.omnidev.workspace.domain.engine.completion.FinishStatus
import com.omnidev.workspace.domain.engine.completion.FinishTool
import com.omnidev.workspace.domain.engine.completion.RunIdentity
import com.omnidev.workspace.domain.engine.completion.TaskKind
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A device task that reached its goal must be able to finish as completed.
 *
 * Before this, a semantic_ui click was classified OTHER, so implementation work driven by the device
 * could never satisfy R4 and an honest run was published as "only reads succeeded". This is the end of
 * that path, through the real pipeline and the real gate.
 */
class DeviceActionCompletionPipelineTest {

    private class UiTools : ToolManager {
        var goalReached = false
        val executed = mutableListOf<Pair<String, Map<String, String>>>()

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
            return if (goalReached) {
                ToolExecutionResult(
                    "✅ clicked [N3]; goal confirmed: 'Wi-Fi' appeared after 500ms",
                    verification = "postcondition held: appears:Wi-Fi after 500ms"
                )
            } else {
                ToolExecutionResult(
                    "POSTCONDITION_FAILED: clicked [N3] expecting 'Wi-Fi' on screen; after 2000ms " +
                        "com.android.settings showed: Network & internet",
                    isError = true,
                    classification = "POSTCONDITION_FAILED",
                    retryable = false,
                    verification = "postcondition failed: expected 'Wi-Fi' on screen"
                )
            }
        }
    }

    private val goal = "Change the Wi-Fi setting in Settings and verify it is on"

    /** No explicit task kind: the run has to derive implementation work from the request itself. */
    private val identity = RunIdentity(forceFinishProtocol = true)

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
            goal, modelId = "gpt-4o-mini", scopePath = "/tmp",
            preferredToolNames = setOf("semantic_ui"), runIdentity = identity
        ).toList()
    }

    @Test fun `the request itself resolves to implementation work`() {
        assertEquals(
            TaskKind.IMPLEMENTATION,
            FinalizationPolicy.resolveTaskKind(IntentClassifier.analyze(goal), TaskKind.GENERAL)
        )
    }

    @Test fun `a device task that reached its goal finishes completed`() = runTest {
        val tools = UiTools().apply { goalReached = true }
        val requests = mutableListOf<CompletionRequest>()
        val events = executeRun(tools, requests) { round ->
            if (round == 1) CompletionResponse("", listOf(click("c1")))
            else CompletionResponse("", listOf(finish("f1", "c1")))
        }

        val report = report(events)
        assertEquals(FinishStatus.COMPLETED, report.status)
        assertTrue(report.problems.toString(), report.verified)
        assertTrue(report.criteria.single { it.criterion.id == "R4" }.met)
        assertEquals(1, tools.executed.size)
    }

    @Test fun `a device task whose click missed is not reported as done`() = runTest {
        val tools = UiTools()
        val requests = mutableListOf<CompletionRequest>()
        val events = executeRun(tools, requests) { round ->
            if (round == 1) CompletionResponse("", listOf(click("c1")))
            else CompletionResponse("", listOf(finish("f$round", "c1")))
        }

        val report = report(events)
        assertEquals(FinishStatus.INCOMPLETE, report.status)
        assertFalse(report.verified)
    }
}
