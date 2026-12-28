package com.omnidev.workspace.domain.taskstate

import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.domain.planning.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

import com.omnidev.workspace.domain.engine.SensitiveObservationRedactor
import com.omnidev.workspace.domain.engine.completion.RunIdentity
import com.omnidev.workspace.domain.engine.completion.TaskKind
import java.io.File
import java.util.UUID

/** Redacted list/detail projection; full invocation results are loaded only for an explicit resume/review. */
data class TaskRecoverySummary(
    val taskId: String,
    val sessionId: Long?,
    val originalRequest: String,
    val objective: String,
    val status: TaskStatus,
    val planRevision: Int,
    val completedSteps: Int,
    val totalSteps: Int,
    val completedStepDescriptions: List<String>,
    val openSteps: List<String>,
    val latestCycle: Int?,
    val latestActivityAt: Long,
    val counts: TaskCounts,
    val unresolvedInvocations: List<RecoveryInvocationSummary>,
    val decision: RecoveryDecision,
    val reasons: List<String>,
    val canResume: Boolean,
    val plan: TaskPlanSummary? = null,
    /** True while the task has not reached a terminal status, so the user can still end it. */
    val canCancel: Boolean = false
)

data class RecoveryInvocationSummary(
    val invocationId: String,
    val toolName: String,
    val target: String,
    val status: InvocationStatus,
    val requestedAt: Long,
    val resultSummary: String,
    val requiresReconciliation: Boolean,
    val reason: String
)

/** The exact identity and prompt required to continue an existing task through the normal AgentPipeline. */
data class TaskContinuation(
    val taskId: String,
    val sessionId: Long,
    val originalRequest: String,
    val prompt: String,
    val identity: RunIdentity,
    /** Cycle counter at claim time; used to release only an unstarted claim. */
    val claimedCycle: Int,
    val workspaceScope: String? = null,
    /** The task was left RUNNING by a run that no longer exists, and this resume recovered it. */
    val recoveredAbandonedRun: Boolean = false
) {
    /** Only older tasks need to recover a workspace from their conversation. */
    fun workspaceForResume(messages: List<ChatMessage>, currentScope: String?, godModeEnabled: Boolean): String? {
        val scope = workspaceScope ?: messages.lastOrNull { message ->
            message.role == MessageRole.USER && (
                message.userInput == originalRequest ||
                    message.content.contains(originalRequest) ||
                    originalRequest.startsWith(message.userInput?.takeIf { it.isNotBlank() } ?: message.content)
            )
        }?.userScopePath ?: currentScope.orEmpty()
        return scope.takeUnless {
            !godModeEnabled && it.isNotBlank() && File(it).canonicalFile.parentFile == null
        }
    }
}

sealed class TaskResumeResult {
    data class Ready(val continuation: TaskContinuation) : TaskResumeResult()
    data class Rejected(val reason: String, val decision: RecoveryDecision? = null) : TaskResumeResult()
}

/**
 * Stores runtime policy and the selected workspace alongside the P1 plan.
 * It uses the existing constraintsJson column, so P2 does not require a Room migration.
 */
object TaskResumeMetadata {
    fun encode(
        identity: RunIdentity,
        policy: com.omnidev.workspace.domain.engine.completion.FinalizationPolicy,
        workspaceScope: String? = null
    ): String = buildString {
        append("{\"p2FinishPolicy\":{\"enforce\":")
        append(policy.enforce.toString())
        append(",\"requireExecution\":")
        append(policy.requireExecution.toString())
        append(",\"taskKind\":\"")
        append(identity.taskKind.name)
        append("\",\"requiresImplementation\":")
        append(policy.requireAction.toString())
        append("},\"p3Acceptance\":")
        append(Json.encodeToString(identity.acceptance.map(PlanningPrivacy::safe).take(8)))
        if (workspaceScope != null) {
            append(",\"workspaceScope\":")
            append(Json.encodeToString(workspaceScope))
        }
        append("}")
    }

    fun workspaceScope(raw: String): String? = runCatching {
        (Json.parseToJsonElement(raw).jsonObject["workspaceScope"] as? JsonPrimitive)
            ?.takeIf { it.isString }?.content
    }.getOrNull()

    fun withAcceptance(raw: String, items: List<String>): String {
        val original = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrElse { throw TaskStateException("INVALID_RESUME_METADATA") }
        val merged = (acceptance(raw).orEmpty() + items.map(PlanningPrivacy::safe)).distinct().take(8)
        return JsonObject(original + ("p3Acceptance" to JsonArray(merged.map(::JsonPrimitive)))).toString()
    }

