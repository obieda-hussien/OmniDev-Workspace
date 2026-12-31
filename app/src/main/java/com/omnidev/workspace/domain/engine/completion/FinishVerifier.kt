package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.data.tools.ToolParameter
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.domain.engine.RunEvidenceLedger.Outcome

/** The control tool. It is intercepted by the runtime and never reaches ToolManager. */
object FinishTool {
    const val NAME = "finish_task"

    val DEFINITION = ToolDefinition(
        NAME,
        "End the task. The runtime checks your claim against real tool results; 'completed' without matching evidence is rejected. Call it alone, never together with other tools.",
        listOf(
            ToolParameter("status", "string", "completed | blocked | failed | awaiting_approval | incomplete", required = true,
                allowedValues = FinishStatus.entries.map { it.wire }),
            ToolParameter("summary", "string", "Result for the user in the user's language: what was done, what was not, exact errors.", required = true),
            ToolParameter("evidence", "string", "Ids from RUN STATE LEDGER that prove the work, comma separated.", required = false),
            ToolParameter("criteria", "string", "One line per acceptance item: 'A1 => id1,id2'. Required when RUN STATE lists acceptance items.", required = false)
        )
    )

    fun parse(arguments: Map<String, String>): FinishRequest? {
        val status = FinishStatus.parse(arguments["status"]) ?: return null
        return FinishRequest(
            status = status,
            summary = arguments["summary"].orEmpty().trim(),
            evidenceIds = splitIds(arguments["evidence"].orEmpty()),
            claims = parseClaims(arguments["criteria"].orEmpty())
        )
    }

    internal fun splitIds(raw: String): List<String> =
        raw.split(Regex("[,;\\s]+")).map { it.trim().trim('[', ']', '"', '\'', '`') }.filter { it.isNotBlank() }.distinct()

    internal fun parseClaims(raw: String): List<CriterionClaim> = raw.lineSequence().mapNotNull { line ->
        val text = line.trim().trimStart('-', '*', '•', ' ')
        if (text.isBlank()) return@mapNotNull null
        val cut = Regex("=>|->|::|\\|").find(text)
        val left = (cut?.let { text.substring(0, it.range.first) } ?: text).trim()
        val right = cut?.let { text.substring(it.range.last + 1) }.orEmpty()
        val key = Regex("^[Aa](\\d+)\\b").find(left)?.let { "A" + it.groupValues[1] } ?: ""
        CriterionClaim(key, left.take(200), splitIds(right))
    }.toList()
}

data class FinishRequest(
    val status: FinishStatus,
    val summary: String,
    val evidenceIds: List<String> = emptyList(),
    val claims: List<CriterionClaim> = emptyList()
)

data class VerificationContext(
    val runId: String,
    val workerId: String?,
    val evidence: List<EvidenceRef>,
    /** What this run must prove. The verifier reads it and never adds to it. */
    val contract: CompletionContract,
    /** Task acceptance items; they are numbered A1..An in order. */
    val taskCriteria: List<String> = emptyList(),
    val planProblems: List<String> = emptyList(),
    /** Typed read-content proofs, keyed by the same cite id as their EvidenceRef. */
    val readContentEvidence: Map<String, ReadContentEvidence> = emptyMap()
) {
    /** Callers that already decided the two requirements upstream state them as the contract. */
    constructor(
        runId: String,
        workerId: String?,
        evidence: List<EvidenceRef>,
        requireExecution: Boolean,
        taskCriteria: List<String> = emptyList(),
        requireAction: Boolean = false,
        planProblems: List<String> = emptyList(),
        readContentEvidence: Map<String, ReadContentEvidence> = emptyMap()
    ) : this(runId, workerId, evidence, CompletionContract.fromFlags(requireExecution, requireAction),
        taskCriteria, planProblems, readContentEvidence)
}

data class Evaluation(
    val accepted: Boolean,
    val results: List<CriterionResult>,
    val problems: List<String>
)

