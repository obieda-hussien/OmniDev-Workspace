package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A refusal must not turn into a different task: the operation stays owed, and the run is told when it
 * leaves it. The goal already sat in the run state every turn, so this is the ledger, not the goal.
 */
class RefusedOperationTest {
    private fun call(name: String, args: Map<String, String> = emptyMap()) = ToolCall("id", name, args)
    private fun refused(code: String) = ToolExecutionResult("$code: detail. No action executed.", true, classification = code)
    private val send = call("whatsapp_send", mapOf("action" to "send", "to" to "Sam", "text" to "hi"))

    @Test fun `a refused operation is named when the next calls leave it`() {
        val ledger = RefusedOperation()
        ledger.record(listOf(send), listOf(refused("INVALID_TOOL_ARGUMENTS")))
        val notice = ledger.notice(listOf(call("gmail_send", mapOf("to" to "Sam"))))
        assertNotNull(notice)
        assertTrue(notice!!.contains("whatsapp_send"))
        assertTrue(notice.contains("still stands"))
        assertTrue(notice.contains("corrected whatsapp_send call for the same target"))
    }

    @Test fun `the same tool coming back is the repair and settles it`() {
        val ledger = RefusedOperation()
        ledger.record(listOf(send), listOf(refused("INVALID_TOOL_ARGUMENTS")))
        val corrected = call("whatsapp_send", send.arguments + ("platform" to "android"))
        assertNull(ledger.notice(listOf(corrected)))
        assertNull(ledger.notice(listOf(call("gmail_send"))))
    }

    @Test fun `a call to the same tool for another target does not settle the operation`() {
        val ledger = RefusedOperation()
        ledger.record(listOf(send), listOf(refused("INVALID_TOOL_ARGUMENTS")))
        val notice = ledger.notice(listOf(call("whatsapp_send", mapOf("action" to "send", "to" to "Pat", "text" to "hi"))))
        assertNotNull(notice)
        assertTrue(notice!!.contains("whatsapp_send"))
    }

    @Test fun `an operation is identified by the parameters its contract requires`() {
        val contract = ToolDefinition("whatsapp_send", "Send", listOf(
            ToolParameter("action", "string", "Action"),
            ToolParameter("to", "string", "Recipient"),
            ToolParameter("platform", "string", "Platform", false)
        ))
        val ledger = RefusedOperation()
        ledger.record(listOf(send), listOf(refused("INVALID_TOOL_ARGUMENTS")), listOf(contract))
        // The repair keeps the operation's own target and adds the missing parameter, so it settles it.
        assertNull(ledger.notice(listOf(call("whatsapp_send", send.arguments + ("platform" to "android")))))
        val other = RefusedOperation()
        other.record(listOf(send), listOf(refused("INVALID_TOOL_ARGUMENTS")), listOf(contract))
        assertNotNull(other.notice(listOf(call("whatsapp_send", mapOf("action" to "send", "to" to "Pat", "text" to "hi")))))
    }

    @Test fun `a permission refusal forbids reaching the operation another way`() {
        val ledger = RefusedOperation()
        ledger.record(listOf(send), listOf(refused("TOOL_POLICY_DENIED")))
        val notice = ledger.notice(listOf(call("web_search")))!!
        assertTrue(notice.contains("do not bypass"))
        assertFalse(notice.contains("Re-issue it as a corrected"))
    }

    @Test fun `a refusal never repeats a value the call supplied`() {
        val secret = "private-credential-do-not-render"
        val ledger = RefusedOperation()
        ledger.record(
            listOf(call("whatsapp_send", mapOf("action" to "send", "to" to secret, "text" to secret))),
            listOf(refused("INVALID_TOOL_ARGUMENTS"))
        )
        val notice = ledger.notice(listOf(call("web_search")))!!
        assertFalse(notice.contains(secret))
        val refusal = ToolCallPreflight(listOf(ToolDefinition("whatsapp_send", "Send", listOf(
            ToolParameter("action", "string", "Action"),
            ToolParameter("to", "string", "Recipient")
        )))).check(ToolCall("1", "whatsapp_send", mapOf("action" to secret)))!!
        assertFalse(refusal.output.contains(secret))
    }

