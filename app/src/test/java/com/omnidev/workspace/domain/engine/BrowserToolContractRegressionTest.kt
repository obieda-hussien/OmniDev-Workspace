package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.BrowserToolPolicy
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolParameter
import org.junit.Assert.*
import org.junit.Test

class BrowserToolContractRegressionTest {
    private val name = "headless_browser"
    private val contract = ToolDefinition(name, "Browser", listOf(
        ToolParameter("action", "string", "Browser action", allowedValues = BrowserToolPolicy.liteActions.sorted()),
        ToolParameter("url", "string", "URL", false),
        ToolParameter("selector", "string", "Selector", false),
        ToolParameter("session_id", "string", "Session", false)
    ).map(BrowserToolPolicy::bindActionRequirements))
    private val guard = ToolCallPreflight(listOf(contract))
    private fun call(vararg args: Pair<String, String>) = ToolCall("browser-call", name, mapOf(*args))

    @Test fun omittedAndEmptyCallsFailWithReadOnlyRecoveryExamples() {
        for (bad in listOf(call(), call().copy(argumentError = "malformed-private-argument"))) {
            val failure = guard.check(bad) ?: error("Empty browser call passed")
            assertEquals("INVALID_TOOL_ARGUMENTS", failure.classification)
            assertTrue(failure.output.contains("""{"action":"get_dom"}"""))
            assertTrue(failure.output.contains("""{"action":"navigate","url":"https://example.com"}"""))
            assertFalse(failure.output.contains("malformed-private-argument"))
        }
    }

    @Test fun dependentFieldsAreCheckedBeforeDispatch() {
        for ((action, field) in mapOf("navigate" to "url", "click" to "selector", "switch_session" to "session_id")) {
            val failure = guard.check(call("action" to action)) ?: error("Missing field passed: $field")
            assertTrue(failure.output.contains("field=$field"))
        }
        assertNull(guard.check(call("action" to "get_dom", "session_id" to "same-session")))
        assertNull(guard.check(call("action" to "navigate", "url" to "https://example.com")))
    }

    @Test fun recoveryDoesNotExposeAnActionAbsentFromTheCurrentCatalog() {
        val restricted = ToolCorrectionAdvisor(listOf(contract.copy(parameters = contract.parameters.map {
            if (it.name == "action") it.copy(allowedValues = listOf("list_sessions")) else it
        })))
        val feedback = restricted.review(call().copy(argumentError = "invalid")).render()
        assertFalse(feedback.contains("navigate"))
        assertFalse(feedback.contains("get_dom"))
    }

    @Test fun mentionIsPreferenceForTheExistingTaskNotAnEmptyToolCall() {
        val prompt = MentionFocus.parse("@tool:headless_browser").prompt()
        assertTrue(prompt.contains("current goal"))
        assertTrue(prompt.contains("last verified result"))
        assertTrue(prompt.contains("never call the browser with empty arguments"))
    }
}
