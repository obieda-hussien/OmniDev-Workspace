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
     * the run. It earns that call where the draft could disagree with what the tools actually did, and
     * only there: a clean answer about a clean run does not need a second opinion.
     *
     * The checks mirror what the critic's own prompt exists to catch: a run with failed or empty calls,
     * a completion the gate declined to verify, a draft that denies an action the ledger shows, a draft
     * that claims success where the ledger carries a failure, a path the ledger never showed, and - when
     * no tool ran at all - a draft that claims an action happened.
     */
    fun needsJudgement(
        draft: String,
        ledger: String,
        hasFailedCalls: Boolean,
        unverified: Boolean
    ): Boolean {
        if (draft.isBlank()) return false
        if (hasFailedCalls || unverified) return true
        // No tool ran: the only claim that can be checked against the run is that something happened.
        if (ledger.isBlank()) return ACTION.containsMatchIn(draft)
        if (deniesWhatTheLedgerDid(draft, ledger)) return true
        if (claimsSuccessAgainstFailure(draft, ledger)) return true
        return namesSomethingTheLedgerNeverShowed(draft, ledger)
    }

    /** "I did not change anything" over a ledger that shows a successful write. */
    private fun deniesWhatTheLedgerDid(draft: String, ledger: String): Boolean =
        DENIAL.containsMatchIn(draft) && MUTATION.containsMatchIn(ledger)

    /** "the tests pass" over a ledger line that says a call failed, returned nothing, or was empty. */
    private fun claimsSuccessAgainstFailure(draft: String, ledger: String): Boolean =
        SUCCESS.containsMatchIn(draft) && FAILURE.containsMatchIn(ledger)

    /** A path or a named file in the draft that appears nowhere in what the tools actually returned. */
    private fun namesSomethingTheLedgerNeverShowed(draft: String, ledger: String): Boolean =
        REFERENCES.findAll(draft).map { it.value }.any { reference -> !ledger.contains(reference) }

    private val REFERENCES = Regex(
        """(?<![\w/.-])(?:[\w.-]+/)+[\w.-]+""" +
            """|\b[\w-]+\.(?:kt|kts|java|xml|json|gradle|md|py|ts|js|txt|yaml|yml|toml|apk|aar|properties)\b"""
    )
    private val ACTION = Regex(
        """(?i)\b(?:fixed|changed|updated|created|deleted|wrote|written|edited|ran|executed|installed|""" +
            """deployed|pushed|committed|opened|sent|saved|built|moved|renamed|added|removed)\b"""
    )
    private val DENIAL = Regex(
        """(?i)\b(?:did\s*n[o']?t|did\s+not|never|no\s+changes?|nothing\s+(?:was\s+)?changed|""" +
            """without\s+changing|left\s+.{0,20}unchanged)\b"""
    )
    private val MUTATION = Regex(
        """(?i)\b(?:write_file|edit_file|apply_patch|create_file|delete_file|move_file|rename|""" +
            """write|edit|patch|delete|move|rename)\b"""
    )
    private val SUCCESS = Regex(
        """(?i)\b(?:pass(?:es|ed)?|succeed(?:s|ed)?|successful(?:ly)?|works?|working|fixed|done|""" +
            """complete(?:d)?|created|found|all\s+good|no\s+errors)\b"""
    )
    private val FAILURE = Regex(
        """(?i)\b(?:failed|failure|error|not\s+found|no\s+output|empty|nothing\s+found|""" +
            """did\s+not\s+run|exited\s+with)\b"""
    )
}
