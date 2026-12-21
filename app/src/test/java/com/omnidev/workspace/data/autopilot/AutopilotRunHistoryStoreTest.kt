package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The short list of wakes the owner reads in settings: what woke it, what it did, how it ended.
 */
class AutopilotRunHistoryStoreTest {
    private var snapshot: String? = null

    private fun store() = AutopilotRunHistoryStore({ snapshot }, { snapshot = it })

    private fun entry(token: String, at: Long = 1_000L, late: Long = 0L) = WakeHistoryEntry(
        token = token,
        startedAtMs = at,
        packageName = "com.whatsapp",
        conversationLabel = "Riley",
        lateByMs = late,
        outcome = AutopilotRunHistoryStore.RUNNING,
        detail = "",
    )

    @Test
    fun aWakeIsRecordedWhenItStarts() {
        store().start(entry("run-1"))

        val saved = store().read().single()
        assertEquals("run-1", saved.token)
        assertEquals("Riley", saved.conversationLabel)
        assertEquals(AutopilotRunHistoryStore.RUNNING, saved.outcome)
        assertTrue(saved.detail.isEmpty())
    }

    @Test
    fun theNewestWakeIsFirst() {
        store().start(entry("run-1"))
        store().start(entry("run-2"))

        assertEquals(listOf("run-2", "run-1"), store().read().map { it.token })
    }

    @Test
    fun finishingRecordsOnlyTheOutcomeAndTheFirstLine() {
        store().start(entry("run-1"))
        store().finish("run-1", "COMPLETED", "Wrote notes.txt\nand then something else")

        val saved = store().read().single()
        assertEquals("COMPLETED", saved.outcome)
        assertEquals("Wrote notes.txt", saved.detail)
    }

    @Test
    fun aDetailIsCapped() {
        store().start(entry("run-1"))
        store().finish("run-1", "FAILED", "x".repeat(500))

        assertTrue(store().read().single().detail.length <= 180)
    }

    @Test
    fun finishingAWakeThatIsNotInTheListChangesNothing() {
        store().start(entry("run-1"))
        store().finish("run-missing", "FAILED", "boom")

        assertEquals(AutopilotRunHistoryStore.RUNNING, store().read().single().outcome)
    }

    @Test
    fun theListStaysBoundedAndKeepsTheNewest() {
        repeat(AutopilotRunHistoryStore.MAX_ENTRIES + 4) { index -> store().start(entry("run-$index")) }

        val saved = store().read()
        assertEquals(AutopilotRunHistoryStore.MAX_ENTRIES, saved.size)
        assertEquals("run-${AutopilotRunHistoryStore.MAX_ENTRIES + 3}", saved.first().token)
    }

    @Test
    fun aLateWakeKeepsHowLateItWas() {
        store().start(entry("run-1", late = 7 * 60_000L))

        assertEquals(7 * 60_000L, store().read().single().lateByMs)
    }

    @Test
    fun anUnreadableSnapshotReadsAsEmptyAndStillAcceptsANewWake() {
        snapshot = "{not json"
        assertTrue(store().read().isEmpty())

        store().start(entry("run-1"))

        assertEquals("run-1", store().read().single().token)
    }

    @Test
    fun aTokenThatCouldNotBeAChatTokenIsIgnored() {
        store().start(entry("not a token at all"))

        assertTrue(store().read().isEmpty())
    }

    @Test
    fun aWakeWithoutAConversationLabelIsStillListed() {
        store().start(entry("run-1").copy(conversationLabel = null))

        assertNull(store().read().single().conversationLabel)
    }
}
