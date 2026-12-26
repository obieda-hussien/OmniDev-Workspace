package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.domain.engine.completion.CompletionReport
import com.omnidev.workspace.domain.engine.completion.FinishStatus
import kotlinx.serialization.Serializable

/**
 * What one run cost, in numbers a person can check: how many model calls it took, what they carried,
 * the largest of them, how long it ran, and how it ended.
 *
 * The console that used to show this is a debug build only, so a release build had no way to say
 * anything about a run's weight. This travels with the message it produced and is shown under it in
 * every build.
 *
 * The numbers are the runtime's own: a call is counted where its response comes back, the tokens are
 * the provider's totals for those calls, and the ending is the finish report's verdict. When the
 * provider did not report usage and the runtime fell back to its estimator, [estimated] is true and
 * the row says so with a tilde instead of presenting an estimate as a measurement. A resumed run
 * reports its own segment, and says so, because the counter starts again when it resumes.
 */
@Serializable
data class RunDetails(
    val calls: Int,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val maxCallTokens: Int = 0,
    val elapsedMs: Long = 0,
    val ending: String = "",
    val estimated: Boolean = false,
    val resumed: Boolean = false
) {
    val tokens: Int get() = inputTokens + outputTokens

    fun render(): String = buildString {
        fun part(text: String) {
            if (isNotEmpty()) append(" · ")
            append(text)
        }
        // A run that made no model call says nothing about calls. "0 model calls" would read as a
        // measured fact about a run that had none to make, which is not the same thing.
        if (calls > 0) {
            part(calls.toString() + if (calls == 1) " model call" else " model calls")
            if (resumed) append(" (resumed segment)")
        }
        if (tokens > 0) {
            val mark = if (estimated) "~" else ""
            part("$mark${thousands(inputTokens)} in / $mark${thousands(outputTokens)} out")
            if (maxCallTokens > 0) part("max call " + thousands(maxCallTokens))
        }
        if (elapsedMs > 0) part(duration())
        if (ending.isNotBlank()) part(ending)
    }

    private fun duration(): String {
        val seconds = (elapsedMs + 999) / 1_000
        if (seconds < 60) return "${seconds}s"
        val minutes = seconds / 60
        val rest = seconds % 60
        return if (rest == 0L) "${minutes}m" else "${minutes}m ${rest}s"
    }

    private fun thousands(value: Int): String {
        val digits = value.toString()
        val out = StringBuilder()
        digits.forEachIndexed { index, c ->
            if (index > 0 && (digits.length - index) % 3 == 0) out.append(',')
            out.append(c)
        }
        return out.toString()
    }

    companion object {
        /**
         * The ending is only stated when the runtime has one. A run with no finish report was never
         * bound by the finish protocol, so claiming anything about it here would be an invention.
         */
        fun endingOf(report: CompletionReport?, protocolOnly: Boolean): String = when {
            protocolOnly -> "no answer produced"
            report == null -> ""
            report.status == FinishStatus.COMPLETED && report.verified -> "completed"
            report.status == FinishStatus.COMPLETED -> "completed, unverified"
            else -> report.status.wire.replace('_', ' ')
        }
    }
}

/**
 * Accumulates one run's model calls as they return. Kept separate from the ViewModel so the numbers
 * the row shows can be tested without a UI, a provider or a clock.
 */
class RunTotals {
    private var calls = 0
    private var input = 0
    private var output = 0
    private var maxCall = 0
    private var estimated = false

    fun reset() {
        calls = 0
        input = 0
        output = 0
        maxCall = 0
        estimated = false
    }

    fun add(inputTokens: Int, outputTokens: Int, estimated: Boolean) {
        calls++
        input += inputTokens.coerceAtLeast(0)
        output += outputTokens.coerceAtLeast(0)
        maxCall = maxOf(maxCall, inputTokens.coerceAtLeast(0) + outputTokens.coerceAtLeast(0))
        this.estimated = this.estimated || estimated
    }

    fun details(elapsedMs: Long, ending: String, resumed: Boolean): RunDetails = RunDetails(
        calls = calls,
        inputTokens = input,
        outputTokens = output,
        maxCallTokens = maxCall,
        elapsedMs = elapsedMs.coerceAtLeast(0L),
        ending = ending,
        estimated = estimated,
        resumed = resumed
    )
}
