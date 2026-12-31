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
    fun `a reason to plan that is not the list still counts`() {
        val identity = RunIdentity(acceptance = parts, acceptanceIsPlan = true)
        // An ordered workflow in the objective is its own reason to plan, whatever the list says.
        assertTrue(FinishRuntime.defersPlan("first open the settings then turn off wifi then take a screenshot", identity))
    }
}
