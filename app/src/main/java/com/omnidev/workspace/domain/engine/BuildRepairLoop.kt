package com.omnidev.workspace.domain.engine

/** What one build attempt told us. */
internal sealed interface BuildAttemptResult {
    data class Finished(val output: String) : BuildAttemptResult
    data class CompileError(val errors: String) : BuildAttemptResult
    data class CouldNotRun(val reason: String) : BuildAttemptResult
}

/**
 * Reads one build attempt. Only a real compile failure is worth a repair attempt: a command that
 * never ran, or one that reported no build result at all, is stopped on rather than retried, so the
 * loop does not burn its attempts on something the agent cannot patch.
 */
internal fun classifyBuildAttempt(toolReportedError: Boolean, output: String): BuildAttemptResult {
    // A failing build exits nonzero and the terminal reports that as a tool error, so the text
    // decides first: a compiler failure is exactly what the loop is for, not a reason to stop.
    if (output.contains("BUILD SUCCESSFUL")) return BuildAttemptResult.Finished(output)
    if (BUILD_ERROR_MARKERS.any { output.contains(it) }) return BuildAttemptResult.CompileError(output)
    return if (toolReportedError) BuildAttemptResult.CouldNotRun("the build command could not run")
    else BuildAttemptResult.CouldNotRun("the command did not report a build result")
}

private val BUILD_ERROR_MARKERS = listOf(
    "BUILD FAILED",
    "Execution failed for task",
    "e: ",
    "error:",
)

internal sealed interface BuildRepairResult {
    data class Succeeded(val attempt: Int, val output: String) : BuildRepairResult
    data class Exhausted(val attempts: Int, val errors: String) : BuildRepairResult
    data class Stopped(val attempt: Int, val reason: String) : BuildRepairResult
}

/** Attempts already spent on a run, so a resumed run does not repeat them. */
internal interface BuildLoopEvidence {
    fun completedAttempts(token: String): Int
    fun recordAttempt(token: String, attempt: Int, errors: String)
    fun recordResult(token: String, result: String)

    /** The last result written for [token], so a run that ends can say how it ended. */
    fun result(token: String): String? = null
}

/**
 * Build, read the error, let the agent patch, retry, at most [maxAttempts] times.
 *
 * The loop stops on the first result that is not a compile error, and it starts from the attempts
 * already recorded for [token], so a run that was interrupted resumes instead of starting over.
 */
internal class BuildRepairLoop(
    private val maxAttempts: Int = MAX_ATTEMPTS,
    private val runBuild: suspend () -> Pair<Boolean, String>,
    private val fix: suspend (attempt: Int, errors: String) -> Boolean,
    private val token: String = "",
    private val evidence: BuildLoopEvidence? = null,
    private val onAttempt: suspend (Int) -> Unit = {},
    private val onBuildFailed: suspend (Int, String) -> Unit = { _, _ -> },
    private val onFixApplied: suspend (Int) -> Unit = {},
    private val onFixFailed: suspend (Int, String) -> Unit = { _, _ -> },
) {
    companion object {
        const val MAX_ATTEMPTS = 5
    }

    suspend fun run(): BuildRepairResult {
        val alreadyDone = evidence?.completedAttempts(token) ?: 0
        var attempt = alreadyDone
        var lastErrors = ""
        while (attempt < maxAttempts) {
            attempt += 1
            onAttempt(attempt)
            val (couldNotRun, output) = runBuild()
            when (val result = classifyBuildAttempt(couldNotRun, output)) {
                is BuildAttemptResult.Finished -> {
                    evidence?.recordResult(token, "succeeded")
                    return BuildRepairResult.Succeeded(attempt, result.output)
                }
                is BuildAttemptResult.CouldNotRun -> {
                    evidence?.recordResult(token, "stopped: ${result.reason}")
                    return BuildRepairResult.Stopped(attempt, result.reason)
                }
                is BuildAttemptResult.CompileError -> {
                    lastErrors = result.errors
                    onBuildFailed(attempt, lastErrors)
                    evidence?.recordAttempt(token, attempt, lastErrors)
                }
            }
            if (attempt >= maxAttempts) break
            if (fix(attempt, lastErrors)) {
                onFixApplied(attempt)
            } else {
                onFixFailed(attempt, "the fix attempt did not complete")
            }
        }
        evidence?.recordResult(token, "exhausted after $attempt attempt(s)")
        return BuildRepairResult.Exhausted(attempt, lastErrors)
    }
}
