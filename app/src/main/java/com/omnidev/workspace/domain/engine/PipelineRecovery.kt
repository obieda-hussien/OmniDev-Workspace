package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult

/**
 * Recovery logic used by the agent loop, kept outside the loop on purpose. The loop is one very large
 * suspend lambda; every inline block or suspension point added there is multiplied by the number of live
 * locals the compiler must spill, and the JVM rejects a method over 64 KB ("Method too large"). These
 * plain functions return small values, so the loop adds only a call and a few assignments per site.
 */
internal data class RecoveryStep(
    val recovered: Boolean,
    /** Messages to append to the history when [recovered]. */
    val messages: List<ChatMessage> = emptyList(),
    /** Short status shown once at the top of the next iteration. */
    val note: String = "",
    val waitMs: Long = 0L,
    /** Text to deliver together with this turn's tool results (invalid batches, stagnation). */
    val guidance: String? = null,
    /** Visible text to publish instead of a blank answer when recovery gave up. */
    val fallbackContent: String? = null
)

internal object PipelineRecovery {
    private val GUIDANCE_ONLY = setOf(
        AgentRecoveryGovernor.Kind.INVALID_BATCHES,
        AgentRecoveryGovernor.Kind.STAGNATION
    )

    fun step(
        governor: AgentRecoveryGovernor,
        kind: AgentRecoveryGovernor.Kind,
        detail: String = "",
        assistantText: String = "",
        digest: String = "",
        toolCalls: List<ToolCall> = emptyList(),
        budget: ModelActionProgressBudget? = null,
        transientFailure: Boolean = false,
    ): RecoveryStep = when (val decision = governor.decide(kind, detail, digest)) {
        // #547 item 5: recovery is bounded before it starts. A transient failure the model did not
        // act on is a known end, and a step that has spent its ceiling gets no further attempts, so
        // the caller's give-up branch ends the run with its typed reason instead of looping.
        is AgentRecoveryGovernor.Decision.Recover -> if (transientFailure || budget?.ceilingReached() == true) {
            RecoveryStep(recovered = false)
        } else {
            val messages = when {
                kind in GUIDANCE_ONLY -> emptyList()
                kind == AgentRecoveryGovernor.Kind.DUPLICATE_CALLS -> listOf(
                    // Every call needs a result in the history; none of this batch is executed.
                    ChatMessage(
                        MessageRole.TOOL,
                        decision.message,
                        toolResults = toolCalls.map { ToolCallResult(it.id, it.name, decision.message, true) }
                    )
                )
                else -> listOf(
                    ChatMessage(MessageRole.ASSISTANT, assistantText.ifBlank { "(no output)" }),
                    ChatMessage(MessageRole.USER, decision.message)
                )
            }
            RecoveryStep(
                recovered = true,
                messages = messages,
                note = "Recovering: ${kind.name.lowercase().replace('_', ' ')} (${decision.attempt}/${decision.limit})",
                waitMs = decision.waitMs,
                guidance = decision.message
            )
        }
        is AgentRecoveryGovernor.Decision.GiveUp -> RecoveryStep(recovered = false)
    }

    fun exhaustedMessage(maxIterations: Int, unresolvedFailure: String?): String =
        if (unresolvedFailure.isNullOrBlank()) "Agent reached maximum iterations ($maxIterations) without completing."
        else "Execution remains unverified after a failed tool batch (iteration limit $maxIterations): " + unresolvedFailure.take(1_200)

    /** Prefix of a result published when the model kept announcing work it never performed. */
    const val INCOMPLETE_PREFIX = "[Incomplete]"

    /**
     * A blank reply (always, even with tools disabled), or one that only announces work (only when tools
     * exist, since otherwise there is nothing to act with). Null when the reply is a normal final answer.
     * When recovery is exhausted the result is never a silent success: a blank reply becomes an
     * explanation and an unkept promise is published explicitly marked as incomplete.
     */
    fun stall(
        governor: AgentRecoveryGovernor,
        content: String,
        lastObservation: String?,
        toolsAvailable: Boolean = true,
        budget: ModelActionProgressBudget? = null,
    ): RecoveryStep? {
        val kind = when {
            content.isBlank() -> AgentRecoveryGovernor.Kind.EMPTY_RESPONSE
            toolsAvailable && UnfulfilledPromiseDetector.isUnfulfilled(content) -> AgentRecoveryGovernor.Kind.UNKEPT_PROMISE
            else -> return null
        }
        // A stall loop that has spent the step ceiling gets no further attempt, but a blank reply
        // still becomes an explanation: the caller must never publish an empty answer as success.
        val step = if (budget?.ceilingReached() == true) RecoveryStep(recovered = false)
            else step(governor, kind, assistantText = content)
        if (step.recovered) return step
        return step.copy(
            fallbackContent = if (content.isBlank()) {
                "The model returned no answer after several attempts. " +
                    (lastObservation?.let { "Latest observation: $it" } ?: "No tool evidence was collected.")
            } else {
                "$INCOMPLETE_PREFIX The model announced next steps but did not perform them after several attempts. " +
                    "Its last message:\n\n$content"
            }
        )
    }

    /** Guidance for a stalled run, or null once the stagnation recoveries are spent. */
    fun stagnationGuidance(governor: AgentRecoveryGovernor, reasons: List<String>): String? =
        step(governor, AgentRecoveryGovernor.Kind.STAGNATION, reasons.joinToString("; ")).takeIf { it.recovered }?.guidance

    /**
     * Loads permitted tools the model named but that were not exposed yet, so the strict argument contract
     * validates and executes the call in this step. Pin the submitted batch together before rebuilding.
     * Returns [current] untouched when no submitted permitted tool needs loading.
     */
    fun loadOnDemand(calls: List<ToolCall>, current: List<ToolDefinition>, catalog: RunToolCatalog): List<ToolDefinition> {
        if (calls.none { call -> current.none { it.name == call.name } && catalog.isPermitted(call.name) }) return current
        catalog.loadForExecution(calls.map { it.name })
        return catalog.definitions()
    }

    /** Score one batch and reset recovery budgets when it yields qualifying evidence. */
    fun observeProgress(
        calls: List<ToolCall>,
        results: List<ToolExecutionResult>,
        detector: AgentStagnationDetector,
        governor: AgentRecoveryGovernor,
        router: AutomaticToolRouter
    ): AgentStagnationDetector.Snapshot {
        val observation = detector.observe(calls, results)
        if (observation.hasRecoveryProgress) {
            governor.onProgress()
            router.resetRecoveries()
        }
        return observation
    }
}