/** Pure checks of a finish claim against runtime-produced evidence. No model output is trusted here. */
object FinishVerifier {
    private val FILE_METADATA_READS = setOf("file_info", "god_stat_file", "god_list_directory", "find_files")

    fun evaluate(ctx: VerificationContext, request: FinishRequest): Evaluation {
        val problems = ArrayList<String>()
        if (request.summary.isBlank()) problems += "summary is empty; state what was done or why you stopped"
        if (request.status != FinishStatus.COMPLETED) {
            return Evaluation(problems.isEmpty(), emptyList(), problems)
        }

        val results = ArrayList<CriterionResult>()
        if (ctx.planProblems.isNotEmpty()) {
            results += CriterionResult(AcceptanceCriterion("R5", "Structured plan steps verified", AcceptanceCriterion.Source.RUNTIME), false,
                reason = "Unverified dependency plan")
            problems += ctx.planProblems.take(24)
        }
        val byId = HashMap<String, EvidenceRef>()
        ctx.evidence.forEach { ref -> byId[ref.citeId] = ref; byId["#" + ref.seq] = ref }

        // 1. Every cited id must be a real, successful entry of THIS run (and worker).
        val cited = (request.evidenceIds + request.claims.flatMap { it.evidenceIds }).distinct()
        val invalid = cited.mapNotNull { raw ->
            val ref = byId[normalize(raw)] ?: return@mapNotNull "$raw (unknown id)"
            when {
                ref.runId != ctx.runId || ref.workerId != ctx.workerId -> "$raw (belongs to another run)"
                ref.outcome != Outcome.OK -> "$raw (${ref.tool} ended ${ref.outcome.name}, not OK)"
                ref.tool == "discover_tools" -> "$raw (discovery is not execution evidence)"
                else -> null
            }
        }
        if (invalid.isNotEmpty()) problems += "invalid evidence: " + invalid.joinToString("; ")

        val ownedEvidence = ctx.evidence.filter { it.runId == ctx.runId && it.workerId == ctx.workerId }
        val ok = ownedEvidence.filter { it.outcome == Outcome.OK && it.tool != "discover_tools" }

        // 2. Runtime-owned baseline criteria.
        if (ctx.contract.requiresToolExecution) {
            val met = ok.isNotEmpty()
            results += CriterionResult(AcceptanceCriterion("R1", "At least one tool call really succeeded", AcceptanceCriterion.Source.RUNTIME), met,
                ok.takeLast(3).map { it.citeId }, if (met) null else "no successful tool call exists in this run")
            if (!met) problems += "no successful tool call exists in this run, so nothing was actually executed"
        }
        if (ctx.contract.requiresImplementation) {
            val acted = ok.filter { it.kind == EvidenceKinds.Kind.MUTATION || it.kind == EvidenceKinds.Kind.ACTION }
            // A run that tapped and missed did not "only read", so name the action that did not land.
            val missed = if (acted.isEmpty()) deviceActionMiss(ownedEvidence) else null
            val reason = when {
                acted.isNotEmpty() -> null
                missed != null -> "the device action did not land: $missed"
                else -> "only reads succeeded"
            }
            results += CriterionResult(AcceptanceCriterion("R4", "At least one successful non-read action (implementation work)", AcceptanceCriterion.Source.RUNTIME),
                acted.isNotEmpty(), acted.takeLast(3).map { it.citeId }, reason)
            if (acted.isEmpty()) {
                problems += if (missed != null)
                    "this is implementation work but the device action did not land: $missed, so nothing was changed"
                else "this is implementation work but only read calls succeeded, so nothing was changed or run"
            }
        }
        val open = openErrors(ownedEvidence)
        results += CriterionResult(AcceptanceCriterion("R2", "No unresolved tool failure", AcceptanceCriterion.Source.RUNTIME), open.isEmpty(),
            open.map { it.citeId }, if (open.isEmpty()) null else "unresolved: " + open.joinToString { "${it.citeId} ${it.tool}" })
        if (open.isNotEmpty()) problems += "unresolved failures: " + open.joinToString { "${it.citeId} (${it.tool})" } + "; fix or report them as blocked/failed"
        val unread = unverifiedMutations(ownedEvidence)
        results += CriterionResult(AcceptanceCriterion("R3", "Edits were read back", AcceptanceCriterion.Source.RUNTIME), unread.isEmpty(),
            unread.map { it.citeId }, if (unread.isEmpty()) null else "not read back: " + unread.joinToString { it.target.ifBlank { it.tool } })
        if (unread.isNotEmpty()) problems += "changed but never read back: " + unread.joinToString { "${it.citeId} ${it.tool} ${it.target}".trim() }

        // 3. Task acceptance items must each be claimed with valid evidence.
        ctx.taskCriteria.forEachIndexed { index, text ->
            val key = "A" + (index + 1)
            val claim = request.claims.firstOrNull { it.key == key }
            val valid = claim?.evidenceIds.orEmpty().mapNotNull { id ->
                byId[normalize(id)]?.takeIf { it.outcome == Outcome.OK && it.runId == ctx.runId && it.workerId == ctx.workerId }
            }
            val requiredPath = requiredReadPath(text)
            val matching = if (requiredPath == null) valid else valid.filter { ref ->
                val pathMatches = ref.kind == EvidenceKinds.Kind.READ &&
                    sameFileTarget(requiredPath, EvidenceKinds.pathOf(ref.target), ctx.evidence)
                val contentMatches = requiredContent(text)?.let { expected ->
                    ctx.readContentEvidence[ref.citeId]?.let { proof ->
                        sameFileTarget(requiredPath, proof.path, ctx.evidence) &&
                            proof.matchesRequiredContent(expected)
                    } ?: false
                } ?: true
                pathMatches && contentMatches
            }
            val met = claim != null && matching.isNotEmpty()
            val validIds = matching.map { it.citeId }
            results += CriterionResult(AcceptanceCriterion(key, text, AcceptanceCriterion.Source.TASK), met, validIds,
                if (met) null else if (claim == null) "not claimed" else if (requiredPath != null)
                    "no successful read evidence for the requested file and required content" else "no valid evidence")
            // Name the part that did not happen: "A2 has no evidence" makes the reader go and look
            // up which part A2 was.
            if (!met) problems += "acceptance item $key (${text.take(120)}) has no valid evidence"
        }

        // 4. Extra criteria the model declared must be backed too.
        request.claims.filter { it.key.isBlank() }.forEachIndexed { i, claim ->
            val valid = claim.evidenceIds.filter { id -> byId[normalize(id)]?.outcome == Outcome.OK }
            val met = valid.isNotEmpty()
            results += CriterionResult(AcceptanceCriterion("M${i + 1}", claim.text, AcceptanceCriterion.Source.MODEL), met, valid,
                if (met) null else "no valid evidence")
            if (!met) problems += "declared criterion '${claim.text.take(60)}' cites no valid evidence"
        }
        return Evaluation(problems.isEmpty(), results, problems.distinct())
    }

