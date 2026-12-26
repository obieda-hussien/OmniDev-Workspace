package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.CompletionResponse

/**
 * A scripted provider that records what the pipeline actually sent, so a test can assert on the
 * number of model calls and the input each one carried.
 *
 * Two outcomes, and the difference is the point:
 *  - [Observation.Observed] the provider was called, and here is what each call carried.
 *  - [Observation.Unobservable] the run reached some other provider, or none at all. A test that
 *    read "zero calls" as a pass would be reporting a fact about the wiring as a fact about the
 *    run, which is how a gate ends up green and wrong.
 *
 * The second outcome is checked against the run's own count, not against silence: the pipeline
 * emits [AgentEvent.TokenUsageUpdate] for every model call it makes, so a run that says it made
 * calls while this provider was never asked for one is a wiring failure that has to fail loudly.
 */
class ScriptedProvider(private val script: List<CompletionResponse>) {
    /** One recorded provider call. [inputTokens] is the same estimate the pipeline budgets with. */
    data class Call(
        val index: Int,
        val inputTokens: Int,
        val messages: Int,
        val toolResults: Int
    )

    sealed interface Observation {
        data class Observed(val calls: List<Call>) : Observation
        data class Unobservable(val reason: String) : Observation
    }

    private val recorded = mutableListOf<Call>()

    /** How many times the pipeline asked this provider for a response. */
    val invocations: Int get() = recorded.size

    /** The lambda to hand to `AgentPipeline(completionProvider = ...)`. */
    suspend fun respond(request: CompletionRequest): CompletionResponse {
        val index = recorded.size
        val response = script.getOrNull(index) ?: throw AssertionError(
            "the pipeline asked for model call ${index + 1} and the script holds ${script.size}"
        )
        recorded += Call(
            index = index + 1,
            inputTokens = TokenAccounting.estimateInputTokens(request),
            messages = request.messages.size,
            toolResults = request.messages.sumOf { it.toolResults.size }
        )
        return response
    }

    /**
     * What this provider saw, given the number of model calls the run itself reported.
     *
     * @param reportedModelCalls the count of [AgentEvent.TokenUsageUpdate] in the run's events
     */
    fun observe(reportedModelCalls: Int): Observation = when {
        recorded.isNotEmpty() -> Observation.Observed(recorded.toList())
        reportedModelCalls > 0 -> Observation.Unobservable(
            "the run reported $reportedModelCalls model calls but this provider was never asked for one"
        )
        else -> Observation.Unobservable("the run made no model call at all")
    }
}

/**
 * The calls, or a failure that says the harness could not see the provider. Tests use this rather
 * than reading [ScriptedProvider.invocations] directly, because zero is ambiguous.
 */
fun ScriptedProvider.Observation.observedCalls(): List<ScriptedProvider.Call> = when (this) {
    is ScriptedProvider.Observation.Observed -> calls
    is ScriptedProvider.Observation.Unobservable ->
        throw AssertionError("the harness could not observe the provider: $reason")
}

/** The run's own count of model calls, from the events it emitted. */
fun List<AgentEvent>.reportedModelCalls(): Int = count { it is AgentEvent.TokenUsageUpdate }
