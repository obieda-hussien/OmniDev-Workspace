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
 * #560: opening an installed app must not depend on a shell backend. Before the preflight correction,
 * this run dispatched `shizuku_command`, the ledger blocked android-shell, and the turn ended asking
 * the user to open the app himself.
 */
class AppLaunchRoutingTest {

    private val appManager = ToolDefinition(
        "app_manager_tool", "Manage installed applications",
        listOf(
            ToolParameter("action", "string", "Action", allowedValues = listOf("list_installed", "launch_app")),
            ToolParameter("packageName", "string", "Target package name.", required = false),
        )
    )
    private val shell = ToolDefinition(
        "shizuku_command", "Run a privileged command", listOf(ToolParameter("command", "string", "Command"))
    )

    private class RecordingTools(
        private val definitions: List<ToolDefinition>,
        private val shellResult: ToolExecutionResult,
    ) : ToolManager {
        val executed = mutableListOf<String>()
        val arguments = mutableListOf<Map<String, String>>()
        override fun getToolDefinitions() = definitions
        override suspend fun executeTool(
            name: String, arguments: Map<String, String>, scopePath: String?, origin: ToolOrigin?
        ): ToolExecutionResult {
            executed += name
            this.arguments += arguments
            return if (name == "shizuku_command") shellResult
            else ToolExecutionResult("com.google.android.youtube opened", isError = false)
        }
    }

    @Test
    fun `a launch command goes through the app manager when the shell has no backend`() = runTest {
        val tools = RecordingTools(
            listOf(appManager, shell),
            ToolExecutionResult("Shizuku is not running", isError = true, classification = "SHIZUKU_UNAVAILABLE"),
        )
        var calls = 0
        val pipeline = AgentPipeline(tools, completionProvider = { _ ->
            calls++
            if (calls == 1) {
                CompletionResponse(
                    "", toolCalls = listOf(
                        ToolCall("c1", "shizuku_command",
                            mapOf("command" to "am start -p com.google.android.youtube"))
                    )
                )
            } else CompletionResponse("YouTube is open.")
        }, config = AgentConfig(maxIterations = 6, enableRetry = false, enableMemoryTrimming = false))

        val events = pipeline.execute(
            "افتح يوتيوب @tool:app_manager_tool", modelId = "gpt-4o-mini", scopePath = "/tmp"
        ).toList()

        assertEquals(listOf("app_manager_tool"), tools.executed)
        assertEquals(
            "the corrected call names the package the command named",
            mapOf("action" to "launch_app", "packageName" to "com.google.android.youtube"),
            tools.arguments.single()
        )
        assertTrue(
            "no blocked-backend terminal",
            events.none { it is AgentEvent.Error && it.message.contains("RUNTIME_BACKEND_BLOCKED") }
        )
    }

    /**
     * A person who names the shell tool is asking for the shell. The correction must not quietly
     * overrule that, even when the command happens to be a launcher launch.
     */
    @Test
    fun `an explicitly mentioned shell tool keeps its call`() = runTest {
        val tools = RecordingTools(
            listOf(appManager, shell),
            ToolExecutionResult("Shizuku is not running", isError = true, classification = "SHIZUKU_UNAVAILABLE"),
        )
        var calls = 0
        val pipeline = AgentPipeline(tools, completionProvider = { _ ->
            calls++
            if (calls == 1) {
                CompletionResponse(
                    "", toolCalls = listOf(
                        ToolCall("c1", "shizuku_command",
                            mapOf("command" to "am start -p com.google.android.youtube"))
                    )
                )
            } else CompletionResponse("The shell is not available.")
        }, config = AgentConfig(maxIterations = 3, enableRetry = false, enableMemoryTrimming = false))

        pipeline.execute(
            "استخدم @tool:shizuku_command عشان تفتح يوتيوب", modelId = "gpt-4o-mini", scopePath = "/tmp"
        ).toList()

        assertEquals(listOf("shizuku_command"), tools.executed)
    }
}
