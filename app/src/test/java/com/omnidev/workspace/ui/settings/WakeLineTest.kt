package com.omnidev.workspace.ui.settings

import com.omnidev.workspace.data.autopilot.AutopilotRunHistoryStore
import com.omnidev.workspace.data.autopilot.WakeHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The line the owner actually reads for one wake, as a string. */
class WakeLineTest {
    private fun entry(
        outcome: String = "COMPLETED",
        notes: String = "",
        detail: String = "",
        lateByMs: Long = 0L,
    ) = WakeHistoryEntry(
        token = "run-1",
        startedAtMs = 1_000L,
        packageName = "com.whatsapp",
        conversationLabel = "Sara",
        lateByMs = lateByMs,
        outcome = outcome,
        detail = detail,
        notes = notes,
    )

    @Test
    fun whatTheRunSpentComesBeforeHowItEnded() {
        val line = wakeLine(
            entry(
                notes = "Spent: 149.00 EGP (checkout via headless_browser)",
                detail = "Answered the question about the order.",
            )
        )

        assertEquals(
            "Finished • Spent: 149.00 EGP (checkout via headless_browser) • Answered the question about the order.",
            line,
        )
    }

    @Test
    fun aRefusedReplyIsStillOnTheLineAfterTheMoney() {
        val line = wakeLine(
            entry(
                notes = "Spent: 149.00 EGP (checkout via headless_browser)",
                detail = "Refused reply: no single live notification for the watched conversation. • Answered the question.",
            )
        )

        assertTrue(line, line.startsWith("Finished • Spent: 149.00 EGP"))
        assertTrue(line, line.contains("Refused reply: no single live notification"))
    }

    @Test
    fun aRunWithNothingNotedReadsAsBefore() {
        assertEquals("Finished • Answered the question.", wakeLine(entry(detail = "Answered the question.")))
        assertEquals("Running", wakeLine(entry(outcome = AutopilotRunHistoryStore.RUNNING)))
        assertEquals("Finished • late by 3 min", wakeLine(entry(lateByMs = 180_000L)))
    }
}
