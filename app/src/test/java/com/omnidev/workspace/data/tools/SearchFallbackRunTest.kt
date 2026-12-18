package com.omnidev.workspace.data.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One substitution per run: the second failing search in the same run keeps its own failure. */
class SearchFallbackRunTest {

    @Test
    fun `the first ask is granted and every later ask is refused`() {
        val run = SearchFallbackRun()

        assertFalse(run.spent)
        assertTrue("the first failure may substitute", run.claim())
        assertTrue(run.spent)
        assertFalse("a second failure must not send another query", run.claim())
        assertFalse(run.claim())
    }

    @Test
    fun `a fresh run starts unspent`() {
        val spent = SearchFallbackRun().apply { claim() }
        val fresh = SearchFallbackRun()

        assertTrue(spent.spent)
        assertFalse(fresh.spent)
        assertTrue(fresh.claim())
    }
}
