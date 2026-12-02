package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.domain.engine.completion.CompletionReport
import com.omnidev.workspace.domain.engine.completion.EvidenceKinds
import com.omnidev.workspace.domain.engine.completion.EvidenceRef
import com.omnidev.workspace.domain.engine.completion.FinishStatus

/** Only P0 may attest task completion. Text, tool invocation or transport success cannot. */
internal object ScheduledRunVerification {
    data class Verdict(
        val succeeded: Boolean,
        val reason: String?,
        val requiresReviewBeforeRetry: Boolean = false
    )

    fun blocksReplay(
        evidence: EvidenceRef?,
        classification: String?,
        successfulCallMayHaveSideEffects: Boolean = false
    ): Boolean =
        when (classification) {
            "MUTATION_OUTCOME_UNKNOWN", "PRIOR_MUTATION_OUTCOME_UNKNOWN",
            "USER_ACTION_REQUIRED", "CONFIRMATION_REQUIRED" -> true
            else -> successfulCallMayHaveSideEffects || evidence?.let {
                it.outcome == RunEvidenceLedger.Outcome.OK &&
                    (it.kind == EvidenceKinds.Kind.MUTATION || it.kind == EvidenceKinds.Kind.ACTION)
            } == true
        }

    fun evaluate(result: String, error: String?, report: CompletionReport?, replayUnsafe: Boolean = false): Verdict {
        val reason = when {
            error != null -> error
            result.isBlank() -> "No final response received."
            report == null -> "SCHEDULED_EXECUTION_UNVERIFIED: No P0 completion report was produced."
            report.status != FinishStatus.COMPLETED ->
                "SCHEDULED_EXECUTION_${report.status.name}: P0 did not accept completion."
            !report.verified -> "SCHEDULED_EXECUTION_UNVERIFIED: P0 criteria were not verified."
            else -> return Verdict(true, null)
        }
        return Verdict(false, reason, replayUnsafe || report?.status == FinishStatus.AWAITING_APPROVAL)
    }
}
