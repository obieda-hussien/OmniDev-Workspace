package com.omnidev.workspace.data.autopilot

/**
 * When an unattended run takes the build repair path, decided from the user's own armed task text.
 *
 * Strict in both directions: the task has to name a build fix in explicit words and name the
 * project directory. A task that only mentions the word build keeps the normal path, and a task
 * that asks for a build fix without naming a directory is recorded as skipped rather than guessed.
 */
internal object BuildRepairTrigger {

    const val REASON_NO_DIRECTORY = "no_target_directory"

    /** Wording that asks for a repair. Any of these, and only these, opens the path. */
    private val PHRASES = listOf(
        "fix the build",
        "fix the build error",
        "fix the build errors",
        "fix build errors",
        "repair the build",
        "make the build pass",
        "make the build compile",
        "make it compile",
        "fix the compile error",
        "fix the compile errors",
        "fix the compilation error",
        "fix the compilation errors",
        "auto-heal the build",
        "auto heal the build",
        "auto-heal build",
        "auto heal build",
    )

    private val WHITESPACE = Regex("\\s+")
    private val TRIM = charArrayOf('"', '\'', '`', ',', '.', ';', ':', ')', ']', '>', '(', '[')

    sealed interface Decision {
        /** Both halves were there: this phrase, and this directory. */
        data class Repair(val phrase: String, val directory: String) : Decision

        /** A repair was asked for without a directory, so the run keeps today's behaviour. */
        data class Skipped(val reason: String) : Decision

        /** The task did not ask for a build fix at all. */
        data object NotRequested : Decision
    }

    fun decide(taskPrompt: String): Decision {
        if (taskPrompt.isBlank()) return Decision.NotRequested
        val normalized = taskPrompt.lowercase().replace(WHITESPACE, " ")
        val phrase = PHRASES.firstOrNull { normalized.contains(it) } ?: return Decision.NotRequested
        val directory = directoryIn(taskPrompt) ?: return Decision.Skipped(REASON_NO_DIRECTORY)
        return Decision.Repair(phrase, directory)
    }

    /** The first absolute path in the task. Anything else is not a directory we will build in. */
    private fun directoryIn(prompt: String): String? = prompt
        .split(WHITESPACE)
        .map { it.trim(*TRIM) }
        .firstOrNull { candidate ->
            candidate.length > 1 &&
                candidate.startsWith("/") &&
                !candidate.contains("..") &&
                candidate.none { it.isWhitespace() }
        }
}
