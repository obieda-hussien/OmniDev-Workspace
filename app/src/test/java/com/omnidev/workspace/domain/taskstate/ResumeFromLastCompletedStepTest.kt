package com.omnidev.workspace.domain.taskstate

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.domain.engine.RunEvidenceLedger
import com.omnidev.workspace.domain.engine.SensitiveObservationRedactor
import com.omnidev.workspace.domain.planning.StepReadiness
import com.omnidev.workspace.domain.planning.TaskExecutionScheduler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeFromLastCompletedStepTest {

    @Test
    fun `resume from completed step 1 continues at step 2 and cancels pending side effect`() = runBlocking {
        var clock = 1_000L
        fun tick() = ++clock

        val store = InMemoryTaskStateStore()
        val taskId = "task-resume-from-step1"
        val sessionId = 42L
        assertTrue(
            store.createTask(
                NewTask(
                    taskId = taskId,
                    sessionId = sessionId,
                    originalRequest = "Inspect Foo.kt and send summary",
                    createdAt = tick()
                )
            )
        )
        assertEquals(
            TransitionResult.Applied,
            store.transitionTask(taskId, TaskStatus.RUNNING, "run started", tick(), "task-start")
        )
        assertNotNull(
            store.appendPlanRevision(
                taskId = taskId,
                steps = listOf(
                    NewStep(
                        key = "S1",
                        description = "Inspect Foo.kt",
                        expectedOutput = "Read Foo.kt",
                        completionCondition = "File read succeeds"
                    ),
                    NewStep(
                        key = "S2",
                        description = "Send summary via Telegram",
                        dependsOnKeys = listOf("S1"),
                        expectedOutput = "Message delivered",
                        completionCondition = "Delivery receipt recorded"
                    )
                ),
                reason = "initial two-step plan",
                at = tick(),
                eventKey = "plan-1"
            )
        )

        val initialSnapshot = store.snapshot(taskId)!!
        val step1 = initialSnapshot.currentSteps[0]
        val step2 = initialSnapshot.currentSteps[1]

        val cycle1 = store.beginCycle(taskId, step1.stepId, tick(), "cycle-1")
        assertEquals(
            TransitionResult.Applied,
            store.transitionStep(step1.stepId, StepStatus.RUNNING, "starting step 1", tick(), "step1-run")
        )
        val step1InvId = "$taskId/${cycle1.cycleId}/read-step1"
        assertTrue(
            store.recordInvocationIntent(
                NewInvocation(
                    invocationId = step1InvId,
                    callId = "read-step1",
                    taskId = taskId,
                    cycleId = cycle1.cycleId,
                    stepId = step1.stepId,
                    toolName = "read_file",
                    schemaId = "read_file",
                    inputSanitized = """{"path":"/work/Foo.kt"}""",
                    inputHash = "hash-read-step1",
                    effect = Effect.READ_ONLY,
                    idempotencyKey = "key-read-step1",
                    requestedAt = tick()
                )
            )
        )
        assertEquals(
            TransitionResult.Applied,
            store.transitionInvocation(
                step1InvId,
                InvocationStatus.RUNNING,
                InvocationPatch(startedAt = tick()),
                tick(),
                "inv1-running"
            )
        )
        assertEquals(
            TransitionResult.Applied,
            store.transitionInvocation(
                step1InvId,
                InvocationStatus.SUCCEEDED,
                InvocationPatch(completedAt = tick(), resultSummary = "class Foo {}", isError = false),
                tick(),
                "inv1-succeeded"
            )
        )
        assertEquals(
            TransitionResult.Applied,
            store.transitionStep(
                step1.stepId,
                StepStatus.COMPLETED,
                "step 1 verified",
                tick(),
                "step1-completed",
                StepCompletion(evidenceInvocationIds = listOf(step1InvId))
            )
        )
        assertEquals(
            TransitionResult.Applied,
            store.endCycle(cycle1.cycleId, "continued", "step 1 completed", "[]", tick())
        )

        val cycle2 = store.beginCycle(taskId, step2.stepId, tick(), "cycle-2")
        val pendingInvId = "$taskId/${cycle2.cycleId}/send-step2"
        assertTrue(
            store.recordInvocationIntent(
                NewInvocation(
                    invocationId = pendingInvId,
                    callId = "send-step2",
                    taskId = taskId,
                    cycleId = cycle2.cycleId,
                    stepId = step2.stepId,
                    toolName = "telegram_bot",
                    schemaId = "telegram_bot",
                    inputSanitized = """{"message":"Foo inspected"}""",
                    inputHash = "hash-send-step2",
                    effect = Effect.SIDE_EFFECT,
                    idempotencyKey = "key-send-step2",
                    requestedAt = tick()
                )
            )
        )
        assertEquals(
            TransitionResult.Applied,
            store.transitionTask(taskId, TaskStatus.INTERRUPTED, "process died before side effect ran", tick(), "interrupted")
        )

        val coordinator = TaskContinuationCoordinator(store)
        val result = coordinator.resume(taskId)
        assertTrue(result is TaskResumeResult.Ready)
        val continuation = (result as TaskResumeResult.Ready).continuation

        assertEquals(taskId, continuation.taskId)
        assertEquals(sessionId, continuation.sessionId)
        assertTrue(continuation.identity.resumeClaimed)

        val seed = continuation.identity.resume!!
        val step1Seed = seed.single { it.callId == "read-step1" }
        assertEquals(RunEvidenceLedger.Outcome.OK, step1Seed.outcome)

        val pendingSeed = seed.single { it.callId == "send-step2" }
        assertEquals(RunEvidenceLedger.Outcome.SKIPPED, pendingSeed.outcome)
        assertEquals("restored: CANCELLED", pendingSeed.evidence)

        val resumedSnapshot = store.snapshot(taskId)!!
        val cancelledInvocation = resumedSnapshot.invocations.single { it.invocationId == pendingInvId }
        assertEquals(InvocationStatus.CANCELLED, cancelledInvocation.status)
        assertNotNull(cancelledInvocation.completedAt)
        assertFalse(cancelledInvocation.isError)

        val schedule = TaskExecutionScheduler.schedule(resumedSnapshot.currentSteps)
        assertEquals(StepReadiness.COMPLETED, schedule.steps.first { it.step.stepId == step1.stepId }.state)
        assertEquals(StepReadiness.READY, schedule.steps.first { it.step.stepId == step2.stepId }.state)
        assertEquals(step2.stepId, schedule.next?.stepId)
        assertEquals(step2.stepId, TaskRecoveryPlanner.plan(resumedSnapshot).resumeStepId)

        val summary = coordinator.summary(taskId)!!
        assertEquals(1, summary.completedSteps)
        assertEquals(listOf("Inspect Foo.kt"), summary.completedStepDescriptions)
        assertEquals(listOf("Send summary via Telegram"), summary.openSteps)

        assertTrue(continuation.prompt.contains("Continue the existing persistent task. This is a user-authorized resume, not a new task."))
        assertTrue(continuation.prompt.contains("do not restart completed work"))
        val completedSection = continuation.prompt
            .substringAfter("Verified completed steps:\n")
            .substringBefore("Open steps")
        val openSection = continuation.prompt
            .substringAfter("Open steps (continue from the earliest dependency-ready step; do not restart completed work):\n")
            .substringBefore("Historical tool invocations")
        assertTrue(completedSection.contains("- S1: Inspect Foo.kt"))
        assertFalse(completedSection.contains("Send summary via Telegram"))
        assertTrue(openSection.contains("- S2 [PENDING]: Send summary via Telegram"))
        assertFalse(openSection.contains("S1"))
        assertFalse(openSection.contains("Inspect Foo.kt"))

        val resumedRecorder = TaskRunRecorder(
            store = store,
            taskId = continuation.taskId,
            sessionId = continuation.sessionId,
            originalRequest = continuation.originalRequest,
            parentTaskId = continuation.identity.parentTaskId,
            workerId = continuation.identity.workerId,
            acceptance = continuation.identity.acceptance,
            resumed = true,
            effectOf = { if (it.name.startsWith("read")) Effect.READ_ONLY else Effect.SIDE_EFFECT },
            redact = SensitiveObservationRedactor::redact,
            clock = ::tick,
            constraintsJson = resumedSnapshot.task.constraintsJson,
            resumeClaimed = continuation.identity.resumeClaimed
        )
        resumedRecorder.planningActive = true
        resumedRecorder.start(continuation.prompt)
        resumedRecorder.beginTurn()
        resumedRecorder.synchronize()

        val activeSnapshot = store.snapshot(taskId)!!
        assertEquals(step2.stepId, activeSnapshot.task.currentStepId)
        assertEquals(step2.stepId, activeSnapshot.cycles.last().stepId)
        assertEquals(StepStatus.COMPLETED, activeSnapshot.currentSteps.first { it.stepId == step1.stepId }.status)

        val retrySend = ToolCall("retry-send-step2", "telegram_bot", mapOf("message" to "Foo inspected"))
        resumedRecorder.requested(listOf(retrySend))
        assertEquals(RunGate.Proceed, resumedRecorder.gateRunning(retrySend))

        val runningSnapshot = store.snapshot(taskId)!!
        assertEquals(step2.stepId, runningSnapshot.invocations.last().stepId)
        assertEquals(StepStatus.COMPLETED, runningSnapshot.currentSteps.first { it.stepId == step1.stepId }.status)
        assertEquals(StepStatus.RUNNING, runningSnapshot.currentSteps.first { it.stepId == step2.stepId }.status)
    }

    @Test
    fun `recovery before resume with non-tool step 1 completion continues at step 2`() = runBlocking {
        var clock = 2_000L
        fun tick() = ++clock

        val store = InMemoryTaskStateStore()
        val taskId = "task-recover-then-resume"
        assertTrue(store.createTask(NewTask(taskId, 99L, "prepare then send", createdAt = tick())))
        assertEquals(
            TransitionResult.Applied,
            store.transitionTask(taskId, TaskStatus.RUNNING, "started", tick(), "start")
        )
        assertNotNull(
            store.appendPlanRevision(
                taskId = taskId,
                steps = listOf(
                    NewStep("S1", "Prepare message locally"),
                    NewStep("S2", "Send prepared message", dependsOnKeys = listOf("S1"))
                ),
                reason = "plan",
                at = tick(),
                eventKey = "plan"
            )
        )
        val steps = store.snapshot(taskId)!!.currentSteps
        val step1 = steps[0]
        val step2 = steps[1]

        assertEquals(
            TransitionResult.Applied,
            store.transitionStep(step1.stepId, StepStatus.RUNNING, "preparing", tick(), "s1-run")
        )
        assertEquals(
            TransitionResult.Applied,
            store.transitionStep(
                step1.stepId,
                StepStatus.COMPLETED,
                "prepared locally",
                tick(),
                "s1-done",
                StepCompletion(nonToolJustification = "message prepared without external action")
            )
        )
        val cycle = store.beginCycle(taskId, step2.stepId, tick(), "cycle-1")
        val pendingId = "$taskId/${cycle.cycleId}/pending-send"
        assertTrue(
            store.recordInvocationIntent(
                NewInvocation(
                    invocationId = pendingId,
                    callId = "pending-send",
                    taskId = taskId,
                    cycleId = cycle.cycleId,
                    stepId = step2.stepId,
                    toolName = "telegram_bot",
                    schemaId = "telegram_bot",
                    inputSanitized = "{}",
                    inputHash = "send-hash",
                    effect = Effect.SIDE_EFFECT,
                    idempotencyKey = "send-key",
                    requestedAt = tick()
                )
            )
        )

        val recovery = TaskRecovery(store, ::tick).recover(taskId)!!
        assertEquals(RecoveryDecision.SAFE_TO_RESUME, recovery.plan.decision)
        assertEquals(step2.stepId, recovery.plan.resumeStepId)
        assertEquals(InvocationStatus.CANCELLED, store.snapshot(taskId)!!.invocations.single().status)

        val ready = TaskContinuationCoordinator(store, ::tick).resume(taskId) as TaskResumeResult.Ready
        val continuation = ready.continuation
        assertEquals(RunEvidenceLedger.Outcome.SKIPPED, continuation.identity.resume!!.single().outcome)
        assertTrue(continuation.prompt.contains("- S1: Prepare message locally"))
        assertTrue(
            continuation.prompt
                .substringAfter("Open steps (continue from the earliest dependency-ready step; do not restart completed work):\n")
                .substringBefore("Historical tool invocations")
                .let { open -> open.contains("- S2 [PENDING]: Send prepared message") && !open.contains("S1") }
        )

        val resumedRecorder = TaskRunRecorder(
            store = store,
            taskId = continuation.taskId,
            sessionId = continuation.sessionId,
            originalRequest = continuation.originalRequest,
            parentTaskId = continuation.identity.parentTaskId,
            workerId = continuation.identity.workerId,
            acceptance = continuation.identity.acceptance,
            resumed = true,
            effectOf = { if (it.name.startsWith("read")) Effect.READ_ONLY else Effect.SIDE_EFFECT },
            redact = SensitiveObservationRedactor::redact,
            clock = ::tick,
            constraintsJson = store.task(taskId)!!.constraintsJson,
            resumeClaimed = continuation.identity.resumeClaimed
        )
        resumedRecorder.start(continuation.prompt)
        resumedRecorder.beginTurn()
        resumedRecorder.synchronize()

        val afterBeginTurn = store.snapshot(taskId)!!
        assertEquals(step2.stepId, afterBeginTurn.task.currentStepId)
        assertEquals(step2.stepId, afterBeginTurn.cycles.last().stepId)
        assertEquals(StepStatus.COMPLETED, afterBeginTurn.currentSteps.first().status)
    }
}
