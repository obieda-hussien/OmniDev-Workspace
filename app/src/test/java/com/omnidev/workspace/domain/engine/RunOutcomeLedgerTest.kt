package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * One outcome per run, resolved at the boundary.
 *
 * The failure this pins: the session status used to be written by whoever ran last, so a run that had
 * completed could be recorded as stopped by a cleanup path that ran afterwards. The boundary also has to
 * be careful in the other direction - with a bare first-wins, an honestly failed run could read as
 * "stopped by guard/timeout" whenever the final answer happened to be emitted before the error event.
 */
class RunOutcomeLedgerTest {
    @Test fun aGenericInterruptionCannotReplaceTheEndingARunAlreadyResolved() {
        val ledger = RunOutcomeLedger()
        assertEquals(RunOutcome.Kind.COMPLETED, ledger.resolve(1L, RunOutcome.completed())!!.kind)
        assertEquals(RunOutcome.Kind.COMPLETED, ledger.resolve(1L, RunOutcome.interrupted("cleanup failed"))!!.kind)
        assertEquals(RunOutcome.Kind.COMPLETED, ledger.standing(1L)!!.kind)
    }

    @Test fun theChatFallbackCannotTurnAnUnverifiedRunIntoACompletedOne() {
        val ledger = RunOutcomeLedger()
        // The gate refused to verify the completion, so the final answer writes the interruption...
        assertEquals(RunEnding.INTERRUPTED, ledger.resolve(5L, RunOutcome.interrupted("unverified completion"))!!.label)
        // ...and the chat path's fallback, which exists for runs that never emitted a final answer,
        // must not overwrite it. This is the false ending 617-622 removed.
        assertEquals(RunEnding.INTERRUPTED, ledger.resolve(5L, RunOutcome.assumedCompleted())!!.label)
        assertEquals(RunEnding.INTERRUPTED, ledger.standing(5L)!!.label)
    }

    @Test fun aRealErrorStillTurnsAnAssumedCompletionIntoAFailure() {
        val ledger = RunOutcomeLedger()
        ledger.resolve(6L, RunOutcome.assumedCompleted())
        assertEquals(RunEnding.FAILED, ledger.resolve(6L, RunOutcome(RunOutcome.Kind.FAILED, "tool_failure"))!!.label)
    }

    @Test fun aVerifiedCompletionSurvivesAFailureThatArrivesAfterIt() {
        val ledger = RunOutcomeLedger()
        ledger.resolve(8L, RunOutcome.completed())
        assertEquals(RunEnding.COMPLETED, ledger.resolve(8L, RunOutcome(RunOutcome.Kind.FAILED, "cleanup"))!!.label)
    }

    @Test fun aMoreSpecificEndingReplacesAGenericOneWhateverTheEventOrder() {
        val ledger = RunOutcomeLedger()
        ledger.resolve(4L, RunOutcome.interrupted("unverified completion"))
        // The error event carries the runtime's own cause and arrives after the final answer.
        val standing = ledger.resolve(4L, RunOutcome(RunOutcome.Kind.FAILED, "tool_failure"))!!
        assertEquals(RunEnding.FAILED, standing.label)
    }

    @Test fun thePersonsOwnStopOutranksEverythingElse() {
        val ledger = RunOutcomeLedger()
        ledger.resolve(7L, RunOutcome.interrupted())
        ledger.resolve(7L, RunOutcome(RunOutcome.Kind.FAILED, "tool_failure"))
        assertEquals(RunEnding.STOPPED_BY_USER, ledger.resolve(7L, RunOutcome.stoppedByUser())!!.label)
        assertEquals(RunEnding.STOPPED_BY_USER, ledger.resolve(7L, RunOutcome.interrupted())!!.label)
    }

    @Test fun aNewRunInTheSameConversationResolvesItsOwnOutcome() {
        val ledger = RunOutcomeLedger()
        ledger.resolve(1L, RunOutcome.completed())
        assertEquals(RunOutcome.Kind.INTERRUPTED, ledger.resolve(2L, RunOutcome.interrupted())!!.kind)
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

    @Test fun aLateWriteForAnEvictedRunIsDroppedInsteadOfStored() {
        val ledger = RunOutcomeLedger(keep = 2)
        ledger.resolve(1L, RunOutcome.completed())
        ledger.resolve(2L, RunOutcome.completed())
        ledger.resolve(3L, RunOutcome.completed())
        assertNull(ledger.standing(1L))
        // Not "resolved fresh": an old run must not resurrect a label through the window.
        assertNull(ledger.resolve(1L, RunOutcome.interrupted()))
        assertEquals(RunOutcome.Kind.COMPLETED, ledger.standing(3L)!!.kind)
    }
}
