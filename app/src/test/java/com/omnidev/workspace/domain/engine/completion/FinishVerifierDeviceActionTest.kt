package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.domain.engine.RunEvidenceLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R4 asks for one successful non-read action. A device run that tapped and missed must say so, and a run
 * that only dumped the tree must still fail.
 */
class FinishVerifierDeviceActionTest {

    private val run = "run-1"
    private val clickTarget = "action=click node_id=N3 expect=appears:Wi-Fi"

    private fun ref(
        seq: Int,
        tool: String,
        target: String,
        outcome: RunEvidenceLedger.Outcome,
        kind: EvidenceKinds.Kind
    ) = EvidenceRef("c$seq", seq, tool, target, outcome, kind, run, null)

    private fun context(vararg refs: EvidenceRef) = VerificationContext(
        runId = run, workerId = null, evidence = refs.toList(),
        requireExecution = true, requireAction = true
    )

    private fun claim(vararg ids: String) = FinishRequest(FinishStatus.COMPLETED, "Wi-Fi is on", ids.toList())

    @Test fun `a click whose goal held satisfies the action check`() {
        val ctx = context(ref(1, "semantic_ui", clickTarget, RunEvidenceLedger.Outcome.OK, EvidenceKinds.Kind.ACTION))
        val evaluation = FinishVerifier.evaluate(ctx, claim("c1"))

        assertTrue(evaluation.results.single { it.criterion.id == "R4" }.met)
        assertTrue(evaluation.problems.toString(), evaluation.accepted)
    }

    @Test fun `a dump tree only run still fails the action check`() {
        val ctx = context(ref(1, "semantic_ui", "action=dump_tree", RunEvidenceLedger.Outcome.OK, EvidenceKinds.Kind.READ))
        val evaluation = FinishVerifier.evaluate(ctx, claim("c1"))
        val r4 = evaluation.results.single { it.criterion.id == "R4" }

        assertFalse(r4.met)
        assertEquals("only reads succeeded", r4.reason)
        assertFalse(evaluation.accepted)
    }

    @Test fun `a device action that missed names itself instead of claiming only reads`() {
        val ctx = context(ref(1, "semantic_ui", clickTarget, RunEvidenceLedger.Outcome.ERROR, EvidenceKinds.Kind.ACTION))
        val evaluation = FinishVerifier.evaluate(ctx, claim("c1"))
        val r4 = evaluation.results.single { it.criterion.id == "R4" }

        assertFalse(r4.met)
        assertEquals(
            "the device action did not land: click node_id=N3 expect=appears:Wi-Fi ended ERROR",
            r4.reason
        )
        assertTrue(evaluation.problems.any { it.contains("the device action did not land: click node_id=N3 expect=appears:Wi-Fi ended ERROR") })
        assertFalse(evaluation.accepted)
    }
}
