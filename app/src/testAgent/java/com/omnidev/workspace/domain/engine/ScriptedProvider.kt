package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.CompletionResponse

/**
 * A scripted provider that records what the pipeline actually sent, so a test can assert on the
 * number of model calls and the input each one carried.
 *
 * Two outcomes, and the difference is the point:
 *  - [Observation.Observed] the provider was called, and here is what each call carried.
 *  - [Observation.NeverReached] the run reported model calls but this provider was never asked for
 *    one. That is a wiring failure - a harness watching the wrong provider - and it is a different
 *    variant from [Observation.NoCalls] on purpose, so a test can assert it by type instead of
 *    reading a sentence.
 *
 * The second outcome is checked against the run's own count of [AgentEvent.ModelCall], which is
 * emitted where the response is in hand: the ordinary turn, the critic and the final render each
 * land there once, and a request that never returned does not. Counting usage updates instead would
 * measure a different quantity from the one the cap enforces and the run-details row shows.
 */
class ScriptedProvider(
    private val script: List<CompletionResponse>,
    /** How many leading attempts fail before the script is answered. A retried turn fails and retries. */
    private val failingAttempts: Int = 0,
    private val failure: () -> Throwable = { java.io.IOException("simulated transport failure") }
) {
    /** One recorded provider call. [inputTokens] is the same estimate the pipeline budgets with. */
    data class Call(
        val index: Int,
        val inputTokens: Int,
        val messages: Int,
        val toolResults: Int,
        val failed: Boolean = false
    )

    sealed interface Observation {
        data class Observed(val calls: List<Call>) : Observation

        /** The run reported [reportedModelCalls] calls and none of them reached this provider. */
        data class NeverReached(val reportedModelCalls: Int) : Observation

        /** The run made no model call at all. */
        object NoCalls : Observation
    }

    private val recorded = mutableListOf<Call>()
    private var answered = 0

    /** How many times the pipeline asked this provider for a response, failed attempts included. */
    val invocations: Int get() = recorded.size

    /** The lambda to hand to `AgentPipeline(completionProvider = ...)`. */
    suspend fun respond(request: CompletionRequest): CompletionResponse {
        val index = recorded.size + 1
        val failed = index <= failingAttempts
        recorded += Call(
            index = index,
            inputTokens = TokenAccounting.estimateInputTokens(request),
            messages = request.messages.size,
            toolResults = request.messages.sumOf { it.toolResults.size },
            failed = failed
        )
        // A failed attempt is a request that was made, so it is recorded before it throws: a ceiling
        // that did not count it would under-report exactly the requests that cost the most.
        if (failed) throw failure()
        val response = script.getOrNull(answered) ?: throw AssertionError(
            "the pipeline asked for model call ${answered + 1} and the script holds ${script.size}"
        )
        answered += 1
        return response
    }

    /**
     * What this provider saw, given the number of model calls the run itself reported.
     *
     * @param reportedModelCalls the count of [AgentEvent.ModelCall] in the run's events
     */
    fun observe(reportedModelCalls: Int): Observation = when {
        recorded.isNotEmpty() -> Observation.Observed(recorded.toList())
        reportedModelCalls > 0 -> Observation.NeverReached(reportedModelCalls)
        else -> Observation.NoCalls
    }
}

/**
 * The calls, or a failure that says the harness could not see the provider. Tests use this rather
 * than reading [ScriptedProvider.invocations] directly, because zero is ambiguous.
 */
fun ScriptedProvider.Observation.observedCalls(): List<ScriptedProvider.Call> = when (this) {
    is ScriptedProvider.Observation.Observed -> calls
    is ScriptedProvider.Observation.NeverReached ->
        throw AssertionError("the run reported $reportedModelCalls model calls and this provider saw none")
    ScriptedProvider.Observation.NoCalls ->
        throw AssertionError("the run made no model call at all, so there is nothing to count")
}

/** The run's own count of model calls, from the events it emitted. */
fun List<AgentEvent>.reportedModelCalls(): Int = count { it is AgentEvent.ModelCall }
