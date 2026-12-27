package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.domain.engine.ToolCallPreflight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Listing packages takes no target. The schema used to require one for every action, so "list the
 * packages" was refused for a parameter the action does not use - and a model that satisfies a
 * schema it cannot satisfy honestly tends to invent the value, then report the filtered list it gets
 * back as if it were the answer.
 */
class PackageInstallerContractTest {
    private val guard = ToolCallPreflight(PackageInstallerTool.getToolDefinitions())

    private fun call(arguments: Map<String, String>) =
        ToolCall("packages", "package_installer_tool", arguments)

    @Test
    fun `listing packages needs nothing but the action`() {
        assertNull(guard.check(call(mapOf("action" to "list_packages"))))
        assertNull(guard.check(call(mapOf("action" to "list_packages", "target" to "com.example"))))
    }

    @Test
    fun `installing and uninstalling still name what they act on`() {
        for (action in listOf("install", "uninstall")) {
            val missing = guard.check(call(mapOf("action" to action)))
                ?: error("$action passed without a target")
            assertEquals("INVALID_TOOL_ARGUMENTS", missing.classification)
            assertTrue(missing.output, missing.output.contains("target"))
            assertNull(guard.check(call(mapOf("action" to action, "target" to "com.example.app"))))
        }
    }

    @Test
    fun `an action this tool does not dispatch is refused by name`() {
        val invented = guard.check(call(mapOf("action" to "remove", "target" to "com.example.app")))
            ?: error("An unknown action passed")
        assertEquals("INVALID_TOOL_ARGUMENTS", invented.classification)
        assertTrue(invented.output, invented.output.contains("list_packages"))
    }
}
