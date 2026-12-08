package com.omnidev.workspace.taskstate.persistence

import android.os.Process
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.omnidev.workspace.data.db.OmniDevDatabase
import com.omnidev.workspace.data.repository.roomTaskStateStore
import com.omnidev.workspace.domain.taskstate.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Invoked twice by run-resume-process-death.sh with an actual process kill between phases. */
class ResumeAfterKillTest {
    @Test fun resumeUnstartedSend() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = "resume_after_kill_test.db"
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().containsKey("phase"))
        val seed = InstrumentationRegistry.getArguments().getString("phase") == "seed"
        if (seed) context.deleteDatabase(file)
        val db = Room.databaseBuilder(context, OmniDevDatabase::class.java, file).build()
        val store = roomTaskStateStore(db)
        if (seed) {
            store.createTask(NewTask("resume", null, "prepare then send", createdAt = 1))
            store.transitionTask("resume", TaskStatus.RUNNING, "start", 2, "start")
            store.appendPlanRevision("resume", listOf(NewStep("prepare", "prepare"), NewStep("send", "send")), "plan", 3, "plan")
            val first = store.snapshot("resume")!!.currentSteps.first()
            store.transitionStep(first.stepId, StepStatus.RUNNING, "prepare", 4, "prepare")
            assertEquals(TransitionResult.Applied, store.transitionStep(first.stepId, StepStatus.COMPLETED,
                "prepared locally", 5, "prepared", StepCompletion(nonToolJustification = "message prepared without external action")))
            val next = store.snapshot("resume")!!.currentSteps.last()
            val cycle = store.beginCycle("resume", next.stepId, 6, "cycle")
            store.recordInvocationIntent(NewInvocation("pending", "pending", "resume", cycle.cycleId, next.stepId,
                "telegram_bot", "telegram_bot", "{}", "send-hash", Effect.SIDE_EFFECT, "send-key", requestedAt = 7))
            context.getFileStreamPath("resume-kill-ready").writeText(Process.myPid().toString())
            // Keep the process alive until the host kills it. Do not close Room or call flow cleanup.
            Thread.sleep(120_000)
            error("Host did not kill the seeded process")
        } else {
            try {
                val oldPid = context.getFileStreamPath("resume-kill-ready").readText().toInt()
                assertNotEquals(oldPid, Process.myPid())
                val outcome = TaskRecovery(store) { 10L }.recover("resume")!!
                val snapshot = store.snapshot("resume")!!
                assertEquals(StepStatus.COMPLETED, snapshot.currentSteps.first().status)
                assertEquals(snapshot.currentSteps.last().stepId, outcome.plan.resumeStepId)
                assertTrue(outcome.plan.needsReconciliation.isEmpty())
                assertEquals(InvocationStatus.CANCELLED, snapshot.invocations.single().status)
                val cycle = store.beginCycle("resume", outcome.plan.resumeStepId, 11, "resume-cycle")
                store.recordInvocationIntent(NewInvocation("retry", "retry", "resume", cycle.cycleId, outcome.plan.resumeStepId,
                    "telegram_bot", "telegram_bot", "{}", "send-hash", Effect.SIDE_EFFECT, "send-key", requestedAt = 12))
                assertEquals(TransitionResult.Applied, store.transitionInvocation("retry", InvocationStatus.RUNNING,
                    InvocationPatch(), 13, "execute"))
                store.transitionInvocation("retry", InvocationStatus.SUCCEEDED,
                    InvocationPatch(resultSummary = "fake transport receipt", isError = false), 14, "receipt")
                assertEquals(1, store.snapshot("resume")!!.invocations.count { it.status == InvocationStatus.SUCCEEDED })
            } finally {
                db.close()
                context.deleteDatabase(file)
                context.getFileStreamPath("resume-kill-ready").delete()
            }
        }
    }
}
