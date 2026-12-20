package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.TokenUsage
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import com.omnidev.workspace.data.tools.WhatsAppTool
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The unconfigured WhatsApp fallback refusal ends the run before a model promise can be delivered. */
class WhatsappRefusalRunEndingTest {
    private val goal = "Open WhatsApp and read my profile"

    private val whatsapp = ToolDefinition(
        "whatsapp", "Use WhatsApp", listOf(
            ToolParameter("action", "string", "WhatsApp action", allowedValues = listOf("get_profile"))
        )
    )

    private class WhatsappTools(private val definitions: List<ToolDefinition>) : ToolManager {
        val dispatched = mutableListOf<String>()

        override fun getToolDefinitions() = definitions

        override suspend fun executeTool(
            name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?
        ): ToolExecutionResult {
            dispatched += name
            return WhatsAppTool.execute(null, null, null, null, arguments, scopePath)
        }
    }

    @Test fun `whatsapp refusal ends the run before the model promise is delivered`() = runTest {
        val tools = WhatsappTools(listOf(whatsapp))
        var calls = 0
        val pipeline = AgentPipeline(tools, completionProvider = { _ ->
            when (++calls) {
                1 -> CompletionResponse(
                    "",
                    toolCalls = listOf(ToolCall("wa-profile", "whatsapp", mapOf("action" to "get_profile"))),
                    tokensUsed = TokenUsage(promptTokens = 500, totalTokens = 500)
                )
                else -> CompletionResponse(
                    "I'll open WhatsApp and read the profile now.",
                    tokensUsed = TokenUsage(promptTokens = 500, totalTokens = 500)
                )
            }
        }, config = AgentConfig(maxIterations = 6, enableRetry = false, enableMemoryTrimming = false))

        val events = pipeline.execute(goal, modelId = "gpt-4o-mini", scopePath = "/tmp").toList()

        val errors = events.filterIsInstance<AgentEvent.Error>()
        assertEquals(1, errors.size)
        val terminal = errors.single().terminal ?: error("Expected a terminal refusal")
        val renderedMessage = RunEnding.message(terminal, errors.single().message, null)
        assertTrue(renderedMessage.content.contains("Nothing was opened or changed"))
        assertEquals(terminal.sentence, renderedMessage.content)
        assertTrue(events.none { it is AgentEvent.FinalAnswer })
        assertEquals(listOf("whatsapp"), tools.dispatched)
    }
}
