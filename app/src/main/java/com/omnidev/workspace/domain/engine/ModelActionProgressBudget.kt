package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolExecutionResult

/**
 * Bounds thinking-only loops between real tool observations. This never asserts completion:
 * P0 still owns the acceptance decision. An announced action is not progress.
 */
internal class ModelActionProgressBudget(private val ceilingTokens: Int = 32_000) {
    init { require(ceilingTokens in 1_000..500_000) }
    enum class Strategy { FOCUS, DECOMPOSE, ALTERNATIVE, EXHAUSTED }

    private var spentSinceProgress = 0L
    private var spentThisAttempt = 0L
    private var strategies = 0
    private var selectedModelId: String? = null
    val attemptTokens = ceilingTokens / 3

    fun observeModel(modelId: String) {
        if (strategies == 0) selectedModelId = modelId
    }

    fun pinRecoveryRequest(request: CompletionRequest): CompletionRequest {
        // Auto routing must resolve credentials for the observed provider itself.
        // Never pair a different model with the original manual request's API key.
        if (!focusedRecovery || request.autoRouteRole == null) return request
        return request.copy(modelId = selectedModelId ?: request.modelId)
    }

    fun remainingAttemptTokens(): Int? =
        if (!focusedRecovery) null else (attemptTokens - spentThisAttempt).coerceAtLeast(1).toInt()

    fun nextStrategy(): Strategy? {
        if (spentThisAttempt < attemptTokens) return null
        if (strategies == 3) return Strategy.EXHAUSTED
        spentThisAttempt = 0
        focusedRecovery = true
        return Strategy.entries[strategies++]
    }

    /**
     * Planning and retrieval turns are tokens a stalled step spends without a tool observation, so
     * they count against the step ceiling even before focused recovery starts (#547 item 5).
     */
    fun chargePlanning(usedTokens: Int) {
        val used = usedTokens.coerceAtLeast(0)
        spentSinceProgress = (spentSinceProgress + used).coerceAtMost(2_000_000L)
        if (focusedRecovery) spentThisAttempt = (spentThisAttempt + used).coerceAtMost(2_000_000L)
    }

    /**
     * True once this step has spent its whole ceiling without a tool observation. Every recovery
     * route checks this, so no mix of prose, automatic retrieval and governor turns can carry one
     * failed step past it. It bounds recovery, never a real answer: a turn the finish gate accepts
     * is published before any recovery route is consulted.
     */
    fun ceilingReached(): Boolean = spentSinceProgress >= ceilingTokens

    /** Tokens spent since the last real tool observation, for the console record. */
    fun spentSinceProgress(): Int = spentSinceProgress.toInt()

    fun failureMessage(step: String): String =
        "NO_VERIFIED_PROGRESS: Focus, decomposition and alternate-path recovery reached their limit. " +
            "Verified work is saved. I need you to provide a way to verify this step or share its result: $step"

    fun resetStep() {
        spentSinceProgress = 0
        spentThisAttempt = 0
        strategies = 0
        focusedRecovery = false
    }

    var focusedRecovery = false
        private set

    fun onModelResponse(usedTokens: Int, toolCalls: List<ToolCall>, content: String, toolsAvailable: Boolean): Boolean {
        spentSinceProgress = (spentSinceProgress + usedTokens.coerceAtLeast(0).toLong()).coerceAtMost(2_000_000L)
        spentThisAttempt = (spentThisAttempt + usedTokens.coerceAtLeast(0)).coerceAtMost(2_000_000L)
        // Do not interrupt a tool proposal or a substantive answer; P0 will review them.
        return toolsAvailable && toolCalls.isEmpty() && spentSinceProgress >= ceilingTokens &&
            (content.isBlank() || UnfulfilledPromiseDetector.isUnfulfilled(content))
    }

    fun onToolResults(calls: List<ToolCall>, results: List<ToolExecutionResult>) {
        if (calls.zip(results).any { (call, result) ->
                !result.isError && call.name != RunToolCatalog.DISCOVER.name
            }) {
            resetStep()
        }
    }
}
