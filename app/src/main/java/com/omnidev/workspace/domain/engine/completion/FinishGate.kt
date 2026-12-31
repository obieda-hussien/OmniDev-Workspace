package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.domain.engine.RunEvidenceLedger

sealed class GateResult {
    /** Publish [text] with [report]. Also used for honest non-success terminals and for exhausted retries. */
    data class Publish(val status: FinishStatus, val text: String, val report: CompletionReport) : GateResult()
    /** Do not publish; give the model this feedback and run another turn. */
    data class Reject(val feedback: String) : GateResult()
}

/**
 * Runtime-controlled finalization. The model proposes (finish_task or plain text); this class decides.
 * 'completed' is accepted only after [FinishVerifier] confirms it against the ledger.
 */
class FinishGate(
    private val ledger: RunEvidenceLedger,
    private val state: RunState,
    private val policy: FinalizationPolicy,
    private val identity: RunIdentity,
    private val maxRejections: Int = policy.maxRejections,
    /**
     * The run's one requirement authority; the verifier only evaluates against it. The default is the
     * read-only bar for tests that construct a gate by hand; production passes the run's contract.
     */
    internal var contract: CompletionContract = CompletionContract.fromFlags(policy.requireExecution, policy.requireAction)
) {
    /** Steering may raise the bar; nothing may lower it. */
    internal fun raiseBar(raised: CompletionContract) { contract = contract.or(raised) }
    internal var planProblems: () -> List<String> = { emptyList() }
    internal var additionalProblems: () -> List<String> = { emptyList() }

    /**
     * Refused operations nothing has addressed. The runtime refused the call before it ran, so no evidence
     * of that operation can exist; a run cannot claim completion on top of one.
     */
    internal var refusedOperations: () -> List<String> = { emptyList() }
    var rejections = 0
        private set
    var malformed = 0
        private set
    private var implicitClaim = false

    private fun context() = VerificationContext(
        runId = identity.runId, workerId = identity.workerId, evidence = ledger.snapshot(),
        contract = contract, taskCriteria = state.taskCriteria,
        planProblems = planProblems(),
        readContentEvidence = ledger.readContentEvidenceByCiteId()
    )

    fun explicit(call: ToolCall, streamedText: String): GateResult {
        implicitClaim = false
        if (call.argumentError != null) { malformed += 1; return reject("finish_task arguments were malformed (${call.argumentError.take(120)}). Send status and summary.", emptyList()) }
        val parsed = FinishTool.parse(call.arguments)
            ?: run { malformed += 1; return reject("finish_task needs status = completed | blocked | failed | awaiting_approval | incomplete.", emptyList()) }
        val request = if (parsed.summary.isBlank() && streamedText.isNotBlank()) parsed.copy(summary = streamedText.trim()) else parsed
        return decide(request)
    }

    /** A plain-text final in an enforced run is treated as an implicit `completed` claim. */
    fun implicit(text: String): GateResult {
        implicitClaim = true
        return decide(FinishRequest(FinishStatus.COMPLETED, text.trim()))
    }

    /** Honest terminal used when another runtime mechanism already gave up (e.g. stalled promises). */
    fun incomplete(text: String): GateResult.Publish = publish(FinishStatus.INCOMPLETE, text, evaluate(FinishRequest(FinishStatus.INCOMPLETE, text)), verified = false)

    private fun evaluate(request: FinishRequest) = FinishVerifier.evaluate(context(), request)

    private fun decide(request: FinishRequest): GateResult {
        if (request.status == FinishStatus.COMPLETED) {
            if (policy.requireExecution && com.omnidev.workspace.domain.engine.UnfulfilledPromiseDetector.isUnfulfilled(request.summary))
                return reject("A promise is not execution evidence. Perform the pending step or report the blocker.", request.claims)
            val unresolved = additionalProblems()
            if (unresolved.isNotEmpty()) return reject("Unresolved resource failures: " + unresolved.joinToString("; ").take(1200), request.claims, request)
            val refused = refusedOperations()
            if (refused.isNotEmpty()) return reject(
                "A refused operation is still outstanding: " + refused.joinToString("; ").take(600) +
                    " Re-issue it for that same operation, or report it as not done.",
                request.claims, request
            )
            if (request.summary.trimStart().startsWith("Submitted calls:", ignoreCase = true))
                return reject("Return the requested results in the user's language. A submitted-call transcript is not a result.", request.claims)
            val track = com.omnidev.workspace.domain.engine.SpotifyPlayback.requested(state.goal)
            if (track != null && !com.omnidev.workspace.domain.engine.SpotifyPlayback.verified(track, ledger.latestMediaObservation))
                return reject("Search Spotify for the named track and artist. Verify the Spotify session is playing that track with media_control info, or report the blocker.", request.claims)
            val source = com.omnidev.workspace.domain.engine.ExecutionEnvironmentContext.followupRepository(state.goal)
            if (source != null && ledger.snapshot().none { ref ->
                val fields = ref.target.split(' ')
                ref.tool == "github_manager" && ref.outcome == RunEvidenceLedger.Outcome.OK &&
                    fields.any { it.equals("repo=$source", true) } && "action=read_file" in fields
            }) return reject("Inspect relevant files in $source before explaining their implementation.", request.claims)
            val missing = ledger.missingSteps(state.goal) + ledger.unresolvedPostconditionSteps()
            if (missing.isNotEmpty()) return reject(missing.joinToString(" "), request.claims)
            if (com.omnidev.workspace.domain.engine.VideoRequest.tracked(state.goal) &&
                com.omnidev.workspace.domain.engine.VideoRequest.needsSummary(state.goal) &&
                request.summary.trim().count { it.isLetterOrDigit() } < 24)
                return reject("Return a substantive summary of the observed video content.", request.claims)
        }
        val repo = com.omnidev.workspace.domain.engine.ExecutionEnvironmentContext.readmeRepository(state.goal)
        if (repo != null && request.status == FinishStatus.COMPLETED && ledger.snapshot().none { ref ->
            val fields = ref.target.split(' ')
            ref.tool == "github_manager" && ref.outcome == RunEvidenceLedger.Outcome.OK &&
                "action=read_file" in fields && "path=README.md" in fields && fields.any { it.equals("repo=$repo", true) }
        }) return reject("Read README.md from $repo with github_manager read_file, or report the blocker.", request.claims)
        if (repo != null && request.status == FinishStatus.COMPLETED &&
            Regex("""(?i)(?<![\p{L}\p{N}_])(?:in detail|detailed|entire|whole|بالتفصيل|بالكامل|كله|كلها|كامل)(?![\p{L}\p{N}_])""").containsMatchIn(state.goal)) {
            val pages = ledger.snapshot().asSequence().filter {
                val fields = it.target.split(' ')
                it.outcome == RunEvidenceLedger.Outcome.OK && it.tool == "github_manager" &&
                    "action=read_file" in fields && "path=README.md" in fields && fields.any { field -> field.equals("repo=$repo", true) }
            }.mapNotNull {
                val parts = it.target.substringAfterLast(" page=", "").split(':', limit = 3)
                val start = parts.first().toIntOrNull() ?: return@mapNotNull null
                val end = parts.getOrNull(1) ?: return@mapNotNull null
                parts.getOrNull(2) to (start to end)
            }.groupBy({ it.first }, { it.second })
            val nextLines = pages.mapValues { (revision, ranges) -> nextReadmeLine(ranges, revision != null) }
            if (null !in nextLines.values) {
                val best = nextLines.entries.maxByOrNull { it.value ?: 1 }
                val nextUnread = best?.value ?: 1
                val revision = best?.key?.takeIf { nextUnread > 1 }
                val cursor = "start_line=$nextUnread" + (revision?.let { " and file_sha256=$it" } ?: "")
                return reject("Read README.md in $repo using $cursor. Report partial coverage if unavailable.", request.claims)
            }
        }
        val eval = evaluate(request)
        if (eval.accepted) {
            state.noteFinishAttempt(request.claims, null)
            return publish(request.status, request.summary, eval, verified = request.status == FinishStatus.COMPLETED)
        }
        return reject(eval.problems.joinToString("; "), request.claims, request, eval)
    }

    private fun nextReadmeLine(ranges: List<Pair<Int, String>>, versioned: Boolean): Int? {
        // A single first page through EOF is self-contained, even for older unversioned receipts.
        if (!versioned) return if ((1 to "end") in ranges) null else 1
        var nextUnread = 1
        for ((start, end) in ranges.sortedBy { it.first }) {
            if (start > nextUnread) break
            if (end == "end") return null
            nextUnread = maxOf(nextUnread, end.toIntOrNull() ?: continue)
        }
        return nextUnread
    }

    private fun reject(reason: String, claims: List<CriterionClaim>, request: FinishRequest? = null, eval: Evaluation? = null): GateResult {
        rejections += 1
        state.noteFinishAttempt(
            claims, reason,
            eval?.results.orEmpty()
                .filter { !it.met && it.criterion.source == AcceptanceCriterion.Source.TASK }
                .map { it.criterion.text }
        )
        if (rejections > maxRejections) {
            // Never silent success: downgrade and say why, using the model's own text as the body.
            val body = request?.summary.orEmpty().ifBlank { "The run stopped without a verifiable result." }
            val text = "$body\n\nRuntime: completion could not be verified (${reason.take(300)})."
            val e = eval ?: Evaluation(false, emptyList(), listOf(reason))
            return publish(FinishStatus.INCOMPLETE, text, e, verified = false)
        }
        return GateResult.Reject(
            "FINISH_REJECTED ($rejections/$maxRejections): $reason. " +
                "Do the missing work with tools, then call finish_task again" +
                (if (state.taskCriteria.isNotEmpty()) " with 'A1 => id' lines" else "") +
                ", or finish with status=blocked/failed/incomplete and the exact reason. Do not claim anything the RUN STATE ledger does not show."
        )
    }

    private fun publish(status: FinishStatus, summary: String, eval: Evaluation, verified: Boolean): GateResult.Publish {
        val evidence = ledger.snapshot().takeLast(200)
        val readContentEvidence = ledger.readContentEvidenceSnapshot().filter { proof ->
            evidence.any { it.citeId == proof.citeId }
        }
        val text = if (status == FinishStatus.COMPLETED || summary.startsWith(status.label)) summary
        else "${status.label} $summary"
        return GateResult.Publish(
            status, text,
            CompletionReport(identity.runId, identity.workerId, status, summary, verified, eval.results, evidence,
                eval.problems, CompletionReport.digest(evidence, readContentEvidence),
                FinishStats(rejections, malformed, implicitClaim), readContentEvidence)
        )
    }
}

