package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ChatMessage

data class AgentConfig(
    val maxIterations: Int = 50,
    val enableRetry: Boolean = true,
    val maxRetries: Int = 3,
    val baseRetryDelayMs: Long = 500L,
    val tokenBudget: Int? = null,
    /**
     * A ceiling on provider requests for one run: every request the pipeline makes counts, including
     * retries, context compaction, task planning and the critic. Null means no ceiling, which is the
     * default so nothing changes until a number is chosen.
     *
     * This is the lever the speed ceiling is measured with. It is deliberately not a count of
     * [AgentEvent.ModelCall], which counts turns that returned and misses retries and planning.
     */
    val maxProviderRequests: Int? = null,
    val contextWindowBuffer: Int = 4_096,
    val enableMemoryTrimming: Boolean = true,
    /**
     * Build each call's model input from the run (opening turn, one digest, the newest tool round)
     * instead of replaying the trimmed transcript, so a call never pays for the rounds before it.
     */
    val compactPerCallState: Boolean = true,
    val maxExecutionTimeMs: Long? = null,
    val maxIterationTimeMs: Long? = 3 * 60 * 1_000L,
    val maxRepeatedToolCalls: Int = 15,
    val enableParallelToolExecution: Boolean = true,
    val enableSelfReflection: Boolean = false,
    /** Apply per-model ModelExecutionProfile overrides (off = identical to previous behaviour). */
    val enableModelProfiles: Boolean = false,
    val recentMessagesWindow: Int = 18,
    val sessionDigestUpdateEveryNMessages: Int = 6,
    val sessionDigestMaxChars: Int = 1_800,
    val sessionDigestMaxMessages: Int = 40,
    val toolExecutionTimeoutMs: Long = 30_000L,
    val toolExecutionMaxRetries: Int = 1,
    val toolExecutionBaseRetryDelayMs: Long = 500L
) {
    companion object {
        val BUDGET = AgentConfig(maxIterations = 10, tokenBudget = 50_000, enableRetry = false)
        val THOROUGH = AgentConfig(
            maxIterations = 100,
            maxRetries = 5,
            baseRetryDelayMs = 1_000L,
            contextWindowBuffer = 8_192,
            enableSelfReflection = true
        )
        val INLINE = AgentConfig(maxIterations = 1, enableRetry = false, tokenBudget = 8_192)
    }
}

enum class AgentExecutionPhase { ANALYZE, IMPLEMENT, VERIFY, REPORT }

sealed class AgentEvent {
    data object Started : AgentEvent()
    data class SteeringApplied(val revision: Long) : AgentEvent()
    data class Thinking(val iteration: Int) : AgentEvent()
    data class ThinkingBlock(val content: String) : AgentEvent()
    data class ToolExecution(
        val toolName: String,
        val arguments: Map<String, String>,
        val iteration: Int,
        val callId: String = ""
    ) : AgentEvent()
    data class ToolResult(
        val toolName: String,
        val output: String,
        val isError: Boolean,
        val iteration: Int,
        val evidence: com.omnidev.workspace.domain.engine.completion.EvidenceRef? = null,
        val classification: String? = null,
        val successfulCallMayHaveSideEffects: Boolean = false,
        /** True means the exact call did not enter the tool; null marks a legacy/non-dispatcher event. */
        val knownNotDispatched: Boolean? = null
    ) : AgentEvent()
    /**
     * One model request whose response came back, emitted where the response is in hand: the
     * ordinary turn, the critic and compaction each land here once, and a request that never
     * returned does not.
     *
     * What it is not, because the difference decides where a ceiling belongs: the final render
     * makes no call of its own - renderVerifiedFinalContent hosts the critic and nothing else -
     * task planning does not land here at all, and a turn that was retried lands once however
     * many requests it took. A count of these is calls that returned, not requests made, so a
     * ceiling on spend has to count the provider lambdas rather than these events.
     */
    data class ModelCall(
        val index: Int,
        val inputTokens: Int,
        val outputTokens: Int,
        val estimated: Boolean
    ) : AgentEvent()
    data class TokenUsageUpdate(
        val iterationTokens: Int,
        val totalTokens: Int,
        val budget: Int?
    ) : AgentEvent()
    data class PhaseChanged(val phase: AgentExecutionPhase, val detail: String? = null) : AgentEvent()
    data class StreamChunk(val delta: String) : AgentEvent()
    data class FinalAnswer(
        val content: String,
        val totalIterations: Int,
        val totalTokensUsed: Int,
        val conversationHistory: List<ChatMessage>,
        /** Runtime-produced finish record; null when the run was not bound by the finish protocol. */
        val completion: com.omnidev.workspace.domain.engine.completion.CompletionReport? = null,
        /** Final-answer sanitation verdict computed once by the pipeline with its evidence sources. */
        val protocolOnly: Boolean = false,
        val failureReason: String? = null,
        /** True when this run resumed a saved task, so its counters cover this segment only. */
        val resumed: Boolean = false
    ) : AgentEvent()
    data class Reflecting(val draftLength: Int) : AgentEvent()

    /**
     * A run that stopped. [terminal] is set when the runtime knows the cause: the conversation then
     * shows that one sentence and records a failed run instead of an interruption checkpoint.
     */
    data class Error(val message: String, val terminal: TerminalOutcome? = null) : AgentEvent()
    data class ContextCompaction(val summary: String) : AgentEvent()
}
