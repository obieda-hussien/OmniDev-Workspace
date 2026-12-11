package com.omnidev.workspace.domain.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildRepairLoopTest {

    private class FakeEvidence(private val attempts: Int = 0) : BuildLoopEvidence {
        var recordedAttempts = 0
        var recordedResult: String? = null
        override fun completedAttempts(token: String): Int = attempts
        override fun recordAttempt(token: String, attempt: Int, errors: String) {
            recordedAttempts = maxOf(recordedAttempts, attempt)
        }
        override fun recordResult(token: String, result: String) {
            recordedResult = result
        }
    }

    @Test
    fun aCompileErrorIsFixedAndTheNextBuildFinishes() = runTest {
        val outputs = ArrayDeque(
            listOf(
                false to "> Task :app:compileDebugKotlin FAILED\nBUILD FAILED\ne: file.kt:3 unresolved reference",
                false to "BUILD SUCCESSFUL in 42s"
            )
        )
        var builds = 0
        var fixes = 0
        val loop = BuildRepairLoop(
            runBuild = { builds++; outputs.removeFirst() },
            fix = { _, errors ->
                fixes++
                assertTrue("the fix must see the compiler error", errors.contains("unresolved reference"))
                true
            }
        )

        val result = loop.run()

        assertTrue("expected success, got $result", result is BuildRepairResult.Succeeded)
        assertEquals(2, (result as BuildRepairResult.Succeeded).attempt)
        assertEquals(2, builds)
        assertEquals(1, fixes)
    }

    @Test
    fun anExhaustedLoopReportsFailureInsteadOfHanging() = runTest {
        var builds = 0
        val loop = BuildRepairLoop(
            maxAttempts = 5,
            runBuild = { builds++; false to "BUILD FAILED\ne: still broken" },
            fix = { _, _ -> true }
        )

        val result = loop.run()

        assertTrue("expected exhaustion, got $result", result is BuildRepairResult.Exhausted)
        assertEquals(5, (result as BuildRepairResult.Exhausted).attempts)
        assertEquals("the loop must stop at the cap", 5, builds)
        assertTrue(result.errors.contains("still broken"))
    }

    @Test
    fun aCommandThatCannotRunStopsTheLoop() = runTest {
        var builds = 0
        var fixes = 0
        val evidence = FakeEvidence()
        val loop = BuildRepairLoop(
            runBuild = { builds++; true to "" },
            fix = { _, _ -> fixes++; true },
            token = "run-1",
            evidence = evidence
        )

        val result = loop.run()

        assertTrue("expected a stop, got $result", result is BuildRepairResult.Stopped)
        assertEquals(1, builds)
        assertEquals("nothing is worth patching when the build never ran", 0, fixes)
        assertTrue(evidence.recordedResult.orEmpty().startsWith("stopped"))
    }

    @Test
    fun aResumedRunStartsAfterTheAttemptsAlreadySpent() = runTest {
        var builds = 0
        val evidence = FakeEvidence(attempts = 2)
        val loop = BuildRepairLoop(
            runBuild = { builds++; false to "BUILD SUCCESSFUL" },
            fix = { _, _ -> true },
            token = "run-1",
            evidence = evidence
        )

        val result = loop.run()

        assertEquals("must continue at attempt 3", 3, (result as BuildRepairResult.Succeeded).attempt)
        assertEquals("must not repeat the spent attempts", 1, builds)
    }

    @Test
    fun aCompilerFailureReportedAsAToolErrorIsStillRepaired() = runTest {
        // The terminal reports a nonzero build as a tool error; that must not stop the loop.
        val outputs = ArrayDeque(
            listOf(
                true to "> Task :app:compileDebugKotlin FAILED\nBUILD FAILED\ne: file.kt:3 unresolved reference",
                true to "BUILD SUCCESSFUL in 40s"
            )
        )
        var fixes = 0
        val loop = BuildRepairLoop(
            runBuild = { outputs.removeFirst() },
            fix = { _, _ -> fixes++; true }
        )

        val result = loop.run()

        assertTrue("expected success, got $result", result is BuildRepairResult.Succeeded)
        assertEquals(2, (result as BuildRepairResult.Succeeded).attempt)
        assertEquals(1, fixes)
    }
}
