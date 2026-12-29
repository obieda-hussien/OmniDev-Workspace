package com.omnidev.workspace.domain.engine

/**
 * A ceiling on provider requests for one run.
 *
 * It counts requests, not returned turns: a retried turn is two requests, a compacted context is
 * another, a planned task is another, and the critic is another after the answer is finished. That
 * is the quantity a speed ceiling is about, and it is not what [AgentEvent.ModelCall] counts.
 *
 * `null` means no ceiling, which is the default, so nothing in the app changes until a number is
 * chosen deliberately.
 */
class ProviderRequestBudget(private val ceiling: Int?) {
    private var used = 0

    /**
     * What the run is asking the provider for right now, so a refusal can say which request it was:
     * planning, the turn, context compaction, the critic. It is a label, not a second count.
     */
    @Volatile
    private var phase: String = "the turn"

    /** Name the request that is about to be counted. Called by the run, never by the budget itself. */
    fun enter(phase: String) { this.phase = phase }

    fun currentPhase(): String = phase

    /** How many provider requests this run has made. */
    @Synchronized
    fun used(): Int = used

    /** The ceiling, or null when there is none. */
    fun ceiling(): Int? = ceiling

    /** True when the next request would be refused. Asking first is what keeps a message honest. */
    @Synchronized
    fun spent(): Boolean = ceiling?.let { used >= it } ?: false

    /**
     * Records one request, or refuses it when the ceiling is already spent. Refusing before the
     * request is made is what makes this a ceiling rather than a report.
     */
    @Synchronized
    fun recordOrRefuse() {
        val limit = ceiling ?: run {
            used += 1
            return
        }
        if (used >= limit) throw ProviderRequestCeilingReached(limit, used, phase)
        used += 1
    }
}

/**
 * The ceiling was reached. It is an [Error], not an [Exception], on purpose: the retry wrapper in
 * the pipeline catches `Exception`, and a refusal it caught would be reported as a failed request
 * and possibly retried. A cap that gets retried is not a cap.
 */
class ProviderRequestCeilingReached(
    val ceiling: Int,
    val used: Int,
    /** What the refused request was for: planning, the turn, context compaction, the critic. */
    val phase: String = "the turn"
) : Error("the run stopped at the model-call ceiling ($used of $ceiling provider requests, $phase)") {
    /** The sentence the run ends with, in the words the ending and the conversation share. */
    fun report(reason: String? = null): String = RunEnding.ceilingReport(used, phase, reason)
}
