package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolParameter
import org.junit.Assert.*
import org.junit.Test

class RuntimeShellCallCorrectionTest {
    private val original = ToolCall("logged", "agent_runtime", mapOf("action" to "shell", "command" to "git --version"))
    private val contract = ToolDefinition("agent_runtime", "Runtime", listOf(
        ToolParameter("action", "string", "Action", allowedValues = listOf("shell_script", "termux_run")),
        ToolParameter("script", "string", "Script", required = false)
    ))

    @Test fun `logged git version shell call is corrected exactly once and passes exact preflight`() {
        val preflight = ToolCallPreflight(listOf(contract))
        assertEquals("INVALID_TOOL_ARGUMENTS", preflight.check(original)?.classification)
        val corrected = preflight.correctRuntimeAlias(original)
        assertEquals(mapOf("action" to "shell_script", "script" to "git --version"), corrected.arguments)
        assertEquals("action=shell, parameter=command", corrected.correctionOrigin)
        assertNull(preflight.check(corrected))
        assertSame(corrected, preflight.correctRuntimeAlias(corrected))
    }

    @Test fun `conflicting inputs or an unavailable exact contract are left for rejection`() {
        val ambiguous = original.copy(arguments = original.arguments + ("script" to "pwd"))
        val preflight = ToolCallPreflight(listOf(contract))
        assertSame(ambiguous, preflight.correctRuntimeAlias(ambiguous))
        assertTrue(preflight.check(ambiguous)!!.output.contains("shell_script with script; provide only one script value"))
        assertSame(original, ToolCallPreflight(emptyList()).correctRuntimeAlias(original))
    }
}
