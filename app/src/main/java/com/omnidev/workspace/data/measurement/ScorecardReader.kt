package com.omnidev.workspace.data.measurement

import com.omnidev.workspace.domain.measurement.RunSamples
import com.omnidev.workspace.domain.measurement.Scorecard
import com.omnidev.workspace.domain.taskstate.TaskStateStore
import com.omnidev.workspace.domain.taskstate.TaskStatus

/**
 * Reads the scorecard from what the phone already recorded.
 *
 * Read only: it never writes to the task store or the tool journal, never starts a run and never calls a
 * model. The same [Scorecard] arithmetic runs over a replay, so a laptop number and a phone number are
 * computed by one implementation.
 */
class ScorecardReader(
    private val store: TaskStateStore,
    private val costOfSession: suspend (Long) -> Double = { 0.0 },
    private val taskLimit: Int = DEFAULT_TASK_LIMIT,
    private val invocationLimit: Int = DEFAULT_INVOCATION_LIMIT
) {

    suspend fun read(): Scorecard {
        val tasks = store.tasksByStatus(TERMINAL, taskLimit)
        val runs = tasks.map { task ->
            RunSamples.of(
                task = task,
                invocations = store.invocations(task.taskId, invocationLimit, 0),
                costUsd = task.sessionId?.let { session -> costOfSession(session) } ?: 0.0
            )
        }
        return Scorecard.of(runs)
    }

    private companion object {
        /** Terminal states only: a run that is still going has no verdict to score yet. */
        val TERMINAL = setOf(
            TaskStatus.COMPLETED,
            TaskStatus.FAILED,
            TaskStatus.CANCELLED,
            TaskStatus.INCOMPLETE
        )
        const val DEFAULT_TASK_LIMIT = 200
        const val DEFAULT_INVOCATION_LIMIT = 500
    }
}
