package com.omnidev.workspace.domain.taskstate

import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import com.omnidev.workspace.domain.engine.SensitiveObservationRedactor

enum class RecoveryDecision {
    ALREADY_COMPLETED, SAFE_TO_RESUME, SAFE_TO_RETRY, REQUIRES_RECONCILIATION, REQUIRES_USER_INTERVENTION, PERMANENTLY_FAILED
}

data class InvocationRecovery(val invocationId: String, val to: InvocationStatus, val reason: String)
data class StepRecovery(val stepId: String, val to: StepStatus, val reason: String)

data class RecoveryPlan(
    val decision: RecoveryDecision,
    val invocationTransitions: List<InvocationRecovery>,
    val stepTransitions: List<StepRecovery>,
    /** null = leave the task status alone. */
    val taskStatus: TaskStatus?,
    val resumeStepId: String?,
    /** Side-effecting invocations whose outcome must be established before anything is retried. */
    val needsReconciliation: List<String>,
    val reasons: List<String>
)

/**
 * Pure recovery policy. It never executes anything and never invents an outcome: an interrupted
 * side-effecting call becomes UNKNOWN (not failed, not succeeded) and blocks retry until reconciled.
 */
object TaskRecoveryPlanner {
    fun plan(snapshot: TaskSnapshot): RecoveryPlan {
        val task = snapshot.task
        when (task.status) {
            TaskStatus.COMPLETED -> return RecoveryPlan(RecoveryDecision.ALREADY_COMPLETED, emptyList(), emptyList(), null, null, emptyList(), listOf("task already completed and verified"))
            TaskStatus.FAILED, TaskStatus.CANCELLED ->
                return RecoveryPlan(RecoveryDecision.PERMANENTLY_FAILED, emptyList(), emptyList(), null, null, emptyList(), listOf("task ended ${task.status}"))
            TaskStatus.AWAITING_APPROVAL, TaskStatus.BLOCKED ->
                return RecoveryPlan(RecoveryDecision.REQUIRES_USER_INTERVENTION, emptyList(), emptyList(), null, firstOpenStep(snapshot), emptyList(),
                    listOf(if (task.status == TaskStatus.AWAITING_APPROVAL) "waiting for user approval" else "blocked: needs user action"))
            else -> Unit
        }
        val blockedSteps = snapshot.currentSteps.filter { it.status == StepStatus.BLOCKED }
        if (blockedSteps.isNotEmpty()) {
            val explanation = blockedSteps.joinToString("; ") { step ->
                "${step.key}: " + step.statusReason.ifBlank { "user intervention is required" }
            }.take(300)
            return RecoveryPlan(
                RecoveryDecision.REQUIRES_USER_INTERVENTION, emptyList(), emptyList(),
                if (task.status == TaskStatus.INTERRUPTED || task.status == TaskStatus.INCOMPLETE) null else TaskStatus.INTERRUPTED,
                blockedSteps.first().stepId, emptyList(), listOf("blocked plan step(s): $explanation")
            )
        }

        val invocationMoves = ArrayList<InvocationRecovery>()
        val reconcile = ArrayList<String>()
        val reasons = ArrayList<String>()
        var retryable = false
        for (inv in snapshot.invocations) {
            when (inv.status) {
                InvocationStatus.PENDING ->
                    invocationMoves += InvocationRecovery(inv.invocationId, InvocationStatus.CANCELLED, "requested but never started; nothing ran")
                InvocationStatus.RUNNING, InvocationStatus.INTERRUPTED -> when (inv.effect) {
                    Effect.READ_ONLY -> {
                        retryable = true
                        if (inv.status == InvocationStatus.RUNNING)
                            invocationMoves += InvocationRecovery(inv.invocationId, InvocationStatus.INTERRUPTED, "read-only call interrupted; safe to repeat")
                    }
                    Effect.SIDE_EFFECT -> {
                        reconcile += inv.invocationId
                        invocationMoves += InvocationRecovery(inv.invocationId, InvocationStatus.UNKNOWN,
                            "interrupted before its result was stored; the side effect may or may not have happened")
                    }
                }
                InvocationStatus.UNKNOWN -> if (inv.effect == Effect.SIDE_EFFECT) reconcile += inv.invocationId
                else -> Unit
            }
        }
        val stepMoves = snapshot.currentSteps.filter { it.status == StepStatus.RUNNING }
            .map { StepRecovery(it.stepId, StepStatus.INTERRUPTED, "run interrupted while this step was running") }
        val decision = when {
            reconcile.isNotEmpty() -> RecoveryDecision.REQUIRES_RECONCILIATION
            retryable -> RecoveryDecision.SAFE_TO_RETRY
            else -> RecoveryDecision.SAFE_TO_RESUME
        }
        if (reconcile.isNotEmpty()) reasons += "unresolved side effects: ${reconcile.size}"
        if (retryable) reasons += "read-only calls can be repeated"
        // INCOMPLETE is directly resumable under the existing transition graph; do not force it
        // through INTERRUPTED (which is intentionally not an allowed transition from INCOMPLETE).
        val taskStatus = if (task.status == TaskStatus.INTERRUPTED || task.status == TaskStatus.INCOMPLETE) null else TaskStatus.INTERRUPTED
        return RecoveryPlan(decision, invocationMoves, stepMoves, taskStatus, firstOpenStep(snapshot), reconcile, reasons)
    }

