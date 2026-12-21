package com.omnidev.workspace.data.autopilot

/**
 * When a watch has failed often enough to stop itself.
 *
 * The eight-attempt cap in the runtime is per run: it retries inside one wake and then gives up.
 * A watch that fails every single time still fails quietly forever, because nothing counts across
 * wakes. This policy counts them and, at the limit, stops the watch and says once what failed.
 */
internal object AutopilotFailurePolicy {
    const val FAILURE_LIMIT = 5

    fun shouldStop(consecutiveFailures: Int): Boolean = consecutiveFailures >= FAILURE_LIMIT

    /** What he reads when the watch stops itself: the count and the last failure, not just a number. */
    fun stopMessage(consecutiveFailures: Int, lastFailure: String?): String {
        val reason = lastFailure?.trim()?.takeIf { it.isNotEmpty() }
        return if (reason == null) {
            "Autopilot stopped: $consecutiveFailures wakes in a row failed."
        } else {
            "Autopilot stopped after $consecutiveFailures failed wakes. Last failure: $reason"
        }
    }
}
