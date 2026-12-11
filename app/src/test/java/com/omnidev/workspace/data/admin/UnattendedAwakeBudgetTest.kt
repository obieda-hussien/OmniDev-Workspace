package com.omnidev.workspace.data.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnattendedAwakeBudgetTest {

    @Test fun theBudgetIsTenMinutes() {
        val budget = UnattendedAwakeBudget()
        budget.start(nowMs = 0L)
        assertEquals(600_000L, budget.remainingMs(0L))
        assertEquals(60_000L, budget.remainingMs(540_000L))
        assertTrue("expired at the ceiling", budget.isExpired(600_000L))
        assertFalse(budget.isExpired(599_999L))
    }

    @Test fun aLongerRequestIsClampedToTheCeiling() {
        val budget = UnattendedAwakeBudget()
        budget.start(nowMs = 0L, requestedMs = 60 * 60 * 1000L)
        assertEquals(UnattendedAwakeBudget.MAX_AWAKE_MS, budget.remainingMs(0L))
    }

    @Test fun releasingGivesTheDisplayBackEarly() {
        val budget = UnattendedAwakeBudget()
        budget.start(nowMs = 0L)
        budget.release()
        assertTrue(budget.isExpired(0L))
    }

    @Test fun theBudgetIsSpentOncePerRun() {
        val budget = UnattendedAwakeBudget()
        budget.start(nowMs = 0L, requestedMs = 60_000L)
        budget.start(nowMs = 0L)
        assertEquals("a second start must not extend the lease", 60_000L, budget.remainingMs(0L))
    }
}
