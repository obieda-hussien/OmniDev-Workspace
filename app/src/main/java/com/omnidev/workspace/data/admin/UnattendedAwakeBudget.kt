package com.omnidev.workspace.data.admin

/**
 * How long one unattended run may keep the device awake while charging, and when it must let go.
 *
 * Ten minutes is the ceiling: long enough for a build, read the error, patch and retry cycle,
 * short enough that a run which dies cannot leave the device kept awake. The budget is a deadline,
 * not a switch, and it is spent once per run.
 */
class UnattendedAwakeBudget {
    private var deadlineMs = 0L
    private var spent = false

    fun start(nowMs: Long, requestedMs: Long = MAX_AWAKE_MS) {
        if (spent) return
        spent = true
        deadlineMs = nowMs + requestedMs.coerceIn(0L, MAX_AWAKE_MS)
    }

    fun remainingMs(nowMs: Long): Long = (deadlineMs - nowMs).coerceIn(0L, MAX_AWAKE_MS)

    fun isExpired(nowMs: Long): Boolean = deadlineMs == 0L || nowMs >= deadlineMs

    /** Let go early, when the run ends before its budget is spent. */
    fun release() { deadlineMs = 0L }

    companion object {
        const val MAX_AWAKE_MS = 10 * 60 * 1000L
    }
}