    /** Earliest unfinished step of the latest plan revision whose dependencies are completed. */
    fun firstOpenStep(snapshot: TaskSnapshot): String? {
        val steps = snapshot.currentSteps
        val done = steps.filter { it.status == StepStatus.COMPLETED }.map { it.key }.toSet()
        return steps.firstOrNull { !it.status.terminal && it.dependsOnKeys.all { d -> d in done } }?.stepId
    }
}

data class RecoveryOutcome(val taskId: String, val plan: RecoveryPlan, val applied: Boolean)

/** Applies [TaskRecoveryPlanner] decisions. Every move is a guarded, idempotent transition, so recovery can itself be interrupted and re-run. */
class TaskRecovery(private val store: TaskStateStore, private val now: () -> Long = System::currentTimeMillis) {

    suspend fun recover(taskId: String): RecoveryOutcome? = store.recoverTask(taskId, now())

    /** Startup/idle sweep: tasks that claim to be running but whose heartbeat is stale and that are not live in this process. */
    suspend fun recoverStale(staleAfterMs: Long, liveTaskIds: Set<String>, limit: Int = 50): List<RecoveryOutcome> {
        require(limit > 0) { "recovery page size must be positive" }
        val cutoff = now() - staleAfterMs
        // Collect lightweight task rows before mutating any status. Offset pages therefore remain stable,
        // and tasks beyond the first page cannot be skipped when earlier rows become INTERRUPTED.
        val candidates = ArrayList<TaskRecord>()
        var offset = 0
        while (true) {
            val page = store.tasksByStatus(setOf(TaskStatus.CREATED, TaskStatus.RUNNING), limit, offset)
            if (page.isEmpty()) break
            candidates += page
            if (page.size < limit) break
            offset += page.size
        }
        return candidates.mapNotNull { candidate ->
            // The persisted status and heartbeat are rechecked inside the same transaction that
            // marks it interrupted. A concurrent resume/heartbeat always wins or loses atomically.
            store.recoverIfStale(candidate.taskId, cutoff, liveTaskIds, now())
        }
    }

    /**
     * Establishes the real outcome of an UNKNOWN/INTERRUPTED invocation. [verification] states how that was
     * established and is stored apart from the tool result, which never counts as verification by itself.
     */
    suspend fun reconcile(taskId: String, invocationId: String, outcome: InvocationStatus, verification: String): TransitionResult {
        require(outcome == InvocationStatus.SUCCEEDED || outcome == InvocationStatus.FAILED || outcome == InvocationStatus.CANCELLED) {
            "reconcile to a final outcome"
        }
        val statement = SensitiveObservationRedactor.redact(verification.trim()).take(500)
        if (statement.isBlank()) return TransitionResult.Rejected("reconciliation needs a verification statement")
        val invocation = store.invocation(invocationId) ?: return TransitionResult.Rejected("unknown invocation")
        if (invocation.taskId != taskId) return TransitionResult.Rejected("invocation does not belong to the selected task")
        if (invocation.effect != Effect.SIDE_EFFECT) return TransitionResult.Rejected("only side-effecting invocations can be reconciled")
        if (invocation.status == outcome && invocation.verification == statement) return TransitionResult.Duplicate
        if (invocation.status !in setOf(InvocationStatus.UNKNOWN, InvocationStatus.INTERRUPTED)) {
            return TransitionResult.Rejected("invocation is not eligible for reconciliation")
        }
        val at = now()
        store.recordEvent(taskId, "reconciliation", invocationId, invocation.status.name, "REQUESTED",
            "user requested reconciliation to $outcome", at, "reconcile-request:$taskId:$invocationId:$outcome")
        val result = store.transitionInvocation(invocationId, outcome,
            InvocationPatch(completedAt = at, verification = statement, isError = outcome != InvocationStatus.SUCCEEDED),
            at, "reconcile:$taskId:$invocationId:$outcome", "user reconciliation recorded")
        store.recordEvent(taskId, "reconciliation", invocationId, invocation.status.name,
            if (result == TransitionResult.Applied || result == TransitionResult.Duplicate) "ACCEPTED" else "REJECTED",
            if (result is TransitionResult.Rejected) result.reason else "verified outcome recorded",
            at, "reconcile-result:$taskId:$invocationId:$outcome")
        return result
    }
}

