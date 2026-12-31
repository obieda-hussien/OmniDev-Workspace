package com.omnidev.workspace.domain.engine.completion

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A list the person wrote is a plan. It must not buy a planning call on top of the work, and it
 * must not stop the run from planning for the reasons that have nothing to do with the list.
 */
class PlanDeferralTest {

    private val parts = listOf("open the settings", "turn off wifi", "take a screenshot")

    @Test
    fun `an enumerated request does not defer its plan to the planner`() {
        val identity = RunIdentity(acceptance = parts, acceptanceIsPlan = true)
        assertFalse(FinishRuntime.defersPlan("open the settings, turn off wifi and take a screenshot", identity))
    }

    @Test
    fun `acceptance from elsewhere still asks for a plan`() {
        val identity = RunIdentity(acceptance = parts)
        assertTrue(FinishRuntime.defersPlan("do the thing", identity))
    }

    @Test
    fun `a resumed run never defers its plan`() {
        // A resume restores the plan it already had; nothing here decides a new one.
        val identity = RunIdentity(acceptance = parts, resume = emptyList())
        assertFalse(FinishRuntime.defersPlan("do the thing", identity))
    }
}
