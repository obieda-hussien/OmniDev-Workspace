package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.domain.engine.DeviceWorkflow
import com.omnidev.workspace.domain.engine.ExecutionEnvironmentContext
import com.omnidev.workspace.domain.engine.IntentClassifier

/**
 * The one authority for what a run must prove before it may finish.
 *
 * It is built once, from the current turn's request, and then only read. Nothing downstream may add a
 * requirement of its own: a second authority deciding completion will eventually disagree with this one,
 * and the disagreement shows up either as a run that reports "completed" having done nothing, or as one
 * that can never finish because it inherited a requirement from an earlier turn.
 *
 * A requirement belongs here only when this turn's own request produces it. Recognising a goal as a real
 * job (a repository to inspect, a device workflow to carry out) is enough to demand execution; it is not
 * enough to demand a change, because inspecting a repository is satisfied by reading it.
 */
data class CompletionContract(
    /** The finish protocol is bound to this run: finish_task is exposed and a text-only final is checked. */
    val enforce: Boolean,
    /** A final answer needs at least one tool call that really succeeded behind it. */
    val requiresToolExecution: Boolean,
    /** This turn asked for a change, so a read-only proof cannot close it. */
    val requiresImplementation: Boolean
) {
    /** What the evidence must contain for a `completed` claim to be accepted. */
    val requiredVerification: RequiredVerification
        get() = when {
            !requiresToolExecution -> RequiredVerification.NONE
            requiresImplementation -> RequiredVerification.ACTION_LANDED
            else -> RequiredVerification.TOOL_SUCCESS
        }

    /** One line the model reads every turn, so the bar cannot be lost mid-run. */
    val summary: String
        get() = when (requiredVerification) {
            RequiredVerification.ACTION_LANDED ->
                "at least one successful non-read action (a change on the device or in the repo) is required; reads alone cannot finish this run"
            RequiredVerification.TOOL_SUCCESS ->
                "at least one successful tool call is required; text alone cannot finish this run"
            RequiredVerification.NONE -> "no tool evidence is required"
        }

    /**
     * A steering turn may add work; it may never take the bar away. The run's contract only ever grows.
     */
    fun or(other: CompletionContract): CompletionContract = CompletionContract(
        enforce = enforce || other.enforce,
        requiresToolExecution = requiresToolExecution || other.requiresToolExecution,
        requiresImplementation = requiresImplementation || other.requiresImplementation
    )

    enum class RequiredVerification { NONE, TOOL_SUCCESS, ACTION_LANDED }

    companion object {
        // Same thresholds AdaptiveModeRouter ("explicit execution") and bucketKey ("exec") already use.
        private const val EXECUTION = 0.34f
        private const val MUTATION = 0.16f
        private const val STRONG_EXECUTION = 0.55f

        private val NONE = CompletionContract(enforce = false, requiresToolExecution = false, requiresImplementation = false)

        /** A request that opens as a question or an explanation request. */
        private val QUESTION = Regex(
            """(?i)^\s*(?:how\s+(?:do|does|can|could|would|should|to|is|are)\b|what\s+(?:is|are|does|would)\b|""" +
                """why\s+(?:is|does|do)\b|explain\b|explanation\b|tell\s+me\s+(?:about|how|why)\b|""" +
                """is\s+(?:it|there)\b|can\s+you\s+(?:explain|tell)\b|which\s+(?:is|one)\b)"""
        )

        /**
         * A directive in the same request turns the question around: "explain what Foo.kt does and fix it
         * too" asks for the fix. Deliberately a short list of directive phrases rather than any verb, so a
         * question that merely contains a change word ("how do I change the launcher grid?") stays a
         * question.
         */
        private val DIRECTIVE = Regex(
            """(?i)(?:^|[.;,\n]\s*|\band\s+|\bthen\s+|\bplease\s+|\bnow\s+)""" +
                """(?:do\s+it|go\s+ahead|just\s+do\s+it|fix\s+(?:it|this|that|them)\b|""" +
                """apply\s+(?:it|the\s+change)\b|implement\s+(?:it|this)\b|make\s+the\s+change\b|""" +
                """change\s+it\b|update\s+it\b)"""
        )

        /**
         * True when the request only asks about work. A question that scores a change word must never be
         * read as permission to change something: answering it needs a tool call, not a mutation.
         */
        internal fun asksOnly(goal: String): Boolean =
            (QUESTION.containsMatchIn(goal) || DeviceWorkflow.explainsRatherThanActs(goal)) &&
                !DIRECTIVE.containsMatchIn(goal)

        /** The two flags are the contract. Used where the requirement was already decided upstream. */
        fun fromFlags(requiresToolExecution: Boolean, requiresImplementation: Boolean): CompletionContract =
            CompletionContract(
                enforce = requiresToolExecution || requiresImplementation,
                requiresToolExecution = requiresToolExecution,
                requiresImplementation = requiresImplementation && requiresToolExecution
            )

        fun forRun(
            goal: String,
            signals: IntentClassifier.TaskSignals,
            isWorker: Boolean,
            toolsAvailable: Boolean,
            identity: RunIdentity = RunIdentity()
        ): CompletionContract {
            // A resumed persistent task must retain P0 even when the current flavor/tool policy exposes no
            // tools. The gate then reports an honest non-success instead of dropping the recorder and
            // leaving the already-claimed task RUNNING.
            if (!toolsAvailable && !identity.forceFinishProtocol) return NONE
            val actionTask = signals.executionIntent >= EXECUTION || signals.mutationIntent >= MUTATION
            // Work the runtime itself already recognised as a job: a repository to inspect, a device
            // workflow to carry out. Recognised work is always enforced, whatever the classifier scored.
            val recognised = ExecutionEnvironmentContext.readmeRepository(goal) != null ||
                ExecutionEnvironmentContext.followupRepository(goal) != null ||
                DeviceWorkflow.tracked(goal) || DeviceWorkflow.orderedParts(goal).isNotEmpty()
            val enforce = identity.forceFinishProtocol || isWorker || (toolsAvailable && actionTask) || recognised
            val derivedExecution = isWorker || signals.mutationIntent >= MUTATION ||
                signals.executionIntent >= STRONG_EXECUTION
            // The identity carries an explicit decision when it exists (a resume restores it), and a
            // recognised job still needs a real call even if the classifier scored the turn as chat.
            val execution = enforce && (recognised || (identity.requireExecution ?: derivedExecution))
            val derivedImplementation = !asksOnly(goal) && (identity.taskKind == TaskKind.IMPLEMENTATION ||
                signals.mutationIntent >= MUTATION)
            // An explicit decision from the identity wins: a resumed run keeps the bar it started with.
            val implementation = execution && (identity.requiresImplementation ?: derivedImplementation)
            return CompletionContract(enforce, execution, implementation)
        }
    }
}
