package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.domain.taskstate.TaskRunRecorder

/**
 * The same call failing the same way twice is not a second attempt.
 *
 * A run that repeated one failing call used to buy a fresh replan every turn - a new invocation id made
 * every failure look like new information - and spent its whole request ceiling two requests at a time.
 * A changed route is a different identity and gets its own chance: only an identical call, failing
 * identically, counts as the repeat.
 *
 * This lives outside the pipeline's iteration lambda on purpose: that lambda is close to the JVM's
 * method-size limit and the build fails when it grows.
 */
internal object RepeatFailure {
    /** What the turn tried and how it failed, by identity: the tool, its arguments, and the failure class. */
    data class Seen(val tool: String, val why: String, val signature: String)

    /**
     * The first failure of this turn that actually ran, or null when nothing failed, the tool called its
     * failure retryable, or the call never ran at all. A call refused before dispatch already has its own
     * guided recovery, and counting it here would cut that recovery short.
     */
    fun seen(calls: List<ToolCall>, results: List<ToolExecutionResult>): Seen? {
        if (results.any { it.isError && it.retryable }) return null
        // A batch that also did something useful made progress: its results still belong to the model
        // before anything is decided, so only a batch that achieved nothing can be the repeat.
        if (results.any { !it.isError }) return null
        val index = results.indexOfFirst { it.isError && it.classification !in TaskRunRecorder.NEVER_RAN }
        if (index < 0) return null
        val result = results[index]
        val call = calls.getOrNull(index)
        val tool = call?.name?.takeIf { it.isNotBlank() } ?: "the tool"
        val why = result.classification?.takeIf { it.isNotBlank() } ?: result.output.take(80)
        val arguments = call?.arguments?.toSortedMap()?.toString().orEmpty()
        return Seen(tool, why.replace('_', ' ').take(160), "$tool|$arguments|$why")
    }

    /** Records this turn with [guard] and answers with the failure when it is the repeat that ends the run. */
    fun repeat(guard: RepeatFailureGuard, calls: List<ToolCall>, results: List<ToolExecutionResult>): Seen? {
        val seen = seen(calls, results)
        return seen?.takeIf { guard.observe(it.signature) }
    }

    /** The ending: what it tried, that it tried it twice, and that nothing after it was attempted. */
    fun ending(seen: Seen): AgentEvent.Error {
        val sentence = "Stopped because ${seen.tool} failed the same way twice" +
            (if (seen.why.isBlank()) "" else " (${seen.why})") +
            ". Nothing after this point was attempted."
        return AgentEvent.Error(
            sentence,
            TerminalOutcome(
                kind = TerminalOutcome.Kind.TOOL_FAILURE,
                sentence = sentence,
                subject = seen.tool,
                detail = seen.why.takeIf { it.isNotBlank() }
            )
        )
    }
}
