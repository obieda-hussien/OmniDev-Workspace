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

    enum class RequiredVerification { NONE, TOOL_SUCCESS, ACTION_LANDED }

    companion object {
        // Same thresholds AdaptiveModeRouter ("explicit execution") and bucketKey ("exec") already use.
        private const val EXECUTION = 0.34f
        private const val MUTATION = 0.16f
        private const val STRONG_EXECUTION = 0.55f

        private val NONE = CompletionContract(enforce = false, requiresToolExecution = false, requiresImplementation = false)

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
            val derivedImplementation = identity.taskKind == TaskKind.IMPLEMENTATION ||
                signals.mutationIntent >= MUTATION
            // An explicit decision from the identity wins: a resumed run keeps the bar it started with.
            val implementation = execution && (identity.requiresImplementation ?: derivedImplementation)
            return CompletionContract(enforce, execution, implementation)
        }
    }
}
