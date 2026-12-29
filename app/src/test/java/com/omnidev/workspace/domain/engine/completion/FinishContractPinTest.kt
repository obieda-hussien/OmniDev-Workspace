package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.domain.engine.PipelineRecovery
import com.omnidev.workspace.domain.engine.RunEvidenceLedger
import org.junit.Assert.*
import org.junit.Test

class FinishContractPinTest {
    @Test fun `incomplete prefix literals stay identical across runtime and protocol`() {
        assertEquals(PipelineRecovery.INCOMPLETE_PREFIX, FinishDispatch.INCOMPLETE_PREFIX)
        assertEquals(PipelineRecovery.INCOMPLETE_PREFIX, FinishStatus.INCOMPLETE.label)
    }

    @Test fun `mixed batch is rejected whole and every call gets a paired result`() {
        val id = RunIdentity("run-m", null)
        val ledger = RunEvidenceLedger(id.runId, null)
        val policy = FinalizationPolicy(true, true)
        val gate = FinishGate(ledger, RunState("goal", ledger, emptyList(), true), policy, id)
        val finish = ToolCall("f1", FinishTool.NAME, mapOf("status" to "completed", "summary" to "x"))
        val other = ToolCall("t1", "read_file", mapOf("path" to "/a"))
        val step = FinishDispatch.explicit(gate, finish, CompletionResponse("", listOf(other, finish)))
        assertNull(step.publish)
        assertEquals(2, step.append[1].toolResults.size)
        assertTrue(step.append[1].toolResults.all { it.isError })
    }

    /**
     * The notice tells the run its refused operation still stands; the gate is what makes that binding. No
     * evidence of a refused operation can exist, so a completed claim on top of one is a claim about
     * something the person did not ask for.
     */
    @Test fun `a completed claim is rejected while a refused operation is unaddressed`() {
        val id = RunIdentity("run-r", null)
        val ledger = RunEvidenceLedger(id.runId, null)
        val gate = FinishGate(ledger, RunState("goal", ledger, emptyList(), true), FinalizationPolicy(true, true), id)
        gate.refusedOperations = { listOf("whatsapp_send was refused before it ran (INVALID_TOOL_ARGUMENTS)") }
        val rejected = gate.implicit("Done - sent it.")
        assertTrue(rejected is GateResult.Reject)
        assertTrue((rejected as GateResult.Reject).feedback.contains("refused operation"))
        gate.refusedOperations = { emptyList() }
        val withoutRefusal = gate.implicit("Done - sent it.")
        assertTrue((withoutRefusal as? GateResult.Reject)?.feedback?.contains("refused operation") != true)
    }

    @Test fun `implicit incomplete prefix is published as incomplete without verification`() {
        val id = RunIdentity("run-i", null)
        val ledger = RunEvidenceLedger(id.runId, null)
        val gate = FinishGate(ledger, RunState("g", ledger, emptyList(), true), FinalizationPolicy(true, true), id)
        val step = FinishDispatch.implicit(gate, "[Incomplete] stalled")
        assertEquals(FinishStatus.INCOMPLETE, step.publish!!.status)
    }
}
