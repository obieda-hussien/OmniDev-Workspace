package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Team -> Agent proposal is a chat message, so its text is the sentence the person reads, not the
 * router's reason (#559). The router reason talks about planner and worker overhead and stays in the
 * execution request for provenance.
 */
class ModeSuggestionCopyTest {

    private val internalVocabulary = listOf(
        "planner", "worker", "synthesis", "overhead", "atomic", "tasks=", "parallelSafe", "confidence",
    )

    @Test
    fun `both de-escalation branches publish copy that is not the router reason`() {
        val atomic = AdaptiveModeRouter.fromTeamPlan(taskCount = 1, parallelSafeTaskCount = 1)
        val serial = AdaptiveModeRouter.fromTeamPlan(taskCount = 2, parallelSafeTaskCount = 0)
        assertNotNull(atomic)
        assertNotNull(serial)

        val copy = RuntimeCopy.text(RuntimeNotice.ModeSwitch(toTeam = false))
        assertTrue(copy.isNotBlank())
        for (suggestion in listOfNotNull(atomic, serial)) {
            assertTrue(suggestion.reason.isNotBlank())
            assertFalse("the published sentence is not the router reason", suggestion.reason == copy)
        }
        for (word in internalVocabulary) {
            assertFalse("published copy must not say '$word'", copy.lowercase().contains(word))
        }
        assertFalse(copy, RuntimeCopy.looksMachine(copy))
    }

    @Test
    fun `the published copy offers the switch and fits both branches`() {
        val copy = RuntimeCopy.text(RuntimeNotice.ModeSwitch(toTeam = false))
        assertTrue(copy, copy.contains("single agent"))
        assertTrue(copy, copy.contains("Want me to switch"))
        // The same sentence serves the atomic branch and the two-serialized-task branch, so it may
        // not claim the plan is a single task (agy read the diff and caught that).
        assertFalse(copy, copy.contains("one task"))
    }

    @Test
    fun `a proposal that goes the other way asks for a multi-agent run`() {
        val toTeam = RuntimeCopy.text(RuntimeNotice.ModeSwitch(toTeam = true))
        assertTrue(toTeam, toTeam.contains("multi-agent"))
        assertFalse("it must not offer the opposite direction", toTeam.contains("single agent"))
    }

    @Test
    fun `an automatic switch does not ask a question it already answered`() {
        for (toTeam in listOf(false, true)) {
            val automatic = RuntimeCopy.text(RuntimeNotice.ModeSwitch(toTeam = toTeam, automatic = true))
            assertFalse(automatic, automatic.contains("Want me to switch"))
            assertTrue(automatic, automatic.contains("switching to"))
        }
    }
}
