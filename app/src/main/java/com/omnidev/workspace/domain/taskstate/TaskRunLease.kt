package com.omnidev.workspace.domain.taskstate

import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide lease for a persisted RUNNING task.
 *
 * The stored status alone cannot tell "a run is working on this task" from "a run died while holding it".
 * A run holds a lease for as long as it is alive: it registers here when it starts and refreshes
 * [TaskRecord.heartbeatAt] while it works. A task whose run is gone therefore has an owner-less status:
 * nothing in this process holds it and its last heartbeat is older than [staleAfterMs].
 *
 * Recovery and an explicit resume both use this one rule, so a task can never stay claimed for ever by a
 * run that no longer exists.
 */
object TaskRunLease {
    /** A live run refreshes its heartbeat at least this often. */
    const val HEARTBEAT_INTERVAL_MS = 15_000L
    /** One missed refresh on a busy device is still a live run; several in a row are not. */
    const val STALE_AFTER_MS = 90_000L

    private val live = ConcurrentHashMap.newKeySet<String>()

    fun acquire(taskId: String) { live.add(taskId) }

    fun release(taskId: String) { live.remove(taskId) }

    fun isLive(taskId: String): Boolean = live.contains(taskId)

    /** Task ids this process is running right now. Recovery must never touch one of these. */
    fun snapshot(): Set<String> = live.toSet()

    fun cutoff(now: Long, staleAfterMs: Long = STALE_AFTER_MS): Long = now - staleAfterMs

    /**
     * Why a cancellation is refused while a run holds the task: only the run can stop itself, and it hands
     * the task back as INTERRUPTED when it does.
     */
    const val LIVE_RUN_CANCEL_REFUSAL = "This task is running. Stop the run, then cancel it."

    /** True when a RUNNING task has no owner in this process and its lease has expired. */
    fun isAbandoned(task: TaskRecord, now: Long, staleAfterMs: Long = STALE_AFTER_MS): Boolean =
        task.status == TaskStatus.RUNNING && !isLive(task.taskId) && task.heartbeatAt < cutoff(now, staleAfterMs)
}
