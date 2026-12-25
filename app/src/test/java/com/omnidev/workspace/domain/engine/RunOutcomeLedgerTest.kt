package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * One outcome per run, resolved at the boundary.
 *
 * The failure this pins: the session status used to be written by whoever ran last. A run that had
 * completed could be recorded as stopped when a cleanup or error path wrote its own label afterwards,
 * so the conversation showed the wrong ending for work that had actually finished.
 */
class RunOutcomeLedgerTest {
    @Test fun theFirstOutcomeForARunStandsAndALaterWriterCannotFlipIt() {
        val ledger = RunOutcomeLedger()
        assertEquals(RunOutcome.Kind.COMPLETED, ledger.resolve(1L, RunOutcome.completed()).kind)
        // A cleanup or error path that runs after the final answer writes the label that stands.
        assertEquals(RunOutcome.Kind.COMPLETED, ledger.resolve(1L, RunOutcome.interrupted("cleanup failed")).kind)
        assertEquals(RunOutcome.Kind.COMPLETED, ledger.standing(1L)!!.kind)
    }

    @Test fun aNewRunInTheSameConversationResolvesItsOwnOutcome() {
        val ledger = RunOutcomeLedger()
        ledger.resolve(1L, RunOutcome.completed())
        assertEquals(RunOutcome.Kind.INTERRUPTED, ledger.resolve(2L, RunOutcome.interrupted()).kind)
        assertEquals(RunOutcome.Kind.COMPLETED, ledger.standing(1L)!!.kind)
    }

    @Test fun aKnownCauseIsAFailureAndAnUnknownOneIsAnInterruption() {
        val terminal = TerminalOutcome(TerminalOutcome.Kind.TOOL_FAILURE, "I couldn't read the file.", subject = "read file")
        assertEquals(RunOutcome.Kind.FAILED, RunOutcome.of(terminal).kind)
        assertEquals(RunEnding.FAILED, RunOutcome.of(terminal).label)
        assertEquals(RunOutcome.Kind.INTERRUPTED, RunOutcome.of(null).kind)
        assertEquals(RunEnding.INTERRUPTED, RunOutcome.of(null).label)
    }

    @Test fun theStoredLabelsAreTheOnesTheAppAlreadyWrote() {
        assertEquals(RunEnding.COMPLETED, RunOutcome.completed().label)
        assertEquals(RunEnding.FAILED, RunOutcome(RunOutcome.Kind.FAILED).label)
        assertEquals(RunEnding.INTERRUPTED, RunOutcome.interrupted().label)
        assertEquals(RunEnding.STOPPED_BY_USER, RunOutcome.stoppedByUser().label)
    }

    @Test fun aStoppedRunIsNotRecordedAsAFailure() {
        val ledger = RunOutcomeLedger()
        ledger.resolve(7L, RunOutcome.stoppedByUser())
        assertEquals(RunEnding.STOPPED_BY_USER, ledger.resolve(7L, RunOutcome.of(null)).label)
    }

    @Test fun oldRunsAreDroppedAndAnUnknownRunHasNoOutcome() {
        val ledger = RunOutcomeLedger(keep = 2)
        ledger.resolve(1L, RunOutcome.completed())
        ledger.resolve(2L, RunOutcome.completed())
        ledger.resolve(3L, RunOutcome.completed())
        assertNull(ledger.standing(1L))
        assertEquals(RunOutcome.Kind.COMPLETED, ledger.standing(3L)!!.kind)
    }
}