    /**
     * The last device action that ran and did not succeed, described from its ledger target. Returns null
     * when no device action was attempted, so a read-only run keeps the plain wording.
     */
    private fun deviceActionMiss(evidence: List<EvidenceRef>): String? {
        val attempt = evidence.lastOrNull { ref ->
            ref.kind == EvidenceKinds.Kind.ACTION &&
                (ref.tool == "semantic_ui" || ref.tool == "ui_automation") &&
                ref.outcome != Outcome.OK
        } ?: return null
        val fields = attempt.target.split(' ').filter { it.isNotBlank() }
        val action = fields.firstOrNull { it.startsWith("action=") }?.removePrefix("action=")
            ?: return "${attempt.tool} ended ${attempt.outcome.name}"
        val rest = fields.filterNot { it.startsWith("action=") }.joinToString(" ")
        return (if (rest.isBlank()) action else "$action $rest") + " ended ${attempt.outcome.name}"
    }

    /** Only a later successful recovery of the recorded operation closes its error. */
    fun openErrors(evidence: List<EvidenceRef>): List<EvidenceRef> = evidence.filterIndexed { index, e ->
        e.outcome == Outcome.ERROR && evidence.drop(index + 1).none { later ->
            later.outcome == Outcome.OK && later.runId == e.runId && later.workerId == e.workerId &&
                ((later.tool == e.tool && EvidenceKinds.matchesRecoveryTarget(e.tool, e.target, later.target)) ||
                    com.omnidev.workspace.domain.engine.VideoProgress.resolves(e.tool, e.target, e.seq, later.tool, later.target))
        }
    }

