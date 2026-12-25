package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutopilotReplyReportTest {
    private val runLine = "Checked the group and answered the question about the invoice."

    @Test
    fun aSentReplyReadsAsANormalFinish() {
        val detail = AutopilotReplyReport.detail(AutopilotReplySender.Outcome.Sent, runLine)

        assertTrue(detail, detail.startsWith(runLine))
        assertTrue(detail, detail.endsWith("Sent reply: current armed task allowed this exact conversation and outgoing text."))
        assertTrue(AutopilotReplyReport.mapped(AutopilotReplySender.Outcome.Sent))
    }

    @Test
    fun everyRefusalLeadsWithItsReason() {
        val refusals = mapOf(
            AutopilotReplySender.Outcome.NotAllowed to
                "Refused reply: the current armed task does not authorize this exact reply.",
            AutopilotReplySender.Outcome.NoLiveNotification to
                "Refused reply: no single live notification for the watched conversation.",
            AutopilotReplySender.Outcome.NoReplyAction to
                "Refused reply: no single supported reply action on the live notification.",
        )
        for ((outcome, reason) in refusals) {
            val detail = AutopilotReplyReport.detail(outcome, runLine)
            assertEquals(outcome.toString(), reason, AutopilotReplyReport.reason(outcome))
            assertTrue(detail, detail.startsWith(reason))
            assertTrue(detail, detail.endsWith(runLine))
            assertTrue(outcome.toString(), AutopilotReplyReport.mapped(outcome))
        }
    }

    /** A refused reply is still a mapping; the ending it produces is what must stop reading as a success. */
    @Test
    fun noReplyAttemptIsNotAMapping() {
        assertFalse(AutopilotReplyReport.mapped(null))
    }

    /**
     * Why the verdict goes first: the store keeps 180 characters, and a long run line used to push the
     * refusal out of the only line the owner reads.
     */
    @Test
    fun aRefusalSurvivesTheHistoryCapOnALongRunLine() {
        val store = store()
        store.start(entry("run-1"))
        store.finish("run-1", "COMPLETED", AutopilotReplyReport.detail(AutopilotReplySender.Outcome.NoLiveNotification, "x".repeat(400)))

        val saved = store.read().single()
        assertEquals("COMPLETED", saved.outcome)
        assertTrue(saved.detail, saved.detail.startsWith("Refused reply: no single live notification"))
        assertTrue(saved.detail.length.toString(), saved.detail.length <= 180)
    }

    @Test
    fun aSentReplyKeepsTheRunLineFirst() {
        val store = store()
        store.start(entry("run-2"))
        store.finish("run-2", "COMPLETED", AutopilotReplyReport.detail(AutopilotReplySender.Outcome.Sent, runLine))

        val saved = store.read().single()
        assertTrue(saved.detail, saved.detail.startsWith(runLine))
    }

    private fun store(): AutopilotRunHistoryStore {
        var snapshot: String? = null
        return AutopilotRunHistoryStore({ snapshot }, { snapshot = it })
    }

    private fun entry(token: String) = WakeHistoryEntry(
        token = token,
        startedAtMs = 1_000L,
        packageName = "com.whatsapp",
        conversationLabel = null,
        lateByMs = 0L,
        outcome = AutopilotRunHistoryStore.RUNNING,
        detail = "",
    )
}
