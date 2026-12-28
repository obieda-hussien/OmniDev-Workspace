package com.omnidev.workspace.domain.taskstate

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stuck-RUNNING lock reported on 26 Dec 2026: a task stayed marked RUNNING with 0 of 1 steps done,
 * 0 successful and 0 failed, and every resume was refused with "Task is still marked RUNNING; it cannot be
 * resumed concurrently" because the app believed another run owned it.
 *
 * A run that is gone is simulated the way a process death leaves things: no lease held in this process and
 * a heartbeat older than the lease.
 */
class TaskLeaseRecoveryTest {
    private val store = InMemoryTaskStateStore()
    private var clock = 1_000L
    private fun tick() = ++clock
    private val coordinator get() = TaskContinuationCoordinator(store, ::tick)

    private val request = "افتح يوتيوب وابحث عن فيلم الافانجرز الجديد"

    private fun recorder(taskId: String, resumed: Boolean = false) = TaskRunRecorder(
        store = store, taskId = taskId, sessionId = 7L, originalRequest = request,
        parentTaskId = null, workerId = null, acceptance = emptyList(), resumed = resumed,
        effectOf = { Effect.SIDE_EFFECT }, redact = { it }, clock = ::tick,
        resumeClaimed = resumed
    )

    /** A run that started, opened its first cycle and then died: exactly the state in the report. */
    private suspend fun strandedRun(taskId: String = "t1") {
        val run = recorder(taskId)
        run.start("open YouTube and search for the new Avengers film")
        run.beginTurn()
        run.synchronize()
        // The run is gone: nothing holds its lease and nothing will write its end state.
        TaskRunLease.release(taskId)
    }

    @After fun releaseLeases() {
        listOf("t1", "t2").forEach(TaskRunLease::release)
    }

    @Test fun `a dead run leaves the task RUNNING with no live owner`() = runBlocking {
        strandedRun()
        val task = store.task("t1")!!
        assertEquals(TaskStatus.RUNNING, task.status)
        assertEquals(1, store.counts("t1").cycles)
        assertEquals(0, store.counts("t1").stepsCompleted)
        assertFalse(TaskRunLease.isLive("t1"))
    }

    @Test fun `while the lease is fresh the run is respected and resume is refused`() = runBlocking {
        strandedRun()
        val summary = coordinator.summary("t1")!!
        assertEquals(TaskStatus.RUNNING, summary.status)
        assertFalse(summary.canResume)
        assertTrue(coordinator.resume("t1") is TaskResumeResult.Rejected)
    }

    @Test fun `an expired lease is reclaimed and the task resumes`() = runBlocking {
        strandedRun()
        clock += TaskRunLease.STALE_AFTER_MS + 1

        val summary = coordinator.summary("t1")!!
        assertEquals(TaskStatus.INTERRUPTED, summary.status)
        assertTrue(summary.canResume)
        assertEquals(RecoveryDecision.SAFE_TO_RESUME, summary.decision)

        val resumed = coordinator.resume("t1")
        assertTrue(resumed is TaskResumeResult.Ready)
        assertEquals(TaskStatus.RUNNING, store.task("t1")!!.status)

        // The resumed run enters the normal pipeline and opens a new cycle: the task works again.
        val run = recorder("t1", resumed = true)
        run.start("continue the task")
        run.beginTurn()
        run.synchronize()
        assertEquals(2, store.counts("t1").cycles)
        assertEquals(TaskStatus.RUNNING, store.task("t1")!!.status)
        run.onFlowEnd()
        assertEquals(TaskStatus.INTERRUPTED, store.task("t1")!!.status)
    }

    @Test fun `resuming straight from a stale screen recovers the task and says so`() = runBlocking {
        strandedRun()
        clock += TaskRunLease.STALE_AFTER_MS + 1

        // No summary was read first: the claim itself has to notice that nothing holds the task.
        val resumed = coordinator.resume("t1")
        assertTrue(resumed is TaskResumeResult.Ready)
        assertTrue((resumed as TaskResumeResult.Ready).continuation.recoveredAbandonedRun)
        assertEquals(TaskStatus.RUNNING, store.task("t1")!!.status)
    }

