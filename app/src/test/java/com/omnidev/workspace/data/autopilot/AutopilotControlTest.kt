package com.omnidev.workspace.data.autopilot

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutopilotControlTest {
    @get:Rule val files = TemporaryFolder()

    private val record get() = File(files.root, "control.json")

    private fun openStore() = AutopilotControlStore(
        readRecord = { record.readText() },
        writeRecord = { record.writeText(it) },
    )

    @Test
    fun freshStoreIsDisabledAndUnarmed() {
        assertEquals(AutopilotControlState(), openStore().state.value)
    }

    @Test
    fun enablingAndDisablingRoundTripThroughTheSameFile() {
        val store = openStore()
        store.setEnabled(true)
        assertTrue(store.state.value.enabled)
        assertTrue(openStore().state.value.enabled)

        store.setEnabled(false)
        assertFalse(store.state.value.enabled)
        assertFalse(openStore().state.value.enabled)
    }

    @Test
    fun theUnreadableTaskNoticeIsRememberedAndClearedByArming() {
        val store = openStore()
        store.arm("Watch the reports folder and stay quiet", "user", null)
        assertNull(store.state.value.unreadableNoticeFor)

        // The owner is told once, so the same task does not notify him again on the next wake.
        store.recordUnreadableNotice("Watch the reports folder and stay quiet")
        assertEquals(
            "Watch the reports folder and stay quiet",
            openStore().state.value.unreadableNoticeFor,
        )

        // A re-armed task is judged afresh.
        store.arm("Delete the old build files", "user", null)
        assertNull(openStore().state.value.unreadableNoticeFor)
    }

    @Test
    fun armRejectsBlankPromptsAndUnknownActors() {
        val store = openStore()
        assertThrows(IllegalArgumentException::class.java) { store.arm(" \t\n", "user", null) }
        assertThrows(IllegalArgumentException::class.java) { store.arm("Summarize updates", "other", null) }
        assertEquals(AutopilotControlState(), store.state.value)
        assertFalse(record.exists())
    }

    @Test
    fun armedTaskAndLastRunSurviveReopeningTheStore() {
        val store = openStore()
        store.setEnabled(true)
        store.arm("Summarize updates", "agent", "Use bullet points")
        store.recordRun("run-1", "FAILED", 123L)

        val saved = openStore().state.value
        assertTrue(saved.armedAtMs > 0)
        assertEquals(
            AutopilotControlState(true, "Summarize updates", "agent", saved.armedAtMs,
                "run-1", "FAILED", 123L, "Use bullet points"),
            saved,
        )

        store.disarm()
        assertEquals(
            AutopilotControlState(enabled = true, lastRunToken = "run-1", lastRunState = "FAILED", lastRunAtMs = 123L),
            openStore().state.value,
        )
    }

    @Test
    fun onlyAgentArmedCompletedRunsShouldDisarm() {
        val agent = AutopilotControlState(armedTaskPrompt = "Summarize updates", armedBy = "agent")
        val user = agent.copy(armedBy = "user")

        assertTrue(shouldDisarmOnRunEnd(agent, "COMPLETED"))
        assertFalse(shouldDisarmOnRunEnd(user, "COMPLETED"))
        assertFalse(shouldDisarmOnRunEnd(agent, "FAILED"))
        assertFalse(shouldDisarmOnRunEnd(agent, "RUNNING"))
        assertFalse(shouldDisarmOnRunEnd(AutopilotControlState(), "COMPLETED"))
    }

    @Test
    fun recordRunStateUpdatesOnlyTheMatchingTokenAndKeepsTheRunTime() {
        val store = openStore()
        store.recordRun("run-1", "RUNNING", 111L)
        store.recordRunState("run-1", "COMPLETED")

        assertEquals("COMPLETED", store.state.value.lastRunState)
        assertEquals(111L, store.state.value.lastRunAtMs)

        // A late write from an older run must not overwrite the run the record now holds.
        store.recordRunState("run-2", "FAILED")
        assertEquals("run-1", store.state.value.lastRunToken)
        assertEquals("COMPLETED", store.state.value.lastRunState)
        assertEquals(111L, store.state.value.lastRunAtMs)
    }

    @Test
    fun terminalStateSurvivesReopeningTheStore() {
        val store = openStore()
        store.recordRun("run-1", "RUNNING", 111L)
        store.recordRunState("run-1", "FAILED")

        val reopened = openStore().state.value
        assertEquals("run-1", reopened.lastRunToken)
        assertEquals("FAILED", reopened.lastRunState)
        assertEquals(111L, reopened.lastRunAtMs)
    }
}
