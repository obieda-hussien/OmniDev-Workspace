package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.background.BackgroundChatRun
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A watch that fails every time must stop itself and say what failed, instead of failing quietly
 * forever behind a per-run retry cap.
 */
class AutopilotFailureTest {
    @get:Rule val files = TemporaryFolder()

    private val record get() = File(files.root, "control.json")

    private fun openStore() = AutopilotControlStore(
        readRecord = { record.readText() },
        writeRecord = { record.writeText(it) },
    )

    @Test
    fun theLimitIsReachedOnlyAfterThatManyFailures() {
        assertFalse(AutopilotFailurePolicy.shouldStop(0))
        assertFalse(AutopilotFailurePolicy.shouldStop(AutopilotFailurePolicy.FAILURE_LIMIT - 1))
        assertTrue(AutopilotFailurePolicy.shouldStop(AutopilotFailurePolicy.FAILURE_LIMIT))
        assertTrue(AutopilotFailurePolicy.shouldStop(AutopilotFailurePolicy.FAILURE_LIMIT + 3))
    }

    @Test
    fun theStopMessageNamesTheLastFailure() {
        val message = AutopilotFailurePolicy.stopMessage(5, "Network is unreachable")
        assertTrue(message.contains("5"))
        assertTrue(message.contains("Network is unreachable"))
        assertTrue(AutopilotFailurePolicy.stopMessage(5, null).contains("5"))
        assertFalse(AutopilotFailurePolicy.stopMessage(5, "  ").contains("Last failure"))
    }

    @Test
    fun failuresAccumulateAcrossWakesAndSurviveReopening() {
        val store = openStore()
        repeat(3) { store.recordOutcome(BackgroundChatRun.STATE_FAILED, "timeout") }

        val saved = openStore().state.value
        assertEquals(3, saved.consecutiveFailures)
        assertEquals("timeout", saved.lastFailure)
    }

    @Test
    fun aFinishedWakeClearsTheCount() {
        val store = openStore()
        repeat(4) { store.recordOutcome(BackgroundChatRun.STATE_FAILED, "timeout") }
        store.recordOutcome(BackgroundChatRun.STATE_COMPLETED, null)

        val saved = openStore().state.value
        assertEquals(0, saved.consecutiveFailures)
        assertNull(saved.lastFailure)
    }

    @Test
    fun theNewestFailureReasonIsTheOneKept() {
        val store = openStore()
        store.recordOutcome(BackgroundChatRun.STATE_FAILED, "first")
        store.recordOutcome(BackgroundChatRun.STATE_FAILED, "second")

        assertEquals("second", openStore().state.value.lastFailure)
    }

    @Test
    fun aCancelledWakeNeitherCountsNorClears() {
        val store = openStore()
        store.recordOutcome(BackgroundChatRun.STATE_FAILED, "boom")
        store.recordOutcome(BackgroundChatRun.STATE_CANCELLED, null)

        assertEquals(1, openStore().state.value.consecutiveFailures)
    }

    @Test
    fun aControlCharacterLadenReasonIsCleanedAndCapped() {
        val store = openStore()
        store.recordOutcome(BackgroundChatRun.STATE_FAILED, "bad\u0000reason " + "x".repeat(500))

        val reason = openStore().state.value.lastFailure.orEmpty()
        assertFalse(reason.contains('\u0000'))
        assertTrue(reason.length <= 200)
    }
}
