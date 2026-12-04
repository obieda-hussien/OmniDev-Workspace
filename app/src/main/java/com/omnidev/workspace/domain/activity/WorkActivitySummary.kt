package com.omnidev.workspace.domain.activity

internal data class WorkActivitySummary(
    val running: Int = 0,
    val recovering: Int = 0,
    val waitingNetwork: Int = 0,
    val completed: Int = 0,
    val failed: Int = 0,
    val cancelled: Int = 0,
    val unknown: Int = 0,
)

/** Reports persisted status labels only, not live execution or delivery evidence. */
internal fun summarizeWorkActivity(states: Sequence<String>): WorkActivitySummary {
    val counts = states.groupingBy { it }.eachCount()
    val known = setOf("RUNNING", "RECOVERING", "WAITING_NETWORK", "COMPLETED", "FAILED", "CANCELLED")
    return WorkActivitySummary(
        running = counts["RUNNING"] ?: 0,
        recovering = counts["RECOVERING"] ?: 0,
        waitingNetwork = counts["WAITING_NETWORK"] ?: 0,
        completed = counts["COMPLETED"] ?: 0,
        failed = counts["FAILED"] ?: 0,
        cancelled = counts["CANCELLED"] ?: 0,
        unknown = counts.entries.sumOf { (state, count) -> if (state in known) 0 else count },
    )
}
