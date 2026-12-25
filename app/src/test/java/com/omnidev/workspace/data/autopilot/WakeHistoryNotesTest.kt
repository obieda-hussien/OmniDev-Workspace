package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a wake noted while it ran has to survive the ending. The money line is the only place the owner
 * learns what a wake charged, and it used to be written into the same field the ending replaced.
 */
class WakeHistoryNotesTest {
    private var snapshot: String? = null
    private val store = AutopilotRunHistoryStore({ snapshot }, { snapshot = it })

    private fun entry(token: String = "run-1") = WakeHistoryEntry(
        token = token,
        startedAtMs = 1_000L,
        packageName = "com.whatsapp",
        conversationLabel = "Sara",
        lateByMs = 0L,
        outcome = AutopilotRunHistoryStore.RUNNING,
        detail = "",
    )

    private fun moneyLine() = WakeMoneyPolicy.describe(
        toolName = "headless_browser",
        arguments = mapOf("action" to "checkout", "amount" to "149.00 EGP"),
        isError = false,
        classification = null,
    )!!

    @Test
    fun theMoneyLineSurvivesTheEnding() {
        store.start(entry())
        store.note("run-1", moneyLine())
        store.finish("run-1", "COMPLETED", "Answered the question about the order.")

        val saved = store.read().single()
        assertEquals("COMPLETED", saved.outcome)
        assertEquals(moneyLine(), saved.notes)
        assertEquals("Answered the question about the order.", saved.detail)
    }

    @Test
    fun theMoneyLineSaysTheAmountAndWhetherItWasConfirmed() {
        store.start(entry())
        store.note("run-1", moneyLine())
        store.note("run-1", WakeMoneyPolicy.describe(
            toolName = "headless_browser",
            arguments = mapOf("action" to "checkout", "amount" to "149.00 EGP"),
            isError = true,
            classification = "declined",
        )!!)
        store.finish("run-1", "COMPLETED", "Tried the order twice.")

        val notes = store.read().single().notes
        assertTrue(notes, notes.contains("Spent: 149.00 EGP (checkout via headless_browser)"))
        assertTrue(notes, notes.contains("Spent: not confirmed (declined) - checkout via headless_browser"))
    }

    @Test
    fun theScopeGateLineSurvivesTheEndingToo() {
        store.start(entry())
        store.note("run-1", moneyLine())
        store.note("run-1", "Not allowed: deleting a file is outside this task's scope.")
        store.finish("run-1", "COMPLETED", "Answered the question about the order.")

        val saved = store.read().single()
        assertTrue(saved.notes, saved.notes.contains("Spent: 149.00 EGP"))
        assertTrue(saved.notes, saved.notes.contains("Not allowed: deleting a file is outside this task's scope."))
    }

    @Test
    fun aRefusedReplyLeadsTheEndingWithoutDroppingTheMoneyLine() {
        store.start(entry())
        store.note("run-1", moneyLine())
        store.finish("run-1", "COMPLETED", "Answered the question about the order.")
        store.finish(
            "run-1", "COMPLETED",
            AutopilotReplyReport.detail(AutopilotReplySender.Outcome.NoLiveNotification, "Answered the question about the order."),
        )

        val saved = store.read().single()
        assertEquals(moneyLine(), saved.notes)
        assertTrue(saved.detail, saved.detail.startsWith("Refused reply: no single live notification"))
    }

    /**
     * A run that spends twice must not lose the second charge to the first note it wrote. When the budget
     * fills, every charge stays and the newest other notes take what is left.
     */
    @Test
    fun aSecondChargeIsNeverWhatTheBudgetDrops() {
        store.start(entry())
        store.note("run-1", moneyLine())
        store.note("run-1", "Not allowed: deleting a file is outside this task's scope.")
        store.note("run-1", WakeMoneyPolicy.describe(
            toolName = "headless_browser",
            arguments = mapOf("action" to "checkout", "amount" to "75.00 EGP"),
            isError = false,
            classification = null,
        )!!)
        store.note("run-1", "Another note that would fill the budget if it were kept.")
        store.finish("run-1", "COMPLETED", "Answered the question about the order.")

        val notes = store.read().single().notes
        assertTrue(notes, notes.contains("Spent: 149.00 EGP"))
        assertTrue(notes, notes.contains("Spent: 75.00 EGP"))
        assertTrue(notes.length.toString(), notes.length <= AutopilotRunHistoryStore.MAX_NOTES_CHARS)
    }

    @Test
    fun aBareAmountSaysItsUnitsAreNotStated() {
        store.start(entry())
        store.note("run-1", WakeMoneyPolicy.describe(
            toolName = "headless_browser",
            arguments = mapOf("action" to "checkout", "amount" to "149"),
            isError = false,
            classification = null,
        )!!)
        store.finish("run-1", "COMPLETED", "Answered.")

        val notes = store.read().single().notes
        assertTrue(notes, notes.endsWith("(units not stated)"))
        assertTrue(notes, notes.startsWith("Spent: 149 (checkout via headless_browser)"))
    }

    @Test
    fun whatTheRunNotedIsBoundedOnItsOwn() {
        store.start(entry())
        repeat(6) { store.note("run-1", moneyLine()) }
        store.finish("run-1", "COMPLETED", "Answered the question about the order.")

        val saved = store.read().single()
        assertTrue(saved.notes.length.toString(), saved.notes.length <= AutopilotRunHistoryStore.MAX_NOTES_CHARS)
        assertTrue(saved.notes, saved.notes.startsWith("Spent: 149.00 EGP"))
    }

    @Test
    fun anOlderEntryWithoutNotesStillReads() {
        snapshot = """{"wakes":[{"token":"run-old","startedAt":1000,"package":"com.whatsapp",""" +
            """"outcome":"COMPLETED","detail":"An older entry."}]}"""

        val saved = store.read().single()
        assertEquals("An older entry.", saved.detail)
        assertEquals("", saved.notes)
    }
}