    @Test fun `a live run in this process is never reclaimed, however old its heartbeat`() = runBlocking {
        val run = recorder("t2")
        run.start("open YouTube and search for the new Avengers film")
        run.beginTurn()
        run.synchronize()
        assertTrue(TaskRunLease.isLive("t2"))

        val farFuture = clock + TaskRunLease.STALE_AFTER_MS * 100
        TaskRecoveryBootstrap.reconcileAbandoned(store, now = farFuture)
        assertEquals(TaskStatus.RUNNING, store.task("t2")!!.status)
        assertTrue(coordinator.resume("t2") is TaskResumeResult.Rejected)

        // When the run really ends it hands the task back, and only then is recovery allowed to touch it.
        run.onFlowEnd()
        assertFalse(TaskRunLease.isLive("t2"))
        assertEquals(TaskStatus.INTERRUPTED, store.task("t2")!!.status)
    }

    @Test fun `a stuck task can be cancelled from the recovery screen`() = runBlocking {
        strandedRun()
        assertTrue(coordinator.summary("t1")!!.canCancel)

        assertEquals(TransitionResult.Applied, coordinator.cancel("t1"))

        val task = store.task("t1")!!
        assertEquals(TaskStatus.CANCELLED, task.status)
        val snapshot = store.snapshot("t1")!!
        assertTrue(snapshot.cycles.all { it.endedAt != null })
        assertTrue(snapshot.currentSteps.none { !it.status.terminal && it.status == StepStatus.RUNNING })
        assertFalse(coordinator.summary("t1")!!.canCancel)
        assertTrue(coordinator.resume("t1") is TaskResumeResult.Rejected)
        assertNotNull(store.events("t1", 100, 0).firstOrNull { it.eventKey.startsWith("cancel:") })
    }

    @Test fun `a live run is not offered the cancel button and cannot be cancelled`() = runBlocking {
        val run = recorder("t3")
        run.start("open YouTube and search for the new Avengers film")
        run.beginTurn()
        run.synchronize()
        assertTrue(TaskRunLease.isLive("t3"))

        // Cancelling a live run would record CANCELLED while the work carried on, and CANCELLED has no
        // outgoing transitions, so the result could never be recorded. The screen must not offer it and
        // the store must refuse it.
        assertFalse("A live run must not offer Cancel", coordinator.summary("t3")!!.canCancel)
        val refused = coordinator.cancel("t3")
        assertTrue("A live run must refuse Cancel: $refused", refused is TransitionResult.Rejected)
        assertEquals(TaskStatus.RUNNING, store.task("t3")!!.status)

        // Once the run has ended the same task can be cancelled.
        run.onFlowEnd()
        assertTrue(coordinator.summary("t3")!!.canCancel)
        assertEquals(TransitionResult.Applied, coordinator.cancel("t3"))
        assertEquals(TaskStatus.CANCELLED, store.task("t3")!!.status)
    }

    @Test fun `the store refuses a cancellation while the run still holds the task`() = runBlocking {
        val run = recorder("t2")
        run.start("open YouTube and search for the new Avengers film")
        run.beginTurn()
        run.synchronize()
        assertTrue(TaskRunLease.isLive("t2"))

        // The screen's check and the write are two steps, so a run can take the lease between them. The
        // refusal therefore has to live in the block that writes, not only in front of it.
        val refused = store.cancelTask("t2", tick(), "cancel:direct")
        assertTrue("the store must refuse a live task: $refused", refused is TransitionResult.Rejected)
        assertEquals(TaskStatus.RUNNING, store.task("t2")!!.status)
        assertTrue(TaskRunLease.isLive("t2"))

        // The run still owns the task and ends it itself.
        run.onFlowEnd()
        assertEquals(TaskStatus.INTERRUPTED, store.task("t2")!!.status)
    }

    @Test fun `a run that starts after the cancel does not bring the task back`() = runBlocking {
        strandedRun()
        assertEquals(TransitionResult.Applied, coordinator.cancel("t1"))
        assertEquals(TaskStatus.CANCELLED, store.task("t1")!!.status)

        // A run starting after the task ended cannot move it back: its RUNNING transition is refused, it
        // holds no lease afterwards, and it opens no invocation it could execute a side effect under.
        val run = recorder("t1")
        run.start("open YouTube and search for the new Avengers film")
        run.beginTurn()
        run.synchronize()
        assertEquals(TaskStatus.CANCELLED, store.task("t1")!!.status)
        assertFalse(TaskRunLease.isLive("t1"))
    }
}