    @Test fun `the parameter a refusal named is not part of the operation's identity`() {
        val contract = ToolDefinition("headless_browser", "Browser", listOf(
            ToolParameter("action", "string", "Action", true, allowedValues = listOf("navigate", "screenshot"))
        ))
        val ledger = RefusedOperation()
        ledger.record(
            listOf(call("headless_browser", mapOf("action" to "snapshot"))),
            listOf(ToolExecutionResult("INVALID_TOOL_ARGUMENTS: action must be one of: navigate, screenshot.", true, classification = "INVALID_TOOL_ARGUMENTS")),
            listOf(contract)
        )
        // The corrected call changes exactly the parameter the refusal named, so it is the same operation.
        assertNull(ledger.notice(listOf(call("headless_browser", mapOf("action" to "screenshot")))))
    }

    @Test fun `a tool that answered after it ran is not a refusal before dispatch`() {
        for (code in listOf("TOOL_NOT_AVAILABLE", "TOOL_DEPENDENCY_MISSING", "TIER_DENIED", "GITHUB_PERMISSION_DENIED", "ANDROID_PERMISSION_DENIED")) {
            val ledger = RefusedOperation()
            ledger.record(listOf(send), listOf(refused(code)))
            assertNull(code, ledger.notice(listOf(call("web_search"))))
        }
    }

    @Test fun `a correction clears what the old objective was refused for`() {
        val ledger = RefusedOperation()
        ledger.record(listOf(send), listOf(refused("INVALID_TOOL_ARGUMENTS")))
        ledger.clear()
        assertNull(ledger.notice(listOf(call("web_search"))))
        assertTrue(ledger.problems().isEmpty())
    }

    @Test fun `an outstanding operation is named once, not every turn`() {
        val ledger = RefusedOperation()
        ledger.record(listOf(send), listOf(refused("TOOL_NOT_EXPOSED")))
        assertNotNull(ledger.notice(listOf(call("web_search"))))
        assertNull(ledger.notice(listOf(call("web_search"))))
    }

    @Test fun `a permission refusal asks for the permission rather than a different task`() {
        val ledger = RefusedOperation()
        ledger.record(listOf(send), listOf(refused("TOOL_POLICY_DENIED")))
        val notice = ledger.notice(listOf(call("web_search")))!!
        assertTrue(notice.contains("permission"))
        assertFalse(notice.contains("corrected whatsapp_send call"))
    }

    @Test fun `a tool that refused on the merits is not an outstanding call`() {
        val ledger = RefusedOperation()
        ledger.record(listOf(send), listOf(ToolExecutionResult("recipient blocked", true, classification = "RECIPIENT_UNAVAILABLE")))
        assertNull(ledger.notice(listOf(call("web_search"))))
    }

    @Test fun `the refusal itself says the operation still stands`() {
        val guard = ToolCallPreflight(listOf(ToolDefinition("whatsapp_send", "Send", listOf(
            ToolParameter("action", "string", "Action"),
            ToolParameter("to", "string", "Recipient"),
            ToolParameter("platform", "string", "Platform")
        ))))
        val refusal = guard.check(ToolCall("1", "whatsapp_send", mapOf("action" to "send", "to" to "Sam")))!!
        assertEquals("INVALID_TOOL_ARGUMENTS", refusal.classification)
        assertTrue(refusal.output.contains("platform"))
        assertTrue(refusal.output.contains("still stands"))
        assertTrue(refusal.output.contains("corrected whatsapp_send call for the same target"))
        assertFalse(refusal.output.contains("correct the call using its advertised schema"))
    }
}
