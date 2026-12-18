package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #547 item 5 at the recovery helpers: the step ceiling stops the attempt, but it never turns a
 * blank reply into a silent success.
 */
class RecoveryCeilingGuardTest {
    private fun spentBudget(): ModelActionProgressBudget =
        ModelActionProgressBudget(30_000).apply { chargePlanning(30_000) }

    @Test
    fun `a spent ceiling gives up a stall instead of returning nothing`() {
        val step = PipelineRecovery.stall(AgentRecoveryGovernor(), "", null, toolsAvailable = true, budget = spentBudget())

        assertNotNull("a blank reply must still become an explanation", step)
        assertFalse(step!!.recovered)
        assertTrue(step.fallbackContent.orEmpty(), step.fallbackContent.orEmpty().contains("no answer"))
    }

    @Test
    fun `a stall inside the ceiling still recovers`() {
        val budget = ModelActionProgressBudget(30_000).apply { chargePlanning(1_000) }

        val step = PipelineRecovery.stall(AgentRecoveryGovernor(), "", null, toolsAvailable = true, budget = budget)

        assertNotNull(step)
        assertTrue("there is room left, so the stall is recoverable", step!!.recovered)
    }

    @Test
    fun `a spent ceiling refuses the unresolved-failure governor`() {
        val step = PipelineRecovery.step(
            AgentRecoveryGovernor(), AgentRecoveryGovernor.Kind.UNRESOLVED_FAILURE,
            "HTTP 503", "text", budget = spentBudget()
        )

        assertFalse("no strategy is spent past the ceiling", step.recovered)
        assertTrue(step.messages.isEmpty())
    }

    @Test
    fun `a transient failure is refused before any strategy is spent`() {
        val step = PipelineRecovery.step(
            AgentRecoveryGovernor(), AgentRecoveryGovernor.Kind.UNRESOLVED_FAILURE,
            "HTTP 503", "text", budget = ModelActionProgressBudget(30_000), transientFailure = true
        )

        assertFalse("a known end needs no strategy", step.recovered)
    }
}
