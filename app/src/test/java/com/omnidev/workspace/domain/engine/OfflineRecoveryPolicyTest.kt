package com.omnidev.workspace.domain.engine

import org.junit.Assert.*
import org.junit.Test

class OfflineRecoveryPolicyTest {
    @Test fun `truncated text envelope stays blocked and correction excludes raw input`() {
        val malformed = TextToolCallAdapter.adapt(OfflineRecoveryFixture.malformed()).toolCalls.single()
        val preflight = ToolCallPreflight(listOf(RunToolCatalog.DISCOVER, OfflineRecoveryFixture.browser))
        val outputs = preflight.checkBatch(listOf(malformed, OfflineRecoveryFixture.read()))
        assertEquals(listOf("INVALID_TOOL_ARGUMENTS", "BATCH_PREFLIGHT_BLOCKED"), outputs.map { it?.classification })
        val report = requireNotNull(outputs.first()).output
        assertTrue(report, "MALFORMED_ARGUMENTS" in report && "Complete JSON envelope" in report)
        assertFalse(report.contains(OfflineRecoveryFixture.PRIVATE_CANARY))
        assertNull(preflight.check(OfflineRecoveryFixture.read()))
    }

    @Test fun `the malformed result does not count as verified progress`() {
        val fixture = OfflineRecoveryFixture
        val response = TextToolCallAdapter.adapt(fixture.malformed())
        val preflight = ToolCallPreflight(listOf(RunToolCatalog.DISCOVER, fixture.browser))
        val rejected = requireNotNull(preflight.check(response.toolCalls.single()))
        val budget = ModelActionProgressBudget()
        budget.onModelResponse(12_000, response.toolCalls, response.content, toolsAvailable = true)
        budget.onToolResults(response.toolCalls, listOf(rejected))
        assertEquals(ModelActionProgressBudget.Strategy.FOCUS, budget.nextStrategy())
        assertEquals(listOf(
            ModelActionProgressBudget.Strategy.DECOMPOSE, ModelActionProgressBudget.Strategy.ALTERNATIVE,
            ModelActionProgressBudget.Strategy.EXHAUSTED
        ), List(3) {
            val stalled = fixture.stalled()
            budget.onModelResponse(12_000, stalled.toolCalls, stalled.content, toolsAvailable = true)
            budget.nextStrategy()
        })
        assertTrue(budget.failureMessage(fixture.GOAL).startsWith("NO_VERIFIED_PROGRESS:"))
    }
}