    /** Last successful mutation per path that lacks a later successful read of that path. */
    fun unverifiedMutations(evidence: List<EvidenceRef>): List<EvidenceRef> {
        val lastByPath = LinkedHashMap<String, EvidenceRef>()
        evidence.filter { it.kind == EvidenceKinds.Kind.MUTATION && it.outcome == Outcome.OK }
            .forEach { lastByPath[EvidenceKinds.pathOf(it.target) ?: "*"] = it }
        return lastByPath.values.filter { m ->
            val path = EvidenceKinds.pathOf(m.target)
            // Unknown targets are unverifiable: an unrelated or pathless read is not proof.
            path == null || evidence.none { r ->
                r.seq > m.seq && r.kind == EvidenceKinds.Kind.READ && r.outcome == Outcome.OK &&
                    r.tool !in FILE_METADATA_READS && EvidenceKinds.pathOf(r.target) == path
            }
        }
    }

    private fun requiredReadPath(criterion: String): String? {
        val match = Regex("""(?i)(?:read|open|inspect|review|load|cat|اقرأ|اقرا|افتح|راجع)\s+(?:the\s+(?:file\s+)?|الملف\s+|ملف\s+)?[\x60"']?([A-Za-z0-9_./-]+\.[A-Za-z0-9_-]{1,12})""").find(criterion)
            ?: return null
        val candidate = match.groupValues[1]
        // A URL is not a local/repository file target. Leave URL-only criteria on the legacy
        // evidence path, but still enforce an ordinary file path elsewhere in the same criterion.
        if (Regex("""(?i)^(?:[a-z][a-z0-9+.-]*://|www\.)""").containsMatchIn(candidate) ||
            Regex("""(?i)^[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+(?:/|[?#])""").containsMatchIn(candidate)) return null
        return candidate.replace('\\', '/').removePrefix("./").trimEnd('.', ',', ';', ':')
    }
    private fun requiredContent(criterion: String): String? =
        Regex("""(?i)(?:containing|contains|with content|must contain|يحتوي على|متضمن)\s+[`"']([^\`"']{1,80})[`"']""")
            .find(criterion)?.groupValues?.get(1)

    private fun sameFileTarget(requested: String, actual: String?, evidence: List<EvidenceRef>): Boolean {
        if (actual.isNullOrBlank()) return false
        val expected = requested.trimStart('/').lowercase()
        val observed = actual.replace('\\', '/').trimStart('/').lowercase()
        if (expected.contains('/')) return observed == expected || observed.endsWith("/$expected")
        val matches = evidence.asSequence()
            .filter { it.kind == EvidenceKinds.Kind.READ && it.outcome == Outcome.OK }
            .mapNotNull { EvidenceKinds.pathOf(it.target) }
            .filter { it.substringAfterLast('/').equals(expected, ignoreCase = true) }
            .map { it.replace('\\', '/').trimStart('/').lowercase() }.distinct().toList()
        return observed.substringAfterLast('/') == expected && matches.size == 1 && matches.single() == observed
    }

    private fun normalize(raw: String) = raw.trim().trim('[', ']', '"', '\'', '`').let {
        if (it.all(Char::isDigit) && it.isNotEmpty()) "#$it" else it
    }
}
