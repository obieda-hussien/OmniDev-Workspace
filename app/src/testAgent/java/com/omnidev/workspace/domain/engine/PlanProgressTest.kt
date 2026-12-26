package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule that ends a run whose plan is not moving. It fires on the plan's own state, so a run that
 * is slow but making progress never trips it.
 */
class PlanProgressTest {
    private val step = "Unverified plan step S1"

    @Test fun oneStalledTurnIsNotYetAPattern() {
        val progress = PlanProgress()
        assertFalse(progress.onTurn(step))
    }

    @Test fun theSameOpenStepTwoTurnsRunningStopsTheRun() {
        val progress = PlanProgress()
        assertFalse(progress.onTurn(step))
        assertTrue("the second turn on the same open step is the pattern", progress.onTurn(step))
        assertTrue("and it names the step it stopped on", progress.step() == step)
    }

    @Test fun aToolCallResetsTheCount() {
        val progress = PlanProgress()
        assertFalse(progress.onTurn(step))
        progress.onToolCall()
        assertFalse("a tool ran, so the next turn is judged from zero", progress.onTurn(step))
    }

    @Test fun movingToAnotherStepIsProgress() {
        val progress = PlanProgress()
        assertFalse(progress.onTurn(step))
        assertFalse("a different open step means the plan advanced", progress.onTurn("Unverified plan step S2"))
    }

    @Test fun aRunWithNoPlanIsNeverStalled() {
        val progress = PlanProgress()
        assertFalse(progress.onTurn(null))
        assertFalse(progress.onTurn(null))
        assertFalse("plain chat has no plan to advance", progress.onTurn(null))
    }

    @Test fun aFinishedPlanIsNotAStall() {
        val progress = PlanProgress()
        assertFalse(progress.onTurn(step))
        assertFalse("the step closed, so there is nothing open to be stuck on", progress.onTurn(null))
    }
}
