package com.omnidev.workspace.domain.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutopilotInboxTransitionTest {
    private val pending = AutopilotInboxPhase.PENDING
    private val claimed = AutopilotInboxPhase.CLAIMED
    private val dispatching = AutopilotInboxPhase.DISPATCHING
    private val uncertain = AutopilotInboxPhase.UNCERTAIN
    private val cancelled = AutopilotInboxPhase.CANCELLED
    private val finished = AutopilotInboxPhase.COMPLETED

    @Test fun claimAndDispatchRequireTheExactActiveRevision() {
        assertNull(AutopilotInboxTransitions.claim(pending, 1, null))
        assertNull(AutopilotInboxTransitions.claim(pending, 1, 2))
        assertEquals(claimed, AutopilotInboxTransitions.claim(pending, 1, 1))
        assertNull(AutopilotInboxTransitions.claim(claimed, 1, 1))
        assertNull(AutopilotInboxTransitions.beginDispatch(claimed, 1, 2))
        assertNull(AutopilotInboxTransitions.beginDispatch(pending, 1, 1))
        assertEquals(dispatching, AutopilotInboxTransitions.beginDispatch(claimed, 1, 1))
    }

    @Test fun recoveryNeverReplaysAnEnteredDispatch() {
        assertEquals(pending, AutopilotInboxTransitions.recover(claimed, 1, 1))
        assertEquals(cancelled, AutopilotInboxTransitions.recover(claimed, 1, 2))
        assertEquals(uncertain, AutopilotInboxTransitions.recover(dispatching, 1, 1))
        assertEquals(uncertain, AutopilotInboxTransitions.recover(dispatching, 1, null))
        assertNull(AutopilotInboxTransitions.claim(uncertain, 1, 1))
    }

    @Test fun stopCancelsOnlyUndispatchedWorkAndDoesNotEraseEvidence() {
        assertEquals(cancelled, AutopilotInboxTransitions.cancel(pending))
        assertEquals(cancelled, AutopilotInboxTransitions.cancel(claimed))
        assertEquals(uncertain, AutopilotInboxTransitions.cancel(dispatching))
        assertEquals(uncertain, AutopilotInboxTransitions.cancel(uncertain))
        assertEquals(finished, AutopilotInboxTransitions.cancel(finished))
        assertEquals(finished, AutopilotInboxTransitions.recordVerifiedOutcome(dispatching))
        assertNull(AutopilotInboxTransitions.recordVerifiedOutcome(claimed))
        assertNull(AutopilotInboxTransitions.recordVerifiedOutcome(uncertain))
    }
}
