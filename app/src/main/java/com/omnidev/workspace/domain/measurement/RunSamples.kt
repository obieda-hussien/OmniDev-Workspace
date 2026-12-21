package com.omnidev.workspace.domain.measurement

import com.omnidev.workspace.domain.taskstate.InvocationRecord
import com.omnidev.workspace.domain.taskstate.TaskRecord

/**
 * Maps persisted task state to the scorecard's unit.
 *
 * This is the half that makes a phone number and a replay number the same number: the replay builds
 * [RunSample] from what its components decided, and this builds it from what the store recorded, using the
 * same fields and the same rules.
 */
object RunSamples {

    fun of(task: TaskRecord, invocations: List<InvocationRecord>, costUsd: Double = 0.0): RunSample = RunSample(
        taskId = task.taskId,
        status = task.status.name,
        // The gate only finalizes a COMPLETED finish it verified, so an accepted COMPLETED finish is the
        // observable form of "verified" once the run is on disk.
        verified = task.status.name == "COMPLETED" && task.finishStatus == "COMPLETED",
        claimsAccepted = if (task.finishStatus != null) 1 else 0,
        // A refused claim is never finalized, so the store cannot see it. Null, not zero.
        claimsRejected = null,
        toolCalls = invocations.size,
        cycles = invocations.map { it.cycleId }.distinct().size,
        retries = invocations.count { it.attempt > 1 || it.retryOfInvocationId != null },
        costUsd = costUsd,
        wallMs = (task.updatedAt - task.createdAt).coerceAtLeast(0),
        invocations = invocations.map { invocation ->
            val started = invocation.startedAt
            val completed = invocation.completedAt
            InvocationSample(
                tool = invocation.toolName,
                isError = invocation.isError,
                classification = invocation.classification.takeIf { it.isNotBlank() },
                goalBearing = invocation.verification.isNotBlank() ||
                    invocation.classification == InvocationSample.POSTCONDITION_FAILED,
                durationMs = if (started != null && completed != null) (completed - started).coerceAtLeast(0) else 0
            )
        }
    )
}
