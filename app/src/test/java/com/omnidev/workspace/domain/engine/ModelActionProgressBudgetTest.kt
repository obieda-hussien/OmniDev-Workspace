package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolExecutionResult
import org.junit.Assert.*
import org.junit.Test

class ModelActionProgressBudgetTest {
    @Test fun `three token-heavy rounds after the logged failed call trigger a different strategy`() {
        val budget = ModelActionProgressBudget()
        val original = ToolCall("logged", "agent_runtime", mapOf("action" to "shell", "command" to "git --version"))
        budget.onModelResponse(9_000, listOf(original), "", true)
        budget.onToolResults(listOf(original), listOf(
            ToolExecutionResult("INVALID_TOOL_ARGUMENTS", true, classification = "INVALID_TOOL_ARGUMENTS")
        ))
        val strategies = List(3) {
            budget.onModelResponse(10_000, emptyList(), "", true)
            budget.nextStrategy()
        }
        assertEquals(ModelActionProgressBudget.Strategy.FOCUS, strategies[0])
        assertTrue(ModelActionProgressBudget.Strategy.DECOMPOSE in strategies)
        assertFalse(strategies.contains(ModelActionProgressBudget.Strategy.EXHAUSTED))
    }

    @Test fun `three strategy changes retain the selected model and end with a concrete request`() {
        val budget = ModelActionProgressBudget(3_000)
        assertEquals(listOf(
            ModelActionProgressBudget.Strategy.FOCUS,
            ModelActionProgressBudget.Strategy.DECOMPOSE,
            ModelActionProgressBudget.Strategy.ALTERNATIVE,
            ModelActionProgressBudget.Strategy.EXHAUSTED
        ), List(4) {
            budget.onModelResponse(1_000, emptyList(), "", true)
            budget.nextStrategy()
        })
        val request = com.omnidev.workspace.data.model.CompletionRequest("selected-model", emptyList())
        assertEquals("selected-model", budget.pinRecoveryRequest(request).modelId)
        assertTrue(budget.failureMessage("Verify Git is available").contains("I need you"))
        assertTrue(budget.failureMessage("Verify Git is available").contains("Verify Git is available"))
    }

    @Test fun `recovery never bypasses provider credential resolution`() {
        val budget = ModelActionProgressBudget(3_000)
        budget.observeModel("fallback-provider-model")
        budget.onModelResponse(1_000, emptyList(), "", true)
        assertEquals(ModelActionProgressBudget.Strategy.FOCUS, budget.nextStrategy())
        val manual = com.omnidev.workspace.data.model.CompletionRequest(
            "original-provider-model", emptyList(), apiKey = "synthetic-original-key"
        )
        assertEquals(manual, budget.pinRecoveryRequest(manual))
        val auto = manual.copy(autoRouteRole = com.omnidev.workspace.data.model.ModelRole.CHAT)
        val recovered = budget.pinRecoveryRequest(auto)
        assertEquals("fallback-provider-model", recovered.modelId)
        assertEquals(auto.autoRouteRole, recovered.autoRouteRole)
        assertEquals(auto.autoRoutePinScope, recovered.autoRoutePinScope)
    }

    @Test fun `thinking without tools is bounded`() {
        val budget = ModelActionProgressBudget(2000)
        assertFalse(budget.onModelResponse(900, emptyList(), "", true))
        assertFalse(budget.onModelResponse(999, emptyList(), "", true))
        assertTrue(budget.onModelResponse(101, emptyList(), "", true))
    }

    @Test fun `real progress resets budget but failed and discovery calls do not`() {
        val budget = ModelActionProgressBudget(1000)
        val call = ToolCall("call1", "github_manager", mapOf("action" to "get_repo"))
        assertFalse(budget.onModelResponse(900, emptyList(), "", true))
        budget.onToolResults(listOf(call), listOf(ToolExecutionResult("error", true)))
        assertTrue(budget.onModelResponse(100, emptyList(), "", true))
        budget.onToolResults(listOf(call), listOf(ToolExecutionResult("verified remote info")))
        assertFalse(budget.onModelResponse(100, emptyList(), "", true))
    }

    // #547 item 5: the ceiling is a separate, unconditional account of what one step may spend.

    @Test fun `planning turns count against the step even before focused recovery`() {
        val budget = ModelActionProgressBudget(30_000)

        budget.chargePlanning(12_000)
        budget.chargePlanning(12_000)

        assertFalse("24,000 of 30,000 is still inside the ceiling", budget.ceilingReached())
        assertEquals(24_000, budget.spentSinceProgress())
        budget.chargePlanning(6_000)
        assertTrue("30,000 of 30,000 is the ceiling", budget.ceilingReached())
    }

    @Test fun `prose the stall detector cannot classify still spends the ceiling`() {
        val budget = ModelActionProgressBudget(30_000)

        repeat(3) { budget.onModelResponse(10_000, emptyList(), "Still working through it.", true) }

        assertFalse("the old stall signal never fires for prose", budget.onModelResponse(0, emptyList(), "text", true))
        assertTrue("the ceiling does", budget.ceilingReached())
        assertEquals(30_000, budget.spentSinceProgress())
    }

    @Test fun `a real tool observation resets the ceiling and a failure does not`() {
        val budget = ModelActionProgressBudget(30_000)
        val call = ToolCall("c1", "page_reader", mapOf("url" to "https://example.test"))
        budget.onModelResponse(30_000, emptyList(), "", true)
        assertTrue(budget.ceilingReached())

        budget.onToolResults(listOf(call), listOf(ToolExecutionResult("HTTP 503", true)))
        assertTrue("a failure is not progress", budget.ceilingReached())

        budget.onToolResults(listOf(call), listOf(ToolExecutionResult("read 12 lines")))
        assertFalse("progress starts a fresh step", budget.ceilingReached())
        assertEquals(0, budget.spentSinceProgress())
    }

    @Test fun `actual answer and tool proposals are not prematurely killed`() {
        val budget = ModelActionProgressBudget(1000)
        assertFalse(budget.onModelResponse(2000, emptyList(), "The verified result is ready.", true))
        assertFalse(budget.onModelResponse(2000, listOf(
            ToolCall("t", "github_manager", mapOf("action" to "get_repo"))), "", true))
        assertFalse(budget.onModelResponse(2000, emptyList(), "", false))
    }
}
