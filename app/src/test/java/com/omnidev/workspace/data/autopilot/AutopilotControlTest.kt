package com.omnidev.workspace.data.autopilot

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun recordRunStateUpdatesOnlyMatchingTokenAndPreservesRunTime() {
        var record = ""
        val store = AutopilotControlStore(
            readRecord = { record },
            writeRecord = { record = it },
        )

        store.recordRun("a", "RUNNING", 111L)
        store.recordRunState("a", "COMPLETED")

        val updated = store.state.value
        assertEquals("COMPLETED", updated.lastRunState)
        assertEquals(111L, updated.lastRunAtMs)

        store.recordRunState("b", "FAILED")
        assertEquals(updated, store.state.value)
    }

    @Test
    fun recordRunStateRoundTripsThroughFreshStore() {
        var record = ""
        val store = AutopilotControlStore(
            readRecord = { record },
            writeRecord = { record = it },
        )

        store.recordRun("a", "RUNNING", 111L)
        store.recordRunState("a", "COMPLETED")

        val reopened = AutopilotControlStore(
            readRecord = { record },
            writeRecord = { record = it },
        ).state.value

        assertEquals("a", reopened.lastRunToken)
        assertEquals("COMPLETED", reopened.lastRunState)
        assertEquals(111L, reopened.lastRunAtMs)
    }
}
