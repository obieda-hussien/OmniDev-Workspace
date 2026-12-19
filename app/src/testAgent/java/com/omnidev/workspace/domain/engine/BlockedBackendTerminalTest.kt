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
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #561: the run already knew the Android shell was unavailable, but the terminal only said it could
 * not finish. The sentence must name the cause and the one thing the user can do.
 */
class BlockedBackendTerminalTest {

    private val shell = ToolDefinition(
        "shizuku_command", "Run a privileged command", listOf(ToolParameter("command", "string", "Command"))
    )

    private class UnavailableShell(
        private val definitions: List<ToolDefinition>,
        private val backend: String? = null,
    ) : ToolManager {
        var dispatched = 0
        override fun getToolDefinitions() = definitions
        override suspend fun executeTool(
            name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?
        ): ToolExecutionResult {
            dispatched++
            return ToolExecutionResult(
                "This build has no Shizuku backend.", isError = true,
                classification = "SHIZUKU_UNAVAILABLE", backend = backend
            )
        }
    }

    @Test
    fun `a backend the ledger never blocked is not named as the cause`() = runTest {
        // The fake reports Termux as its backend but the run never blocks Termux, so the sentence
        // must fall back to the domain that is actually blocked, not to the reported name.
        val tools = UnavailableShell(listOf(shell), backend = "termux")
        val pipeline = AgentPipeline(tools, completionProvider = { _ ->
            CompletionResponse(
                "", toolCalls = listOf(ToolCall("c1", "shizuku_command", mapOf("command" to "ls /sdcard")))
            )
        }, config = AgentConfig(maxIterations = 2, enableRetry = false, enableMemoryTrimming = false))

        val events = pipeline.execute("list my downloads", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        val message = events.filterIsInstance<AgentEvent.Error>().lastOrNull()?.message.orEmpty()

        assertTrue(message, message.contains("Shizuku"))
        assertTrue("the unblocked name is not blamed", !message.contains("Termux"))
    }

    @Test
    fun `a run blocked on the Android shell says why and what to do`() = runTest {
        val tools = UnavailableShell(listOf(shell))
        val pipeline = AgentPipeline(tools, completionProvider = { _ ->
            CompletionResponse(
                "", toolCalls = listOf(ToolCall("c1", "shizuku_command", mapOf("command" to "ls /sdcard")))
            )
        }, config = AgentConfig(maxIterations = 2, enableRetry = false, enableMemoryTrimming = false))

        val events = pipeline.execute("list my downloads", modelId = "gpt-4o-mini", scopePath = "/tmp").toList()
        val terminal = events.filterIsInstance<AgentEvent.Error>().lastOrNull()
        assertTrue("a terminal event is published", terminal != null)
        val message = terminal!!.message
        assertTrue(message, message.contains("Shizuku"))
        assertTrue(message, message.contains("nothing was opened or changed"))
        assertTrue(message, !message.contains("SHIZUKU_UNAVAILABLE"))
    }
}
