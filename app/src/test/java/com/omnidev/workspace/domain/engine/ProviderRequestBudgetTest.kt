package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The allowance is refused before a request and spent only once an answer came back.
 *
 * A request that never reached the provider produced nothing; charging it is how a run ends up
 * telling a person it used eight requests when the model answered none of them.
 */
class ProviderRequestBudgetTest {

    @Test
    fun aRequestIsChargedOnlyWhenItCameBack() {
        val budget = ProviderRequestBudget(2)
        budget.checkOrRefuse()
        assertEquals(0, budget.used())
        budget.record()
        assertEquals(1, budget.used())
    }

    @Test
    fun theNextRequestIsRefusedOnceTheAllowanceIsSpent() {
        val budget = ProviderRequestBudget(1)
        budget.checkOrRefuse()
        budget.record()
        assertTrue(budget.spent())
        val refused = runCatching { budget.checkOrRefuse() }.exceptionOrNull()
        assertTrue(refused is ProviderRequestCeilingReached)
        assertEquals(1, (refused as ProviderRequestCeilingReached).ceiling)
    }

    @Test
    fun aRefusedRequestIsNotCounted() {
        val budget = ProviderRequestBudget(1)
        budget.checkOrRefuse()
        budget.record()
        runCatching { budget.checkOrRefuse() }
        assertEquals(1, budget.used())
    }

    @Test
    fun noCeilingNeverRefusesAndStillCounts() {
        val budget = ProviderRequestBudget(null)
        repeat(20) {
            budget.checkOrRefuse()
            budget.record()
        }
        assertFalse(budget.spent())
        assertEquals(20, budget.used())
    }

    @Test
    fun resetStartsTheAllowanceAgain() {
        val budget = ProviderRequestBudget(1)
        budget.checkOrRefuse()
        budget.record()
        assertTrue(budget.spent())
        budget.reset()
        assertFalse(budget.spent())
        assertEquals(0, budget.used())
        budget.checkOrRefuse()
    }
}
