package com.omnidev.workspace.domain.engine

/** Cheap request-time caps. These bound spend; they never grant tool or mode permissions. */
internal object AgentDecisionPolicy {
    fun outputCap(
        signals: IntentClassifier.TaskSignals,
        modelMaximum: Int,
        remaining: Int?
    ): Int {
        val taskCap = when {
            signals.structuralComplexity >= 0.65f || signals.breadth >= 0.62f -> 8_192
            signals.mutationIntent >= 0.16f || signals.verificationIntent >= 0.18f -> 4_096
            else -> 2_048
        }
        return minOf(modelMaximum, taskCap, remaining ?: taskCap).coerceAtLeast(1)
    }

    fun useModelCompaction(used: Int, total: Int?, remaining: Int?): Boolean {
        if (remaining != null && remaining < 2_500) return false
        return total == null || used < (total * 0.70f).toInt()
    }

    /**
     * Whether a finished answer needs the critic.
     *
     * The critic is one more model call on every answer today, and on a simple task that is a third of
     * the run. It earns that call only where a draft could be wrong about evidence: when the run had
     * failed calls, when the finish gate declined to verify, or when the draft names a file, path or
     * reference the ledger never showed. A clean answer about a clean run does not need a second
     * opinion, and paying for one is the weight he can feel.
     */
    fun needsJudgement(
        draft: String,
        ledger: String,
        hasFailedCalls: Boolean,
        unverified: Boolean
    ): Boolean {
        if (draft.isBlank()) return false
        if (hasFailedCalls || unverified) return true
        return namesSomethingTheLedgerNeverShowed(draft, ledger)
    }

    /** A path or a named file in the draft that appears nowhere in what the tools actually returned. */
    private fun namesSomethingTheLedgerNeverShowed(draft: String, ledger: String): Boolean {
        if (ledger.isBlank()) return false
        return REFERENCES.findAll(draft).map { it.value }.any { reference -> !ledger.contains(reference) }
    }

    private val REFERENCES = Regex(
        """(?<![\w/.-])(?:[\w.-]+/)+[\w.-]+""" +
            """|\b[\w-]+\.(?:kt|kts|java|xml|json|gradle|md|py|ts|js|txt|yaml|yml|toml|apk|aar|properties)\b"""
    )
}
