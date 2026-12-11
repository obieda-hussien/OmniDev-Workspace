package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.domain.engine.AutoHealBuildUseCase.BuildEvent
import com.omnidev.workspace.domain.engine.BuildLoopEvidence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadlessBuildRepairTest {

    private class FakeEvidence(var recorded: String? = null) : BuildLoopEvidence {
        override fun completedAttempts(token: String): Int = 0
        override fun recordAttempt(token: String, attempt: Int, errors: String) = Unit
        override fun recordResult(token: String, result: String) { recorded = result }
        override fun result(token: String): String? = recorded
    }

    private fun repair(evidence: FakeEvidence?, events: List<BuildEvent>) = HeadlessBuildRepair(
        events = { _, _, _ -> flow { events.forEach { emit(it) } } },
        evidence = evidence,
    )

    @Test fun aCompileErrorThatGetsFixedEndsTheRunAsCompleted() = runBlocking {
        val evidence = FakeEvidence()
        val outcome = repair(
            evidence,
            listOf(
                BuildEvent.BuildAttempt(1, 5),
                BuildEvent.BuildFailed(1, "e: unresolved reference: foo"),
                BuildEvent.FixAttempt(1),
                BuildEvent.FixApplied(1, "patched Foo.kt"),
                BuildEvent.BuildAttempt(2, 5),
                BuildEvent.BuildSuccess(2, "BUILD SUCCESSFUL in 12s"),
            )
        ).run(token = "run-a", scope = "/tmp/project", command = "./gradlew assembleDebug")

        assertEquals(BuildRepairOutcome.Succeeded(2, "BUILD SUCCESSFUL in 12s"), outcome)
        assertEquals("completed", outcome.state)
        assertEquals("Build passed after 2 attempt(s).", outcome.summary())
    }

    @Test fun aSpentBudgetEndsTheRunAsFailedInsteadOfHanging() = runBlocking {
        val evidence = FakeEvidence(recorded = "exhausted after 5 attempt(s)")
        val outcome = repair(
            evidence,
            (1..5).flatMap { attempt ->
                listOf(
                    BuildEvent.BuildAttempt(attempt, 5),
                    BuildEvent.BuildFailed(attempt, "e: still broken"),
                )
            } + BuildEvent.LoopExhausted(5)
        ).run(token = "run-b", scope = "/tmp/project", command = "./gradlew assembleDebug")

        assertEquals(5, (outcome as BuildRepairOutcome.Exhausted).attempts)
        assertEquals("failed", outcome.state)
        assertTrue(outcome.summary().startsWith("Build still failing after 5 attempt(s)"))
    }

    @Test fun aStopIsReportedAsAStopNotAsASpentBudget() = runBlocking {
        val evidence = FakeEvidence(recorded = "stopped: the build command could not run")
        val outcome = repair(
            evidence,
            listOf(
                BuildEvent.BuildAttempt(1, 5),
                BuildEvent.BuildFailed(1, "the build command could not run"),
                BuildEvent.LoopExhausted(1),
            )
        ).run(token = "run-c", scope = "/tmp/project", command = "./gradlew assembleDebug")

        assertEquals(BuildRepairOutcome.Stopped(1, "the build command could not run"), outcome)
        assertEquals("failed", outcome.state)
    }
}
