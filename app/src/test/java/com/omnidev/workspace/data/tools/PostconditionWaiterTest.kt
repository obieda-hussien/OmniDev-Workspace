package com.omnidev.workspace.data.tools

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wait is observation, not retry, and its deadline is a real bound.
 *
 * The clock and the screen are injected, so these cases prove the 700 ms sleep is gone and that a slow
 * screen is still given the full window before the action is called unsuccessful.
 */
class PostconditionWaiterTest {

    private val goal = ActionPostcondition.Appears("Wi-Fi")

    private fun screen(text: String) = UiSnapshot("com.android.settings", listOf(UiNode("N1", text, "")))

    @Test fun `a goal that appears on a later poll is reported as held with the time it took`() = runTest {
        var clock = 0L
        val screens = ArrayDeque(listOf(screen("Network & internet"), screen("Network & internet"), screen("Wi-Fi")))
        val outcome = PostconditionWaiter.await(
            postcondition = goal,
            timeoutMs = 2_000,
            pollMs = 250,
            snapshot = { screens.removeFirstOrNull() ?: screen("Wi-Fi") },
            now = { clock },
            sleep = { clock += it }
        )

        assertTrue(outcome.held)
        assertEquals(500L, outcome.elapsedMs)
        assertEquals(3, outcome.polls)
    }

    @Test fun `a goal that never appears fails at the deadline, not before`() = runTest {
        var clock = 0L
        val outcome = PostconditionWaiter.await(
            postcondition = goal,
            timeoutMs = 2_000,
            pollMs = 250,
            snapshot = { screen("Network & internet") },
            now = { clock },
            sleep = { clock += it }
        )

        assertFalse(outcome.held)
        assertEquals(2_000L, outcome.elapsedMs)
        assertEquals(9, outcome.polls)
        val failed = outcome.verdict as PostconditionVerdict.Failed
        assertEquals("'Wi-Fi' on screen", failed.expected)
    }

    @Test fun `an unreadable screen is a failure, never a success or a crash`() = runTest {
        var clock = 0L
        val outcome = PostconditionWaiter.await(
            postcondition = goal,
            timeoutMs = 500,
            pollMs = 250,
            snapshot = { throw IllegalStateException("tree is gone") },
            now = { clock },
            sleep = { clock += it }
        )

        assertFalse(outcome.held)
        val failed = outcome.verdict as PostconditionVerdict.Failed
        assertTrue(failed.observed.contains("could not be read"))
    }
}
