package com.omnidev.workspace.domain.measurement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The scorecard arithmetic, on records whose expected numbers a reader can check by hand.
 *
 * The rule that matters most here: a number with no sample behind it is null, never zero, so an
 * unmeasured thing cannot look like a measured nothing.
 */
class ScorecardTest {

    private fun run(
        id: String,
        verified: Boolean,
        accepted: Int = if (verified) 1 else 0,
        rejected: Int? = 0,
        calls: Int = 2,
        cycles: Int = 1,
        retries: Int = 0,
        cost: Double = 0.0,
        wall: Long = 1_000,
        invocations: List<InvocationSample> = emptyList()
    ) = RunSample(
        taskId = id,
        status = if (verified) "COMPLETED" else "INCOMPLETE",
        verified = verified,
        claimsAccepted = accepted,
        claimsRejected = rejected,
        toolCalls = calls,
        cycles = cycles,
        retries = retries,
        costUsd = cost,
        wallMs = wall,
        invocations = invocations
    )

    @Test fun `an empty sample reports nothing rather than zero`() {
        val card = Scorecard.of(emptyList())
        assertEquals(0, card.tasks)
        assertNull(card.verifiedCompletionRate)
        assertNull(card.falseAcceptanceRate)
        assertNull(card.rejectedClaimRate)
        assertNull(card.goalHoldRate)
        assertNull(card.medianToolCalls)
        assertNull(card.costPerVerifiedTask)
        assertNull(card.medianWallMs)
        assertEquals(emptyMap<String, Int>(), card.refusals)
    }

    @Test fun `rates use the sample that exists`() {
        val card = Scorecard.of(
            listOf(
                run("a", verified = true, calls = 1),
                run("b", verified = false, accepted = 1, calls = 2),
                run("c", verified = false, accepted = 0, rejected = 1, calls = 3),
                run("d", verified = true, calls = 4)
            )
        )
        assertEquals(4, card.tasks)
        assertEquals(2, card.verifiedCompletions)
        assertEquals(0.5, card.verifiedCompletionRate!!, 1e-9)
        // Three accepted claims, and the one on the run that never verified is the false one.
        assertEquals(3, card.acceptedClaims)
        assertEquals(1.0 / 3.0, card.falseAcceptanceRate!!, 1e-9)
        // Four claims in total, one refused.
        assertEquals(0.25, card.rejectedClaimRate!!, 1e-9)
        // Two middles, averaged.
        assertEquals(2.5, card.medianToolCalls!!, 1e-9)
        assertEquals(1.0, card.medianCycles!!, 1e-9)
    }

    @Test fun `a refused claim is only reported when every run saw its refusals`() {
        val observed = Scorecard.of(listOf(run("a", verified = false, accepted = 0, rejected = 2)))
        assertEquals(1.0, observed.rejectedClaimRate!!, 1e-9)

        val partial = Scorecard.of(
            listOf(
                run("a", verified = false, accepted = 0, rejected = 1),
                run("b", verified = false, accepted = 0, rejected = null)
            )
        )
        assertNull(partial.rejectedClaimRate)
    }

    @Test fun `goals count only the calls that declared one`() {
        val card = Scorecard.of(
            listOf(
                run(
                    "a", verified = true,
                    invocations = listOf(
                        InvocationSample("semantic_ui", isError = false, goalBearing = false, durationMs = 90),
                        InvocationSample("semantic_ui", isError = false, goalBearing = true, durationMs = 400),
                        InvocationSample(
                            "semantic_ui", isError = true,
                            classification = InvocationSample.POSTCONDITION_FAILED,
                            goalBearing = true, durationMs = 2_000
                        )
                    )
                )
            )
        )
        assertEquals(2, card.goalBearingCalls)
        assertEquals(0.5, card.goalHoldRate!!, 1e-9)
        // Only the held call contributes its time.
        assertEquals(400.0, card.medianGoalHoldMs!!, 1e-9)
        assertEquals(mapOf(InvocationSample.POSTCONDITION_FAILED to 1), card.refusals)
    }

    @Test fun `a call that declared no goal is never held`() {
        val sample = InvocationSample("semantic_ui", isError = false, goalBearing = false, durationMs = 50)
        assertEquals(false, sample.held)
    }

    @Test fun `cost is averaged over verified runs only`() {
        val card = Scorecard.of(
            listOf(
                run("a", verified = true, cost = 0.30),
                run("b", verified = true, cost = 0.10),
                run("c", verified = false, cost = 0.60)
            )
        )
        // 0.30 + 0.10 + 0.60 = 1.00 over two verified runs. The unverified run's cost is in the total
        // because it was still spent.
        assertEquals(0.5, card.costPerVerifiedTask!!, 1e-9)

        val noneVerified = Scorecard.of(listOf(run("a", verified = false, cost = 0.60)))
        assertNull(noneVerified.costPerVerifiedTask)
    }
}
