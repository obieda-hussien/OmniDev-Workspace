package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.domain.engine.IntentClassifier

/** Decides whether a run is bound by the finish protocol. Pure chat is never bound. */
data class FinalizationPolicy(
    /** finish_task is exposed and text-only finals are checked. */
    val enforce: Boolean,
    /** A final answer needs at least one successful tool call behind it. */
    val requireExecution: Boolean,
    val maxRejections: Int = 3,
    /** Implementation work needs at least one successful non-read action, not only reads. */
    val requireAction: Boolean = false
) {
    companion object {
        private const val MUTATION = 0.16f

        fun resolveTaskKind(signals: IntentClassifier.TaskSignals, requested: TaskKind): TaskKind =
            if (requested == TaskKind.GENERAL && signals.mutationIntent >= MUTATION) TaskKind.IMPLEMENTATION
            else requested

        /** The policy is a view of the run's [CompletionContract]; it never decides a requirement itself. */
        fun of(contract: CompletionContract): FinalizationPolicy =
            FinalizationPolicy(contract.enforce, contract.requiresToolExecution,
                requireAction = contract.requiresImplementation)

        /** Intent-only view of the contract, for callers that hold no goal text. */
        fun decide(
            signals: IntentClassifier.TaskSignals,
            isWorker: Boolean,
            toolsAvailable: Boolean,
            identity: RunIdentity = RunIdentity()
        ): FinalizationPolicy = of(CompletionContract.forRun("", signals, isWorker, toolsAvailable, identity))
    }
}