    fun acceptance(raw: String): List<String>? = runCatching {
        (Json.parseToJsonElement(raw).jsonObject["p3Acceptance"] as? JsonArray)?.map { it.jsonPrimitive.content }?.take(8)
    }.getOrNull()

    fun requireExecution(raw: String): Boolean? =
        Regex("\"requireExecution\"\\s*:\\s*(true|false|null)", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.lowercase()?.let {
                when (it) { "true" -> true; "false" -> false; else -> null }
            }

    fun forceFinishProtocol(raw: String): Boolean =
        Regex("\"enforce\"\\s*:\\s*(true|false)", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true) ?: true

    fun requiresImplementation(raw: String): Boolean? =
        Regex("\"requiresImplementation\"\\s*:\\s*(true|false)", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true)

    fun taskKind(raw: String): TaskKind =
        Regex("\"taskKind\"\\s*:\\s*\"([A-Z_]+)\"", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.let { runCatching { TaskKind.valueOf(it.uppercase()) }.getOrNull() }
            ?: TaskKind.GENERAL
}

/**
 * User-controlled recovery use case. Listing is paged and returns bounded summaries; resume is a
 * separate explicit operation and obtains its exclusive claim inside TaskStateStore.
 */
class TaskContinuationCoordinator(
    private val store: TaskStateStore,
    private val now: () -> Long = System::currentTimeMillis
) {
    suspend fun tasksForSession(sessionId: Long, pageSize: Int = 30): List<TaskRecoverySummary> {
        require(pageSize > 0)
        TaskRecoveryBootstrap.awaitReady()
        val records = ArrayList<TaskRecord>()
        var offset = 0
        val visible = setOf(TaskStatus.INTERRUPTED, TaskStatus.INCOMPLETE, TaskStatus.BLOCKED,
            TaskStatus.AWAITING_APPROVAL, TaskStatus.RUNNING, TaskStatus.COMPLETED,
            TaskStatus.FAILED, TaskStatus.CANCELLED)
        while (true) {
            val page = store.tasksForSession(sessionId, pageSize, offset)
            if (page.isEmpty()) break
            records += page
            if (page.size < pageSize) break
            offset += page.size
        }
        val summaries = ArrayList<TaskRecoverySummary>(records.size)
        for (record in records) {
            if (record.status !in visible) continue
            reconciledSnapshot(record.taskId)?.let { summaries += summarize(it) }
        }
        return summaries
    }

    suspend fun summary(taskId: String): TaskRecoverySummary? =
        reconciledSnapshot(taskId)?.let(::summarize)

    /**
     * Reads a task's recovery view after reconciling a run that no longer exists. A task left RUNNING by a
     * dead run is a leftover status, not work in progress: reconcile it here so the screen never reports a
     * claim that nothing holds. A task whose run is live in this process is never touched.
     */
    private suspend fun reconciledSnapshot(taskId: String): TaskRecoverySnapshot? {
        val snapshot = store.recoverySnapshot(taskId) ?: return null
        if (!TaskRunLease.isAbandoned(snapshot.task, now())) return snapshot
        store.recoverIfStale(taskId, TaskRunLease.cutoff(now()), TaskRunLease.snapshot(), now())
        return store.recoverySnapshot(taskId)
    }

    /**
     * Reconciles every task whose run died without releasing its claim. Called when the screen comes back:
     * the process-start sweep cannot help a process that outlived the run.
     */
    suspend fun reconcileAbandoned(): List<RecoveryOutcome> =
        TaskRecoveryBootstrap.reconcileAbandoned(store, now())

    /** Ends a task the user no longer wants, including one stuck on a claim that nothing holds. */
    suspend fun cancel(taskId: String): TransitionResult {
        TaskRecoveryBootstrap.awaitReady()
        // The screen does not offer this for a live run, and the store refuses it again inside the block
        // that writes: a run can take the lease between this check and that write.
        if (TaskRunLease.isLive(taskId)) {
            return TransitionResult.Rejected(TaskRunLease.LIVE_RUN_CANCEL_REFUSAL)
        }
        val result = store.cancelTask(taskId, now(), "cancel:${UUID.randomUUID()}")
        if (result !is TransitionResult.Rejected) TaskRunLease.release(taskId)
        return result
    }

    suspend fun reconcile(
        taskId: String,
        invocationId: String,
        outcome: InvocationStatus,
        verification: String
    ): TransitionResult = TaskRecovery(store, now).reconcile(taskId, invocationId, outcome, verification)

    /**
     * Claims and normalizes the task atomically. No work is dispatched here; the caller must explicitly
     * launch the returned identity through AgentPipeline. Unknown side effects are rejected.
     */
    suspend fun resume(taskId: String, additionalInstruction: String? = null): TaskResumeResult {
        TaskRecoveryBootstrap.awaitReady()
        val before = store.task(taskId) ?: return TaskResumeResult.Rejected("Task no longer exists.")
        val sessionId = before.sessionId ?: return TaskResumeResult.Rejected("This task is not linked to a chat session.")
        val eventKey = "resume-claim:${UUID.randomUUID()}"
        val at = now()
        // The lease decides whether the RUNNING flag is a live claim or a leftover from a dead run.
        return when (val result = store.claimForResume(taskId, at, eventKey,
            staleCutoff = TaskRunLease.cutoff(at), liveTaskIds = TaskRunLease.snapshot())) {
            is TaskResumeClaimResult.Rejected -> TaskResumeResult.Rejected(result.reason, result.decision)
            is TaskResumeClaimResult.Claimed -> {
                var snapshot = result.claim.snapshot
                var task = snapshot.task
                val instruction = additionalInstruction?.trim()?.let(SensitiveObservationRedactor::redact)
                    ?.take(1_000)?.takeIf { it.isNotBlank() }
                if (instruction != null) {
                    try {
                        val revisionAt = now()
                        if (PlanCodec.metadata(snapshot.latestPlan?.metadataJson.orEmpty()) != null) {
                            store.setObjective(taskId, PlanningPrivacy.safe(task.normalizedObjective.ifBlank { task.originalRequest } +
                                "\nAdditional user instruction: " + instruction), revisionAt)
                            store.recordEvent(taskId, "planning", taskId, "SAVED", "USER_REDIRECT", "User added a resume instruction", revisionAt,
                                "p3-resume-redirect:" + UUID.randomUUID())
                        } else {
                        val openKeys = snapshot.currentSteps.filter { !it.status.terminal }.map { it.key }
                        val existing = snapshot.currentSteps.map { step ->
                            NewStep(step.key, step.description, step.dependsOnKeys, step.expectedOutput, step.completionCondition)
                        }
                        val nextAcceptance = (snapshot.currentSteps.mapNotNull {
                            it.key.removePrefix("A").toIntOrNull()
                        }.maxOrNull() ?: 0) + 1
                        val nextSteps = existing + NewStep(
                            key = "A$nextAcceptance",
                            description = "Additional user instruction: $instruction",
                            dependsOnKeys = openKeys,
                            expectedOutput = "The added instruction is completed and verified.",
                            completionCondition = "P0 finish gate accepts this item with evidence"
                        )
                        val eventKey = "resume-objective:" + taskId + ":" + nextAcceptance + ":" + UUID.randomUUID()
                        store.appendPlanRevision(taskId, nextSteps,
                            "user added an instruction while resuming", revisionAt, eventKey)
                            ?: throw TaskStateException("The additional instruction plan revision was not saved.")
                        store.setObjective(taskId,
                            (task.normalizedObjective.ifBlank { task.originalRequest } +
                                "\nAdditional user instruction: " + instruction).take(2_000), revisionAt)
                        }
                        snapshot = store.snapshot(taskId)
                            ?: throw TaskStateException("Task disappeared while saving the new objective.")
                        task = snapshot.task
                    } catch (error: Exception) {
                        store.releaseResumeClaim(taskId, result.claim.snapshot.task.currentCycle, now(),
                            "resume-release-objective:" + taskId + ":" + UUID.randomUUID())
                        return TaskResumeResult.Rejected(
                            "The additional instruction could not be saved. The task remains available for recovery."
                        )
                    }
                }
                val legacyCriteria = snapshot.currentSteps.filter { it.key.matches(Regex("A[0-9]+")) }
                    .sortedBy { it.ordinal }.map { it.description }
                val storedCriteria = TaskResumeMetadata.acceptance(task.constraintsJson)
                val criteria = if (PlanCodec.metadata(snapshot.latestPlan?.metadataJson.orEmpty()) != null)
                    storedCriteria ?: legacyCriteria
                else (storedCriteria.orEmpty() + legacyCriteria).distinct()
                val metadata = task.constraintsJson
                val identity = RunIdentity(
                    runId = task.taskId,
                    workerId = task.workerId,
                    acceptance = criteria,
                    requireExecution = TaskResumeMetadata.requireExecution(metadata),
                    requiresImplementation = TaskResumeMetadata.requiresImplementation(metadata),
                    taskKind = TaskResumeMetadata.taskKind(metadata),
                    sessionId = task.sessionId,
                    parentTaskId = task.parentTaskId,
                    resume = TaskRunRecorder.seedFrom(snapshot),
                    resumeClaimed = true,
                    forceFinishProtocol = TaskResumeMetadata.forceFinishProtocol(metadata)
                )
                TaskResumeResult.Ready(TaskContinuation(
                    taskId = task.taskId,
                    sessionId = sessionId,
                    originalRequest = task.originalRequest,
                    prompt = continuationPrompt(snapshot, instruction),
                    identity = identity,
                    claimedCycle = task.currentCycle,
                    workspaceScope = TaskResumeMetadata.workspaceScope(metadata),
                    recoveredAbandonedRun = result.claim.recoveredAbandonedRun
                ))
            }
        }
    }

    /** Release only a claim that failed before any new cycle was committed. */
    suspend fun releaseIfNotStarted(continuation: TaskContinuation): TransitionResult =
        store.releaseResumeClaim(
            continuation.taskId, continuation.claimedCycle, now(),
            "resume-release:${continuation.taskId}:${continuation.claimedCycle}"
        )

    private fun summarize(snapshot: TaskRecoverySnapshot): TaskRecoverySummary {
        val task = snapshot.task
        val uncertain = snapshot.unresolvedSideEffects.filter {
            it.status == InvocationStatus.RUNNING || it.status == InvocationStatus.INTERRUPTED || it.status == InvocationStatus.UNKNOWN
        }
        val decisionAndReasons = when (task.status) {
            TaskStatus.COMPLETED -> RecoveryDecision.ALREADY_COMPLETED to listOf("Task is already completed and verified.")
            TaskStatus.FAILED, TaskStatus.CANCELLED -> RecoveryDecision.PERMANENTLY_FAILED to listOf("Task has permanently ended as ${task.status}.")
            TaskStatus.BLOCKED -> RecoveryDecision.REQUIRES_USER_INTERVENTION to listOf("Task is blocked and needs user action.")
            TaskStatus.AWAITING_APPROVAL -> RecoveryDecision.REQUIRES_USER_INTERVENTION to listOf("Task is waiting for an approval decision.")
            TaskStatus.RUNNING -> when {
                TaskRunLease.isLive(task.taskId) ->
                    RecoveryDecision.REQUIRES_USER_INTERVENTION to listOf("This task is running right now.")
                TaskRunLease.isAbandoned(task, now()) ->
                    RecoveryDecision.SAFE_TO_RESUME to listOf("The run that started this task stopped without finishing. Resuming recovers it.")
                else ->
                    RecoveryDecision.REQUIRES_USER_INTERVENTION to
                        listOf("The run that started this task is gone. It becomes resumable once its lease expires.")
            }
            TaskStatus.INTERRUPTED, TaskStatus.INCOMPLETE -> when {
                uncertain.isNotEmpty() ->
                    RecoveryDecision.REQUIRES_RECONCILIATION to listOf("One or more side effects have an unknown outcome.")
                snapshot.currentSteps.any { it.status == StepStatus.BLOCKED } ->
                    RecoveryDecision.REQUIRES_USER_INTERVENTION to listOf("A blocked plan step needs user intervention before continuation.")
                else ->
                    RecoveryDecision.SAFE_TO_RESUME to listOf("No unresolved side effect requires reconciliation.")
            }
            else -> RecoveryDecision.REQUIRES_USER_INTERVENTION to listOf("Task is not ready for recovery.")
        }
        val currentSteps = snapshot.currentSteps
        val open = currentSteps.filter { !it.status.terminal }.map { SensitiveObservationRedactor.redact(it.description).take(160) }
        val invocationSummaries = snapshot.unresolvedInvocations.map { inv ->
            val uncertain = inv.status == InvocationStatus.RUNNING || inv.status == InvocationStatus.INTERRUPTED || inv.status == InvocationStatus.UNKNOWN
            val recon = inv.effect == Effect.SIDE_EFFECT && uncertain
            RecoveryInvocationSummary(
                invocationId = inv.invocationId,
                toolName = inv.toolName.take(80),
                target = TaskRunRecorder.pathOf(inv.inputSanitized)?.substringAfterLast('/')?.take(80).orEmpty(),
                status = inv.status,
                requestedAt = inv.startedAt ?: inv.requestedAt,
                resultSummary = SensitiveObservationRedactor.redact(inv.resultSummary).take(180),
                requiresReconciliation = recon,
                reason = when {
                    recon -> "The original side effect may or may not have happened. A later read alone is not proof."
                    inv.effect == Effect.READ_ONLY && uncertain -> "This read-only operation was interrupted and can be safely repeated."
                    else -> "The invocation was durably requested but never marked RUNNING; recovery will not treat it as executed."
                }
            )
        }
        val latestAt = snapshot.latestCycle?.endedAt ?: snapshot.latestCycle?.startedAt ?: task.updatedAt
        val resumable = (task.status in setOf(TaskStatus.INTERRUPTED, TaskStatus.INCOMPLETE) ||
            (task.status == TaskStatus.RUNNING && !TaskRunLease.isLive(task.taskId))) &&
            decisionAndReasons.first in setOf(RecoveryDecision.SAFE_TO_RESUME, RecoveryDecision.SAFE_TO_RETRY)
        return TaskRecoverySummary(
            taskId = task.taskId,
            sessionId = task.sessionId,
            originalRequest = SensitiveObservationRedactor.redact(task.originalRequest).take(240),
            objective = SensitiveObservationRedactor.redact(task.normalizedObjective.ifBlank { task.originalRequest }).take(240),
            status = task.status,
            planRevision = snapshot.latestPlan?.revision ?: task.planRevision,
            completedSteps = snapshot.counts.stepsCompleted,
            totalSteps = snapshot.counts.stepsTotal,
            completedStepDescriptions = currentSteps.filter { it.status == StepStatus.COMPLETED }
                .map { SensitiveObservationRedactor.redact(it.description).take(160) },
            openSteps = open,
            latestCycle = snapshot.latestCycle?.seq,
            latestActivityAt = maxOf(task.updatedAt, latestAt),
            counts = snapshot.counts,
            unresolvedInvocations = invocationSummaries,
            decision = decisionAndReasons.first,
            reasons = decisionAndReasons.second,
            canResume = resumable,
            plan = TaskPlanSummary.from(snapshot),
            // Offered only for a task nothing is running. A live run has a lease, and cancelling it here
            // would record CANCELLED while the work carried on and its result could never be recorded
            // (CANCELLED has no outgoing transitions). To stop a live run, stop the run.
            canCancel = !task.status.terminal && !TaskRunLease.isLive(task.taskId)
        )
    }

    private fun continuationPrompt(snapshot: TaskSnapshot, additionalInstruction: String? = null): String = buildString {
        appendLine("Continue the existing persistent task. This is a user-authorized resume, not a new task.")
        appendLine("Original request (preserve it exactly as the governing request):")
        appendLine(snapshot.task.originalRequest.take(4_000))
        appendLine("Latest objective:")
        appendLine(snapshot.task.normalizedObjective.ifBlank { snapshot.task.originalRequest }.take(2_000))
        if (!additionalInstruction.isNullOrBlank()) {
            appendLine("Additional user instruction for this continuation:")
            appendLine(additionalInstruction)
        }
        appendLine("Persisted plan revision: ${snapshot.latestPlan?.revision ?: snapshot.task.planRevision}.")
        appendLine("Verified completed steps:")
        snapshot.currentSteps.filter { it.status == StepStatus.COMPLETED }.forEach { appendLine("- ${it.key}: ${it.description.take(240)}") }
        appendLine("Open steps (continue from the earliest dependency-ready step; do not restart completed work):")
        snapshot.currentSteps.filter { !it.status.terminal }.forEach { appendLine("- ${it.key} [${it.status}]: ${it.description.take(240)}") }
        appendLine("Historical tool invocations are evidence only. Never replay them merely because this task is resuming.")
        appendLine("Only SUCCEEDED invocations count as successful evidence. FAILED, UNKNOWN and interrupted side effects are not success.")
        appendLine("Do not claim task completion; the runtime finish gate will verify the result.")
    }.take(8_000)
}