/** Coordinator-side re-check of a worker's report. Never trusts the worker's prose. */
object WorkerEvidenceReview {
    /** [terminal] is set when the worker ended honestly in a non-success state; such a result must not be retried blindly. */
    data class Review(val accepted: Boolean, val reason: String?, val terminal: FinishStatus? = null)

    fun review(
        report: CompletionReport?,
        expectedWorkerId: String,
        taskCriteria: List<String>,
        requireExecution: Boolean,
        legacyToolEvidencePresent: Boolean,
        expectedRunId: String? = null,
        requireAction: Boolean = false,
        /** Successful tool results the coordinator itself saw on the event stream, per tool name. */
        observedOkByTool: Map<String, Int>? = null
    ): Review {
        if (report == null) {
            return Review(false, if (legacyToolEvidencePresent)
                "worker returned no completion report; legacy observations are not completion proof"
            else "worker returned no completion report")
        }
        if (report.status != FinishStatus.COMPLETED) {
            val terminal = report.status.takeIf { it != FinishStatus.INCOMPLETE }
            return Review(false, "worker ended ${report.status.wire}: ${report.summary.take(200)}", terminal)
        }
        if (!report.verified) return Review(false, "worker's completion was not verified by its runtime")
        if (report.workerId != expectedWorkerId) return Review(false, "report belongs to another worker (${report.workerId})")
        if (expectedRunId != null && report.runId != expectedRunId) return Review(false, "report belongs to another run (${report.runId})")
        if (report.ledgerDigest != CompletionReport.digest(report.evidence, report.readContentEvidence)) return Review(false, "evidence digest mismatch")
        if (report.evidence.any { it.runId != report.runId || it.workerId != report.workerId }) return Review(false, "evidence from another run")
        if (report.readContentEvidence.map { it.citeId }.distinct().size != report.readContentEvidence.size ||
            report.readContentEvidence.any { proof ->
                val ref = report.evidence.firstOrNull { it.citeId == proof.citeId }
                ref == null || ref.outcome != com.omnidev.workspace.domain.engine.RunEvidenceLedger.Outcome.OK ||
                    ref.kind != EvidenceKinds.Kind.READ || EvidenceKinds.pathOf(ref.target) != proof.path
            }) return Review(false, "invalid read-content evidence")
        // A self-consistent digest proves nothing about what really ran: cross-check against what the coordinator observed.
        if (observedOkByTool != null) {
            val claimed = report.evidence.filter { it.outcome == com.omnidev.workspace.domain.engine.RunEvidenceLedger.Outcome.OK }
                .groupingBy { it.tool }.eachCount()
            val unseen = claimed.filter { (tool, n) -> n > (observedOkByTool[tool] ?: 0) }.keys
            if (unseen.isNotEmpty()) return Review(false, "evidence for ${unseen.joinToString()} was not observed by the coordinator")
        }
        val claims = report.criteria.filter { it.criterion.source != AcceptanceCriterion.Source.RUNTIME }
            .map { CriterionClaim(if (it.criterion.source == AcceptanceCriterion.Source.TASK) it.criterion.id else "", it.criterion.text, it.evidenceIds) }
        val eval = FinishVerifier.evaluate(
            VerificationContext(
                report.runId, report.workerId, report.evidence, requireExecution, taskCriteria, requireAction,
                readContentEvidence = report.readContentEvidence.associateBy { it.citeId }
            ),
            FinishRequest(FinishStatus.COMPLETED, report.summary, claims = claims)
        )
        return if (eval.accepted) Review(true, null) else Review(false, eval.problems.joinToString("; ").take(300))
    }
}

