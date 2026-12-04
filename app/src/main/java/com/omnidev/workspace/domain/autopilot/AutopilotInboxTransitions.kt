package com.omnidev.workspace.domain.autopilot

internal enum class AutopilotInboxPhase {
    PENDING, CLAIMED, DISPATCHING, UNCERTAIN, CANCELLED, COMPLETED
}

/**
 * Pure policy for a future transactional event inbox; not an executor or an authorization gate.
 * The store must apply each decision with a compare-and-set on event identity, row version,
 * claim token and rule revision, and persist DISPATCHING before any side effect.
 * Only recover a claim after its previous worker has been fenced out.
 */
internal object AutopilotInboxTransitions {
    fun claim(phase: AutopilotInboxPhase, revision: Long, active: Long?): AutopilotInboxPhase? =
        AutopilotInboxPhase.CLAIMED.takeIf {
            phase == AutopilotInboxPhase.PENDING && revision > 0 && revision == active
        }

    fun beginDispatch(phase: AutopilotInboxPhase, revision: Long, active: Long?): AutopilotInboxPhase? =
        AutopilotInboxPhase.DISPATCHING.takeIf {
            phase == AutopilotInboxPhase.CLAIMED && revision > 0 && revision == active
        }

    fun recover(phase: AutopilotInboxPhase, revision: Long, active: Long?): AutopilotInboxPhase =
        when (phase) {
            AutopilotInboxPhase.PENDING, AutopilotInboxPhase.CLAIMED ->
                if (revision > 0 && revision == active) AutopilotInboxPhase.PENDING
                else AutopilotInboxPhase.CANCELLED
            AutopilotInboxPhase.DISPATCHING -> AutopilotInboxPhase.UNCERTAIN
            else -> phase
        }

    fun cancel(phase: AutopilotInboxPhase): AutopilotInboxPhase = recover(phase, 0, null)

    /** Call only for independently verified evidence bound to the current dispatch claim. */
    fun recordVerifiedOutcome(phase: AutopilotInboxPhase): AutopilotInboxPhase? =
        AutopilotInboxPhase.COMPLETED.takeIf { phase == AutopilotInboxPhase.DISPATCHING }
}
