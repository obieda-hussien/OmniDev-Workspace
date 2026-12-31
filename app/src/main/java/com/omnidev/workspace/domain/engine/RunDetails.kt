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
    /**
     * Provider requests the run made, which is not [calls]: a retried attempt, a compaction, the plan
     * and the critic are requests that do not each land as a returned call. Zero means the run kept no
     * count, and the row falls back to [calls].
     */
    val requests: Int = 0,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val maxCallTokens: Int = 0,
    val elapsedMs: Long = 0,
    val ending: String = "",
    val estimated: Boolean = false,
    val resumed: Boolean = false,
    /**
     * The runtime answered this turn itself: it resolved the command and performed it without asking
     * a model. Zero calls here is a design, not a run that kept no count.
     */
    val localOnly: Boolean = false,
    /** The answer was published without its fact-check because the ceiling refused the critic. */
    val factCheckSkipped: Boolean = false,
    /**
     * The run could not record everything it did, so these counts are a floor, not a fact. Zero that
     * means "we do not know" is the same lie as a success tick that means nothing.
     */
    val countsIncomplete: Boolean = false
) {
    val tokens: Int get() = inputTokens + outputTokens

    fun render(): String = buildString {
        fun part(text: String) {
            if (isNotEmpty()) append(" · ")
            append(text)
        }
        // A run the runtime answered itself says so in words: "0 model calls" would read as a
        // measured fact about a run that had none to make, which is not the same thing.
        if (localOnly) {
            part("no model call")
        } else if (requests > 0) {
            // Requests are what the ceiling counts and what the ceiling sentence says, so the row
            // counts the same thing. A row that showed returned calls beside a sentence about requests
            // gave two numbers for one run.
            part(requests.toString() + if (requests == 1) " model request" else " model requests")
            if (countsIncomplete) append(" (incomplete)")
            if (resumed) append(" (resumed segment)")
        } else if (calls > 0) {
            part(calls.toString() + if (calls == 1) " model call" else " model calls")
            if (countsIncomplete) append(" (incomplete)")
            if (resumed) append(" (resumed segment)")
        }
        if (tokens > 0) {
            val mark = if (estimated) "~" else ""
            part("$mark${thousands(inputTokens)} in / $mark${thousands(outputTokens)} out")
            if (maxCallTokens > 0) part("max call " + thousands(maxCallTokens))
        }
        if (elapsedMs > 0) part(duration())
        if (ending.isNotBlank()) {
            part(if (factCheckSkipped) "$ending · fact-check skipped at the ceiling" else ending)
        }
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
    private var requests = 0
    private var factCheckSkipped = false
    private var countsIncomplete = false
    private var input = 0
    private var output = 0
    private var maxCall = 0
    private var estimated = false

    fun reset() {
        calls = 0
        requests = 0
        factCheckSkipped = false
        countsIncomplete = false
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

    /** The pipeline's own request count, which the row shows instead of the returned-call count. */
    fun requests(count: Int) {
        requests = maxOf(requests, count)
    }

    fun factCheckSkipped(skipped: Boolean) {
        factCheckSkipped = factCheckSkipped || skipped
    }

    /** True when the run could not record everything, so the counts must not read as exact. */
    fun countsIncomplete(incomplete: Boolean) {
        countsIncomplete = countsIncomplete || incomplete
    }

    fun details(elapsedMs: Long, ending: String, resumed: Boolean, localOnly: Boolean = false): RunDetails = RunDetails(
        calls = calls,
        requests = requests,
        inputTokens = input,
        outputTokens = output,
        maxCallTokens = maxCall,
        elapsedMs = elapsedMs.coerceAtLeast(0L),
        ending = ending,
        estimated = estimated,
        resumed = resumed,
        localOnly = localOnly,
        factCheckSkipped = factCheckSkipped,
        countsIncomplete = countsIncomplete
    )
}
