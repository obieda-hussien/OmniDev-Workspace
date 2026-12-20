package com.omnidev.workspace.taskstate.persistence

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.omnidev.workspace.data.db.LegacyDatabaseFixture
import com.omnidev.workspace.data.db.OmniDevDatabase
import com.omnidev.workspace.data.repository.roomTaskStateStore
import com.omnidev.workspace.domain.planning.*
import com.omnidev.workspace.domain.taskstate.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class StructuredPlanRoomTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun plan() = StructuredPlan("Read source", "Read the source before its dependency", emptyList(), listOf(
        PlannedStep("S1", "Read first source", emptyList(), "Source text", "Read it", StepPolicy(listOf("CORE"))),
        PlannedStep("S2", "Read second source", listOf("S1"), "Dependent source", "Read dependency", StepPolicy(listOf("CORE")))
    ))
    private suspend fun scenario(store: TaskStateStore): TaskSnapshot {
        store.createTask(NewTask("task", 7, "original request", createdAt = 1))
        store.transitionTask("task", TaskStatus.RUNNING, "start", 2, "start")
        val p = plan()
        store.appendPlanRevision("task", p.steps.map { it.newStep() }, "initial", 3, "plan", PlanCodec.metadata(p, "Read source"), 0)
        val first = store.snapshot("task")!!.currentSteps.first()
        val cycle = store.beginCycle("task", first.stepId, 4, "cycle")
        store.recordInvocationIntent(NewInvocation("i1", "c1", "task", cycle.cycleId, first.stepId, "read_file", "schema", "{\"path\":\"/tmp/source.kt\"}", "h", Effect.READ_ONLY, "k", requestedAt = 5))
        store.transitionInvocation("i1", InvocationStatus.RUNNING, InvocationPatch(), 6, "run")
        store.transitionInvocation("i1", InvocationStatus.SUCCEEDED, InvocationPatch(resultSummary = "class Source"), 7, "result")
        assertEquals(TransitionResult.Applied, store.transitionStep(first.stepId, StepStatus.COMPLETED, "checked", 8, "step", StepCompletion(listOf("i1"))))
        val changed = p.copy(summary = "New information", steps = p.steps + PlannedStep("S3", "Read final source", listOf("S2"), "Final text", "Read final", StepPolicy(listOf("CORE"))))
        store.appendPlanRevision("task", changed.steps.map { it.newStep() }, "discovery", 9, "plan2", PlanCodec.metadata(changed, "Read source"), 1)
        return store.snapshot("task")!!
    }
    @Test fun roomAndMemoryHaveIdenticalPlanningAndProofBehavior() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, OmniDevDatabase::class.java).build()
        try {
            val expected = scenario(InMemoryTaskStateStore())
            val actual = scenario(roomTaskStateStore(db))
            assertEquals(expected, actual)
            assertEquals("S2", TaskExecutionScheduler.schedule(actual.currentSteps).next!!.key)
        } finally { db.close() }
    }
    @Test fun revisionAndSchedulerSurviveReopeningAndV18Upgrade() = runBlocking {
        val name = "p3-upgrade-test.db"
        val legacyName = "p3-upgrade-v18.db"
        context.deleteDatabase(name)
        var db = Room.databaseBuilder(context, OmniDevDatabase::class.java, name).build()
        val expected = scenario(roomTaskStateStore(db))
        db.close()
        db = Room.databaseBuilder(context, OmniDevDatabase::class.java, name).build()
        val reopened = roomTaskStateStore(db).snapshot("task")!!
        assertEquals(expected, reopened)
        val metadata = checkNotNull(PlanCodec.metadata(reopened.latestPlan!!.metadataJson))
        val restored = PlanCodec.restore(metadata, reopened.currentSteps)
        assertEquals(plan().objective, restored.objective)
        assertEquals(listOf("S1", "S2", "S3"), restored.steps.map { it.key })
        db.close()

        // A real v18 database: agent_task_plans has no metadataJson column yet. The rows are the ones the
        // production store just wrote, copied in with the columns the v18 table actually has.
        LegacyDatabaseFixture.create(context, legacyName, 18)
        LegacyDatabaseFixture.copyFrom(context, legacyName, name, listOf(
            "INSERT INTO agent_tasks SELECT * FROM fixture_source.agent_tasks",
            "INSERT INTO agent_task_plans (planId, taskId, revision, reason, createdAt, supersededAt) SELECT planId, taskId, revision, reason, createdAt, supersededAt FROM fixture_source.agent_task_plans",
            "INSERT INTO agent_task_steps SELECT * FROM fixture_source.agent_task_steps",
            "INSERT INTO agent_task_cycles SELECT * FROM fixture_source.agent_task_cycles",
            "INSERT INTO agent_task_invocations SELECT * FROM fixture_source.agent_task_invocations",
            "INSERT INTO agent_task_events SELECT * FROM fixture_source.agent_task_events"
        ))
        db = Room.databaseBuilder(context, OmniDevDatabase::class.java, legacyName).addMigrations(*OmniDevDatabase.ALL_MIGRATIONS).build()
        try {
            val migrated = roomTaskStateStore(db).snapshot("task")!!
            assertEquals(expected.task.originalRequest, migrated.task.originalRequest)
            assertEquals(expected.invocations, migrated.invocations)
            assertTrue(migrated.plans.all { it.metadataJson == "" })
            assertEquals(expected.currentSteps, migrated.currentSteps)
            assertEquals("S2", TaskExecutionScheduler.schedule(migrated.currentSteps).next!!.key)
        } finally { db.close(); context.deleteDatabase(legacyName); context.deleteDatabase(name) }
    }
    @Test fun interruptedCycleRestoresItsStepAndResumeAdvancesOnlyTheCycle() = runBlocking {
        val name = "p3-cycle-restart.db"
        context.deleteDatabase(name)
        var db = Room.databaseBuilder(context, OmniDevDatabase::class.java, name).build()
        try {
            val store = roomTaskStateStore(db)
            store.createTask(NewTask("task", 7, "Read source", createdAt = 1))
            store.transitionTask("task", TaskStatus.RUNNING, "start", 2, "start")
            val p = plan()
            store.appendPlanRevision("task", p.steps.map { it.newStep() }, "initial", 3, "plan", PlanCodec.metadata(p, "Read source"), 0)
            val active = store.snapshot("task")!!.currentSteps.first()
            val cycle = store.beginCycle("task", active.stepId, 4, "cycle")
            store.transitionStep(active.stepId, StepStatus.RUNNING, "read started", 5, "step-running")
            store.recordInvocationIntent(NewInvocation("interrupted-read", "read", "task", cycle.cycleId, active.stepId,
                "read_file", "schema", "{}", "h", Effect.READ_ONLY, "k", requestedAt = 6))
            store.transitionInvocation("interrupted-read", InvocationStatus.RUNNING, InvocationPatch(), 7, "running")
            db.close()
            db = Room.databaseBuilder(context, OmniDevDatabase::class.java, name).build()
            val reopened = roomTaskStateStore(db)
            assertEquals(active.stepId, reopened.task("task")!!.currentStepId)
            TaskRecovery(reopened).recover("task")
            assertEquals(InvocationStatus.INTERRUPTED, reopened.invocation("interrupted-read")!!.status)
            val claim = reopened.claimForResume("task", 10, "resume") as TaskResumeClaimResult.Claimed
            assertEquals(1, claim.claim.snapshot.task.planRevision)
            val next = TaskExecutionScheduler.schedule(claim.claim.snapshot.currentSteps).next!!
            assertEquals(active.stepId, next.stepId)
            val continued = reopened.beginCycle("task", next.stepId, 11, "continued")
            assertEquals(2, continued.seq)
            assertEquals(next.stepId, continued.stepId)
            assertEquals(1, reopened.snapshot("task")!!.plans.size)
            assertEquals(1, reopened.snapshot("task")!!.invocations.size)
        } finally { db.close(); context.deleteDatabase(name) }
    }

}
