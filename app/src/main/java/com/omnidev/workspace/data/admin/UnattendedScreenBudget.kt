package com.omnidev.workspace.data.admin

/**
 * How long one unattended run may hold the display on, and when it must give it back.
 *
 * Ten minutes is the ceiling: long enough for a build, read the error, patch and retry cycle,
 * short enough that a run which dies cannot leave the screen on. The budget is a deadline, not a
 * switch, and it is spent once per run.
 */
class UnattendedScreenBudget {
    private var deadlineMs = 0L
    private var spent = false

    fun start(nowMs: Long, requestedMs: Long = MAX_SCREEN_ON_MS) {
        if (spent) return
        spent = true
        deadlineMs = nowMs + requestedMs.coerceIn(0L, MAX_SCREEN_ON_MS)
    }

    fun remainingMs(nowMs: Long): Long = (deadlineMs - nowMs).coerceIn(0L, MAX_SCREEN_ON_MS)

    fun isExpired(nowMs: Long): Boolean = deadlineMs == 0L || nowMs >= deadlineMs

    /** Give the display back early, when the run ends before its budget is spent. */
    fun release() { deadlineMs = 0L }

    companion object {
        const val MAX_SCREEN_ON_MS = 10 * 60 * 1000L
    }
}