/**
 * Single-flight readiness barrier for the process-start recovery sweep.
 *
 * Runs may enqueue their initialization before recovery completes, but their first persistence flush waits
 * here. This guarantees the sweep sees only records left by an earlier process, never a task created by
 * the current process. A failed/cancelled sweep remains a failed barrier: callers must not assume readiness.
 */
internal class TaskRecoveryBarrier {
    private val lock = Any()
    private var readiness: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    fun startOnce(
        scope: kotlinx.coroutines.CoroutineScope,
        recovery: suspend () -> Unit,
        onFailure: (Throwable) -> Unit
    ): Boolean {
        val gate = synchronized(lock) {
            if (readiness != null) return false
            kotlinx.coroutines.CompletableDeferred<Unit>().also { readiness = it }
        }
        scope.launch {
            try {
                recovery()
                gate.complete(Unit)
            } catch (c: kotlinx.coroutines.CancellationException) {
                gate.cancel(c)
                throw c
            } catch (e: Throwable) {
                gate.completeExceptionally(e)
                onFailure(e)
                if (e is Error) throw e
            }
        }
        return true
    }

    suspend fun awaitReady() {
        val gate = synchronized(lock) { readiness } ?: return
        gate.await()
    }
}

/**
 * Once per process, marks tasks left RUNNING by a previous process as INTERRUPTED and settles their open
 * invocations (read-only: interrupted; side effects: UNKNOWN). Nothing is executed or retried here.
 */
object TaskRecoveryBootstrap {
    private val barrier = TaskRecoveryBarrier()
    private val reconcileLock = kotlinx.coroutines.sync.Mutex()

    fun runOnce(store: TaskStateStore, scope: kotlinx.coroutines.CoroutineScope, log: (String) -> Unit) {
        barrier.startOnce(scope, recovery = {
            // Agent task creation is held behind this sweep, so no current-process task can enter this query.
            // A run that is already live in this process is never swept, whatever its persisted status says.
            val outcomes = TaskRecovery(store).recoverStale(staleAfterMs = 0L, liveTaskIds = TaskRunLease.snapshot())
            if (outcomes.isNotEmpty()) log("recovered ${outcomes.size} interrupted task(s): ${outcomes.joinToString { it.plan.decision.name }}")
        }, onFailure = { e ->
            log("task recovery failed; agent task creation remains blocked: ${e.message}")
        })
    }

    /** Await before creating persistent task state or executing a side effect. */
    suspend fun awaitReady() = barrier.awaitReady()

    /**
     * Reconciles tasks whose run died without releasing its claim. This is the second half of the lease:
     * the process-start sweep above cannot help a process that outlived the run, so the app reconciles again
     * whenever it comes back to the foreground. Only tasks with no live run in this process and an expired
     * lease are touched, so a run that is really working is never interrupted.
     */
    suspend fun reconcileAbandoned(
        store: TaskStateStore,
        now: Long = System.currentTimeMillis(),
        staleAfterMs: Long = TaskRunLease.STALE_AFTER_MS
    ): List<RecoveryOutcome> = reconcileLock.withLock {
        awaitReady()
        TaskRecovery(store) { now }.recoverStale(staleAfterMs, TaskRunLease.snapshot())
    }
}
