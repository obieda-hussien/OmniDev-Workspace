package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The in-chat arm path: what the agent may ask for, and what is refused before anything is stored.
 */
class AutopilotArmToolTest {

    @Test
    fun armKeepsTheOwnersWordsAndAnOmittedLimitStaysEmpty() {
        val request = AutopilotArmTool.parse(mapOf("action" to "arm", "task" to "  Watch the support chat  "))
        assertEquals(AutopilotArmTool.Request.Arm("Watch the support chat", null), request)
    }

    @Test
    fun armCarriesTheLimitTheOwnerStated() {
        val request = AutopilotArmTool.parse(
            mapOf("action" to "Arm", "task" to "Answer the group", "instruction" to "reply to any Telegram message")
        )
        assertEquals(
            AutopilotArmTool.Request.Arm("Answer the group", "reply to any Telegram message"),
            request
        )
    }

    @Test
    fun blankTaskIsRefused() {
        listOf(null, "", "   ").forEach { task ->
            val arguments = buildMap {
                put("action", "arm")
                task?.let { put("task", it) }
            }
            val request = AutopilotArmTool.parse(arguments)
            assertTrue("task=$task gave $request", request is AutopilotArmTool.Request.Invalid)
        }
    }

    @Test
    fun oversizedTaskAndLimitAreRefused() {
        val longTask = "x".repeat(AutopilotArmTool.MAX_TASK_CHARS + 1)
        assertTrue(
            AutopilotArmTool.parse(mapOf("action" to "arm", "task" to longTask))
                is AutopilotArmTool.Request.Invalid
        )
        val longInstruction = "y".repeat(AutopilotArmTool.MAX_INSTRUCTION_CHARS + 1)
        assertTrue(
            AutopilotArmTool.parse(
                mapOf("action" to "arm", "task" to "Watch", "instruction" to longInstruction)
            ) is AutopilotArmTool.Request.Invalid
        )
    }

    @Test
    fun disarmNeedsNothingButTheAction() {
        assertEquals(AutopilotArmTool.Request.Disarm, AutopilotArmTool.parse(mapOf("action" to "disarm")))
        assertEquals(AutopilotArmTool.Request.Disarm, AutopilotArmTool.parse(mapOf("action" to " Disarm ")))
    }

    @Test
    fun missingOrUnknownActionIsRefused() {
        assertTrue(AutopilotArmTool.parse(emptyMap()) is AutopilotArmTool.Request.Invalid)
        assertTrue(
            AutopilotArmTool.parse(mapOf("action" to "start", "task" to "Watch"))
                is AutopilotArmTool.Request.Invalid
        )
    }

    @Test
    fun theToolIsOfferedToTheModel() {
        val definition = AutopilotArmTool.definitions().single()
        assertEquals(AutopilotArmTool.NAME, definition.name)
        assertEquals(listOf("arm", "disarm"), definition.parameters.first().allowedValues)
    }
}
