package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A failed goal is not a failed call that disappears: it stays open in the deterministic ledger until
 * a later success reaches the same goal, and it names the node so two clicks are never confused.
 */
class RunEvidenceLedgerPostconditionTest {

    private fun click(id: String, nodeId: String, goal: String) = ToolCall(
        id, "semantic_ui",
        mapOf("action" to "click", "node_id" to nodeId, "postcondition" to goal)
    )

    private fun failedClick(id: String = "c1", nodeId: String = "N3") =
        click(id, nodeId, """{"appears":"Wi-Fi"}""") to ToolCallResult(
            id, "semantic_ui",
            "POSTCONDITION_FAILED: clicked [$nodeId] expecting 'Wi-Fi' on screen; after 2000ms " +
                "com.android.settings showed: Network & internet",
            true
        )

    private fun reachedClick(id: String = "c2", nodeId: String = "N3") =
        click(id, nodeId, """{"appears":"Wi-Fi"}""") to ToolCallResult(
            id, "semantic_ui", "✅ clicked [$nodeId]; goal confirmed: 'Wi-Fi' appeared after 500ms"
        )

    private fun RunEvidenceLedger.recordFailed(call: ToolCall, result: ToolCallResult) =
        record(call, result, RunEvidenceLedger.POSTCONDITION_FAILED)

    @Test fun `the target names the node and the goal so a failure can be matched later`() {
        val ledger = RunEvidenceLedger("run")
        val (call, result) = failedClick()
        ledger.recordFailed(call, result)

        val target = ledger.snapshot().single().target
        assertTrue(target.contains("action=click"))
        assertTrue(target.contains("node_id=N3"))
        assertTrue(target.contains("expect=appears:Wi-Fi"))
    }

    @Test fun `a failed goal stays open until a later success reaches it`() {
        val ledger = RunEvidenceLedger("run")
        val (failedCall, failedResult) = failedClick()
        ledger.recordFailed(failedCall, failedResult)

        assertEquals(1, ledger.unresolvedPostconditionSteps().size)
        assertTrue(ledger.unresolvedPostconditionSteps().single().contains("did not reach the goal it declared"))

        val (okCall, okResult) = reachedClick()
        ledger.record(okCall, okResult)

        assertTrue(ledger.unresolvedPostconditionSteps().isEmpty())
    }

    @Test fun `a success on a different node does not close the failed goal`() {
        val ledger = RunEvidenceLedger("run")
        val (failedCall, failedResult) = failedClick(nodeId = "N3")
        ledger.recordFailed(failedCall, failedResult)

        val (otherCall, otherResult) = reachedClick(nodeId = "N7")
        ledger.record(otherCall, otherResult)

        assertEquals(1, ledger.unresolvedPostconditionSteps().size)
    }

    @Test fun `another tool reaching the same node closes the failed goal`() {
        val ledger = RunEvidenceLedger("run")
        val (failedCall, failedResult) = failedClick(nodeId = "N3")
        ledger.recordFailed(failedCall, failedResult)

        ledger.record(
            ToolCall("c9", "semantic_ui", mapOf("action" to "force_click", "node_id" to "N3", "postcondition" to """{"appears":"Wi-Fi"}""")),
            ToolCallResult("c9", "semantic_ui", "✅ force-clicked [N3]; goal confirmed: 'Wi-Fi' appeared after 400ms")
        )

        assertTrue(ledger.unresolvedPostconditionSteps().isEmpty())
    }

    @Test fun `a different goal on the same node does not close the failed one`() {
        val ledger = RunEvidenceLedger("run")
        val (failedCall, failedResult) = failedClick(nodeId = "N3")
        ledger.recordFailed(failedCall, failedResult)

        ledger.record(
            ToolCall("c4", "semantic_ui", mapOf("action" to "click", "node_id" to "N3", "postcondition" to """{"appears":"Bluetooth"}""")),
            ToolCallResult("c4", "semantic_ui", "✅ clicked [N3]; goal confirmed: 'Bluetooth' appeared after 300ms")
        )

        assertEquals(1, ledger.unresolvedPostconditionSteps().size)
    }
}
