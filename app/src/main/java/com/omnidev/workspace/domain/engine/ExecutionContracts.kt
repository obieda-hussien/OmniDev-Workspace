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
     *
     * What spends it: every turn, every retried attempt, context compaction, the critic after the
     * answer, and task planning where the run is bound by the finish protocol - planning is a request
     * only for a run with a task store and an enforced policy, so a plain chat question never pays for
     * one. A one-tool task therefore spends two to three requests depending on that binding, and the
     * tests measure the count instead of asserting it: they run the task once with no ceiling, read the
     * number the provider actually saw, and re-run it with the ceiling set one below the request they
     * want refused. [INTERACTIVE_MAX_PROVIDER_REQUESTS] is a runaway backstop, not a work bound:
     * a retry and a compaction; the review's arithmetic for that shape is seven, so eight is the first
     * value with headroom. Headless repair and standing tasks pass null: they are bounded by their own
     * task limits, and a ceiling that stops unattended work has nobody to explain itself to. The Lite
     * flavor compiles no engine at all (its AgentPipeline is a compatibility boundary), so the ceiling
     * has nothing to apply to there.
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

        /**
         * The runaway backstop for the interactive chat, not the bound that shapes a run.
         *
         * It counts provider requests, and a request is not a unit of work: the plan, the critic and a
         * compaction are each one, so a four-step task with a retry reaches eight before anything has
         * gone wrong. Eight was the first value anyone tried and it was never met by a real run,
         * because a budget with the lifetime of the process stopped every session after the eighth
         * request. The bounds that shape a run are [maxIterations], [INTERACTIVE_MAX_EXECUTION_MS] and
         * the token budget; this one exists so a retry loop cannot spend a session unnoticed. A run
         * that reaches it is a signal, not a normal day.
         */
        const val INTERACTIVE_MAX_PROVIDER_REQUESTS = 24

        /**
         * The wall clock the interactive chat runs under. Ten minutes is what bounds a run that keeps
         * retrying inside a single call, where the request cap never fires, so it only stops a run that
         * is stuck rather than slow - and it is well under the sixteen minutes a
         * run once spent saying nothing. It is a backstop for the request cap, not a replacement: a run
         * retrying inside a single call makes few requests and can still spend a quarter of an hour.
         */
        const val INTERACTIVE_MAX_EXECUTION_MS = 10 * 60 * 1_000L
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
        val resumed: Boolean = false,
        /**
         * Provider requests the run made, planning and retried attempts included. Zero when the
         * pipeline kept no count, which is the case for a run built without a budget.
         */
        val requests: Int = 0,
        /**
         * True when the answer was published without its fact-check because the ceiling refused the
         * critic. The answer still stands; the row says it was never checked.
         */
        val factCheckSkipped: Boolean = false,
        /**
         * The runtime resolved this turn and performed it without a model call, so the run's row says
         * "no model call" instead of counting zero of something it never asked for.
         */
        val localOnly: Boolean = false,
        /**
         * Set when the task ledger could not record what this run did. The answer still stands, but the
         * run is not clean and the conversation has to say so where he reads the counts.
         */
        val recordingNote: String? = null
    ) : AgentEvent()
    data class Reflecting(val draftLength: Int) : AgentEvent()

    /**
     * A run that stopped. [terminal] is set when the runtime knows the cause: the conversation then
     * shows that one sentence and records a failed run instead of an interruption checkpoint.
     */
    data class Error(val message: String, val terminal: TerminalOutcome? = null) : AgentEvent()
    /**
     * The run stopped at its own provider-request ceiling. This is its own ending, not an [Error] with
     * a terminal outcome: a terminal outcome means the runtime failed at something, and this is the
     * runtime keeping the limit it was given. [used] is the number of requests the run made, which is
     * the number the row shows.
     *
     * [phase] is what the refused request was for and [reason] is the last thing the run knew about why
     * it could not finish. Both are carried because a sentence that says only how many requests were
     * spent drops the one fact that would let a person fix it - the same defect the planning ending
     * fixed, one layer down.
     */
    data class CeilingReached(
        val ceiling: Int,
        val used: Int,
        val phase: String = "",
        val reason: CeilingReason? = null
    ) : AgentEvent()
    data class ContextCompaction(val summary: String) : AgentEvent()
}
