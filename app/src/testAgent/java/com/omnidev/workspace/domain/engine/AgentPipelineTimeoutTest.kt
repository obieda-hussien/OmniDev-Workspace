package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPipelineTimeoutTest {
    @Test
    fun `three minute iteration timeout ends with the pipeline timeout sentence`() = runTest {
        val noTools = object : ToolManager {
            override fun getToolDefinitions(): List<ToolDefinition> = emptyList()
            override suspend fun executeTool(
                name: String,
                arguments: Map<String, String>,
                scopePath: String?,
                origin: ToolOrigin?
            ): ToolExecutionResult = error("No tool should be called in this timeout test.")
        }
        val pipeline = AgentPipeline(
            noTools,
            completionProvider = {
                delay(200_000L)
                CompletionResponse("This response arrives too late.")
            },
            config = AgentConfig(
                maxIterations = 2,
                enableRetry = false,
                enableMemoryTrimming = false,
                maxIterationTimeMs = 180_000L
            )
        )

        val events = pipeline.execute(
            "Read the file",
            modelId = "gpt-4o-mini",
            scopePath = "/tmp"
        ).toList()

        val timeout = events.filterIsInstance<AgentEvent.Error>().single()
        assertTrue(timeout.message.contains("LLM call timed out after 180s at iteration 1."))
        assertTrue(events.filterIsInstance<AgentEvent.FinalAnswer>().isEmpty())
    }
}