/**
 * Keeps the finish-protocol branches out of AgentPipeline's giant flow lambda (it is already close
 * to the JVM method-size limit; see PipelineRecovery). Returns either a result to publish or the
 * messages to append before the next turn.
 */
object FinishDispatch {
    class Step(val publish: GateResult.Publish?, val append: List<com.omnidev.workspace.data.model.ChatMessage>)

    private const val MIXED = "FINISH_REJECTED: finish_task must be called alone. No tool in this batch ran; run the other tools first, then call finish_task by itself."

    fun explicit(gate: FinishGate, call: ToolCall, response: com.omnidev.workspace.data.model.CompletionResponse): Step {
        val mixed = response.toolCalls.size > 1
        val verdict = if (mixed) null else gate.explicit(call, response.content)
        if (verdict is GateResult.Publish) return Step(verdict, emptyList())
        val feedback = (verdict as? GateResult.Reject)?.feedback ?: MIXED
        val results = response.toolCalls.map { c ->
            com.omnidev.workspace.data.model.ToolCallResult(
                c.id, c.name, if (c === call) feedback else "Skipped: batch rejected with finish_task; nothing ran.", true
            )
        }
        return Step(null, listOf(
            com.omnidev.workspace.data.model.ChatMessage(
                role = com.omnidev.workspace.data.model.MessageRole.ASSISTANT,
                content = response.content, toolCalls = response.toolCalls
            ),
            com.omnidev.workspace.data.model.ChatMessage(
                com.omnidev.workspace.data.model.MessageRole.TOOL, feedback, toolResults = results
            )
        ))
    }

    fun implicit(gate: FinishGate, text: String): Step {
        if (text.startsWith(INCOMPLETE_PREFIX)) return Step(gate.incomplete(text), emptyList())
        return when (val verdict = gate.implicit(text)) {
            is GateResult.Publish -> Step(verdict, emptyList())
            is GateResult.Reject -> Step(null, listOf(
                com.omnidev.workspace.data.model.ChatMessage(com.omnidev.workspace.data.model.MessageRole.ASSISTANT, text),
                com.omnidev.workspace.data.model.ChatMessage(com.omnidev.workspace.data.model.MessageRole.USER, verdict.feedback)
            ))
        }
    }

    // Same literal as PipelineRecovery.INCOMPLETE_PREFIX (pinned by a unit test).
    const val INCOMPLETE_PREFIX = "[Incomplete]"
}
