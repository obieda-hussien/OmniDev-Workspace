package com.omnidev.workspace.domain.engine

import org.junit.Assert.*
import org.junit.Test

/** Replays the Agent worker's classified failure into Team's real retry classifier. */
class TeamOfflineRecoveryReplayTest {
    @Test fun `exact agent no-progress outcome allows at most one eligible team retry`() {
        val budget = ModelActionProgressBudget()
        val stalled = OfflineRecoveryFixture.stalled()
        val strategies = List(4) {
            budget.onModelResponse(12_000, stalled.toolCalls, stalled.content, toolsAvailable = true)
            budget.nextStrategy()
        }
        assertEquals(ModelActionProgressBudget.Strategy.EXHAUSTED, strategies.last())
        val failure = budget.failureMessage(OfflineRecoveryFixture.GOAL)
        assertTrue(WorkerRecoveryPlanner.shouldRetry(failure, false, false, 1))
        assertFalse(WorkerRecoveryPlanner.shouldRetry(failure, false, false, 2))
        assertFalse(WorkerRecoveryPlanner.shouldRetry(failure, true, false, 1))
        assertFalse(WorkerRecoveryPlanner.shouldRetry(failure, false, true, 1))
    }
}
