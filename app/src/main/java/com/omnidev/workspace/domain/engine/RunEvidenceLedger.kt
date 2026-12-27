package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import com.omnidev.workspace.data.tools.ActionPostcondition
import com.omnidev.workspace.data.tools.ParseOutcome
import com.omnidev.workspace.domain.engine.completion.EvidenceKinds
import com.omnidev.workspace.domain.engine.completion.EvidenceRef
import com.omnidev.workspace.domain.engine.completion.ReadContentEvidence

/**
 * Deterministic record of what tools actually did during one run.
 *
 * It is never summarized by a model, so it survives context compaction unchanged. It is used to
 * (1) pin ground truth into compacted context, (2) fact-check the draft final answer, and
 * (3) flag file names/paths in the final answer that no tool ever returned.
 */
class RunEvidenceLedger(
    /** Identity stamped on every entry; evidence from another run can never match this ledger. */
    val runId: String = "",
    val workerId: String? = null
) {
    /**
     * The finish runtime of this run. Reached through the ledger so AgentPipeline's flow lambda keeps no
     * extra long-lived local (every one is saved and restored at each suspension point).
     */
    lateinit var fin: com.omnidev.workspace.domain.engine.completion.FinishRuntime

    @kotlinx.serialization.Serializable
    enum class Outcome { OK, EMPTY, ERROR, SKIPPED }

    data class Entry(
        val seq: Int,
        val tool: String,
        val target: String,
        val outcome: Outcome,
        val evidence: String,
        // Added for the finish protocol. Defaults keep every existing constructor call valid.
        val callId: String = "",
        val kind: EvidenceKinds.Kind = EvidenceKinds.Kind.OTHER,
        val correctionOrigin: String? = null,
        /** The action ran, but the goal it declared was not observed on the screen. */
        val postconditionFailed: Boolean = false
    )

    private var video: VideoProgress? = null

    @Synchronized internal fun trackGoal(goal: String) {
        video = if (VideoRequest.tracked(goal)) VideoProgress(goal) else null
    }

    @Synchronized internal fun missingSteps(goal: String): List<String> =
        DeviceWorkflow.missing(goal, snapshot()) + video?.missing().orEmpty()

    private val entries = ArrayList<Entry>()
    private val readContentByCiteId = LinkedHashMap<String, ReadContentEvidence>()
    private var readContentChars = 0
    private val corpus = StringBuilder()
    private val videoLinks = linkedSetOf<String>()
    private var seq = 0

    @Synchronized
    fun size(): Int = entries.size

    internal var latestMediaObservation: String = ""
        private set

    /**
     * Restores evidence persisted by an earlier part of the SAME task when a run is resumed. Only entries
     * the task store proved SUCCEEDED arrive as OK; failed, unknown and interrupted side effects arrive as
     * ERROR and skipped ones as SKIPPED, so nothing uncertain can satisfy the finish gate.
     */
    @Synchronized
    fun restore(restored: List<com.omnidev.workspace.domain.taskstate.ResumeEntry>) {
        restored.forEach { e ->
            seq += 1
            entries += Entry(seq, e.tool, e.target, e.outcome, e.evidence, e.callId, e.kind)
        }
    }

    @Synchronized
    fun record(call: ToolCall, result: ToolCallResult, classification: String? = null) {
        val output = result.output
        if (call.name == "media_control" && call.arguments["action"].equals("info", ignoreCase = true)) {
            latestMediaObservation = if (result.isError) "" else output
        }
        val trimmed = output.trim()
        val wasNotExecuted = result.isError && (
            classification == "TOOL_DEPENDENCY_MISSING" ||
            trimmed.startsWith("Skipped:", ignoreCase = true) ||
                trimmed.startsWith("Skipped retry", ignoreCase = true) ||
                listOf(
                    "TOOL_NOT_EXPOSED",
                    "AMBIGUOUS_TOOL_CONTRACT",
                    "INVALID_TOOL_ARGUMENTS",
                    "INVALID_TOOL_BATCH",
                    "BATCH_PREFLIGHT_BLOCKED",
                    "OPERATION_UNRESOLVED"
                ).any { marker -> trimmed.contains(marker, ignoreCase = true) }
            )
        val outcome = when {
            wasNotExecuted -> Outcome.SKIPPED
            result.isError -> Outcome.ERROR
            com.omnidev.workspace.data.tools.ToolExecutionSemantics.isEmptyObservation(output) -> Outcome.EMPTY
            else -> Outcome.OK
        }
        seq += 1
        if (outcome == Outcome.ERROR) video?.failed(call, seq)
        val receipt = if (outcome == Outcome.OK) video?.recoveredSearch(call, output).orEmpty() else ""
        val target = describeArguments(call.name, call.arguments, trimmed.takeIf { outcome == Outcome.OK }) + receipt
        val kind = EvidenceKinds.classify(call.name, call.arguments)
        entries += Entry(
            seq = seq,
            tool = call.name,
            target = target,
            outcome = outcome,
            evidence = trimmed.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(140),
            callId = call.id,
            kind = kind,
            correctionOrigin = call.correctionOrigin,
            postconditionFailed = classification == POSTCONDITION_FAILED
        )
        if (outcome == Outcome.OK && kind == EvidenceKinds.Kind.READ) {
            extractReadContentEvidence(call.name, call.arguments, target, output, call.id.ifBlank { "#$seq" })
                ?.let { proof ->
                    val proofChars = proof.lines.sumOf { it.length + 1 }
                    if (proof.citeId !in readContentByCiteId && proofChars <= MAX_READ_CONTENT_TOTAL_CHARS) {
                        while (readContentByCiteId.isNotEmpty() &&
                            (readContentByCiteId.size >= MAX_READ_CONTENT_PROOFS ||
                                readContentChars + proofChars > MAX_READ_CONTENT_TOTAL_CHARS)) {
                            val oldest = readContentByCiteId.entries.first()
                            readContentChars -= oldest.value.lines.sumOf { it.length + 1 }
                            readContentByCiteId.remove(oldest.key)
                        }
                        if (readContentByCiteId.size < MAX_READ_CONTENT_PROOFS &&
                            readContentChars + proofChars <= MAX_READ_CONTENT_TOTAL_CHARS) {
                            readContentByCiteId[proof.citeId] = proof
                            readContentChars += proofChars
                        }
                    }
                }
        }
        // Only successful, non-empty tool output can confirm a file/path. Error and empty
        // outputs remain in the ledger but cannot validate a claimed read or listing.
        if (outcome == Outcome.OK) {
            if (call.name == VideoRequest.SOCIAL &&
                call.arguments["action"]?.trim()?.lowercase() in VIDEO_LINK_ACTIONS) {
                LINK.findAll(output).forEach { videoLinks += it.value.trimEnd('.', ',', ')', '"', '\'') }
                while (videoLinks.size > MAX_VIDEO_LINKS) videoLinks.remove(videoLinks.first())
            }
            video?.observe(call, result)
            corpus.append('\n').append(output.take(MAX_OUTPUT_IN_CORPUS))
        }
        if (corpus.length > MAX_CORPUS_CHARS) corpus.delete(0, corpus.length - MAX_CORPUS_CHARS)
    }

    /** Bounded snippets from ledger entries, kept separate from EvidenceRef's identity/metadata contract. */
    @Synchronized
    internal fun snippetsByCiteId(): Map<String, String> = entries.associate { entry ->
        (entry.callId.ifBlank { "#${entry.seq}" }) to entry.evidence
    }
    /** Typed file-content proof, extracted before display snippets are clipped. */
    @Synchronized
    internal fun readContentEvidenceByCiteId(): Map<String, ReadContentEvidence> = readContentByCiteId.toMap()

    @Synchronized
    internal fun readContentEvidenceSnapshot(): List<ReadContentEvidence> = readContentByCiteId.values.toList()

    /** Immutable, runtime-produced view of every entry; the only evidence a finish request can cite. */
    @Synchronized
    fun snapshot(): List<EvidenceRef> = entries.map { e ->
        EvidenceRef(e.callId, e.seq, e.tool, e.target, e.outcome, e.kind, runId, workerId)
    }

    /**
     * The video links this run actually saw in a video result: a search hit or a get_info answer.
     *
     * Narrow on purpose. A link that appeared inside some other tool's output - a fetched page, a
     * message body - was written by whoever wrote that page, and a run that plays it is acting on
     * their argument rather than the user's.
     */
    @Synchronized
    fun videoLinks(): Set<String> = videoLinks.toSet()

    /**
     * Compact id-bearing view for the per-turn RUN STATE block: the ids a model may cite, newest last,
     * plus unresolved problems. Unlike [render] it is sized for every request, not just compaction.
     */
    @Synchronized
    fun renderCitable(maxLines: Int = 10): String {
        if (entries.isEmpty()) return "(no tool has run yet)"
        val problems = entries.filter { it.outcome == Outcome.ERROR || it.outcome == Outcome.EMPTY }
            .takeLast(maxLines / 2)
        val recent = entries.takeLast(maxLines)
        val shown = (problems + recent).distinctBy { it.seq }.sortedBy { it.seq }
        return buildString {
            appendLine("${entries.size} calls: OK=${entries.count { it.outcome == Outcome.OK }}, EMPTY=${entries.count { it.outcome == Outcome.EMPTY }}, ERROR=${entries.count { it.outcome == Outcome.ERROR }}, SKIPPED=${entries.count { it.outcome == Outcome.SKIPPED }}")
            shown.forEach { e ->
                append(e.callId.ifBlank { "#" + e.seq }).append(' ').append(e.tool)
                if (e.target.isNotBlank()) append(' ').append(e.target)
                e.correctionOrigin?.let { append(" [corrected from ").append(it).append(']') }
                append(" -> ").append(e.outcome.name)
                if (e.evidence.isNotBlank()) append(": ").append(e.evidence.take(90))
                appendLine()
            }
        }.trimEnd()
    }

    /** Model-facing block, pinned after compaction. Must start with "[RUN LEDGER". */
    @Synchronized
    fun render(maxOk: Int = 30, maxProblems: Int = 25): String {
        if (entries.isEmpty()) return ""
        val problems = entries.filter { it.outcome != Outcome.OK }.takeLast(maxProblems)
        val ok = entries.filter { it.outcome == Outcome.OK }
        val recentOk = ok.takeLast(maxOk)
        val olderOk = ok.dropLast(recentOk.size)
        val shown = (problems + recentOk).distinctBy { it.seq }.sortedBy { it.seq }
        return buildString {
            appendLine("[RUN LEDGER — deterministic record of tool calls that really ran in this run. Authoritative: never deny an action listed here, never claim an action that is not listed, never report EMPTY/ERROR as success.]")
            appendLine("Totals: ${entries.size} calls; OK=${entries.count { it.outcome == Outcome.OK }}, EMPTY=${entries.count { it.outcome == Outcome.EMPTY }}, ERROR=${entries.count { it.outcome == Outcome.ERROR }}, SKIPPED=${entries.count { it.outcome == Outcome.SKIPPED }}")
            if (olderOk.isNotEmpty()) {
                val counts = olderOk.groupingBy { it.tool }.eachCount().entries
                    .sortedByDescending { it.value }.joinToString(", ") { "${it.key}×${it.value}" }
                appendLine("Earlier successful calls (details dropped): $counts")
            }
            shown.forEach { e ->
                append('#').append(e.seq).append(' ').append(e.tool)
                if (e.target.isNotBlank()) append(' ').append(e.target)
                e.correctionOrigin?.let { append(" [corrected from ").append(it).append(']') }
                append(" → ").append(e.outcome.name)
                if (e.evidence.isNotBlank()) append(": ").append(e.evidence)
                appendLine()
            }
        }.trimEnd()
    }

    /**
     * File names / absolute paths cited in [answer] that do not appear in successful, non-empty
     * tool output or in [extraEvidence] supplied from other successful tool observations.
     * User requests, assistant text and failed/empty tool results are never proof. Fenced code is ignored.
     */
    @Synchronized
    fun unverifiedReferences(
        answer: String,
        extraEvidence: List<ToolCallResult> = emptyList()
    ): List<String> {
        val supplementalEvidence = extraEvidence.asSequence()
            .filter { result ->
                !result.isError && result.output.isNotBlank() &&
                    result.output.trim() != "(no output)" &&
                    !result.output.trim().startsWith("NO_MATCHES")
            }
            .joinToString("\n") { it.output }
            .take(300_000)
        val haystack = corpus.toString() + "\n" + supplementalEvidence
        // Read targets live in the ledger even after their output leaves the rolling corpus.
        val readPaths = entries.asSequence()
            .filter { it.outcome == Outcome.OK && it.kind == EvidenceKinds.Kind.READ }
            .mapNotNull { EvidenceKinds.pathOf(it.target) }
            .toSet()
        val readNames = readPaths.mapTo(HashSet()) { it.substringAfterLast('/').lowercase() }
        val foldedHaystack = haystack.lowercase()
        val text = answer.replace(FENCED_CODE, " ")
        val found = LinkedHashSet<String>()
        ABSOLUTE_PATH.findAll(text).forEach { found += it.value.trimEnd('.', ',', ')', ':') }
        FILE_NAME.findAll(text).forEach { m ->
            if (found.none { it.endsWith("/" + m.value) }) found += m.value
        }
        return found.filterNot { ref ->
            val normalized = ref.lowercase()
            if (ref.startsWith("/")) {
                // A suffix of a different absolute path is not evidence for this path.
                ref in readPaths || Regex("(?<![\\w./@+-])${Regex.escape(ref)}(?![\\w./@+-])")
                    .containsMatchIn(haystack)
            } else {
                normalized in readNames || Regex(
                    "(?<![\\w.-])${Regex.escape(normalized)}(?![\\w.-])"
                ).containsMatchIn(foldedHaystack)
            }
        }.take(8)
    }

    /**
     * Goals a mutating action declared and did not reach, still open because no later success reached
     * them. The finish gate reads this so a run cannot claim completion on top of an action that ran
     * and did not achieve what it said it would.
     */
    @Synchronized
    fun unresolvedPostconditionSteps(): List<String> = entries.filterIndexed { index, entry ->
        entry.postconditionFailed && entries.drop(index + 1).none { later -> reachesGoal(entry, later) }
    }.map { entry ->
        "The last ${entry.tool} ${entry.target} ran but did not reach the goal it declared " +
            "(${entry.evidence.take(160)}). Inspect the current state: the action may have missed, the target " +
            "may still be loading, or the goal needs a different route. Do not repeat the same action blindly."
    }

    /**
     * A later success closes the failure only when it reaches the same goal: the same call, or the same
     * node with the same declared goal. Another action on the same node that promised something else
     * does not prove this goal was reached.
     */
    private fun reachesGoal(failed: Entry, later: Entry): Boolean {
        if (later.outcome != Outcome.OK) return false
        if (later.tool == failed.tool && later.target == failed.target) return true
        val node = NODE_TOKEN.find(failed.target)?.groupValues?.get(1) ?: return false
        val goal = GOAL_TOKEN.find(failed.target)?.groupValues?.get(1) ?: return false
        return NODE_TOKEN.find(later.target)?.groupValues?.get(1) == node &&
            GOAL_TOKEN.find(later.target)?.groupValues?.get(1) == goal
    }

    /** User-visible note appended to the final answer only when something deserves a warning. */
    @Synchronized
    fun groundingNote(
        answer: String,
        extraEvidence: List<ToolCallResult> = emptyList()
    ): String {
        val unverified = unverifiedReferences(answer, extraEvidence)
        val weak = unresolvedProblems()
        if (unverified.isEmpty() && weak.isEmpty()) return ""
        return buildString {
            if (unverified.isNotEmpty()) {
                appendLine("Verification warning: these file names/paths were mentioned in the answer but did not appear in tool output; treat them as unverified: " +
                    unverified.joinToString(", ") { "`$it`" })
            }
            if (weak.isNotEmpty()) {
                val summary = weak.groupBy { "${it.tool}:${it.outcome.name.lowercase()}" }.entries
                    .joinToString(", ") { (key, group) ->
                        val evidence = group.asSequence()
                            .map { it.evidence }
                            .filter { it.isNotBlank() }
                            .distinct()
                            .joinToString(" | ")
                        "$key×${group.size}" + evidence.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
                    }
                append("Tool calls with empty output or errors in this run: $summary")
            }
        }.trimEnd()
    }

    /**
     * A later success for the recorded operation closes its earlier transient failure.
     * Calls rejected before execution and actions skipped after steering are not execution failures.
     */
    private fun unresolvedProblems(): List<Entry> = entries.filterIndexed { index, entry ->
        if (entry.outcome != Outcome.EMPTY && entry.outcome != Outcome.ERROR) {
            false
        } else {
            entries.drop(index + 1).none { later ->
                later.outcome == Outcome.OK &&
                    ((later.tool == entry.tool && EvidenceKinds.matchesRecoveryTarget(entry.tool, entry.target, later.target)) ||
                        VideoProgress.resolves(entry.tool, entry.target, entry.seq, later.tool, later.target))
            }
        }
    }

    companion object {
        /** The classification a tool returns when its action ran but its declared goal did not hold. */
        const val POSTCONDITION_FAILED = "POSTCONDITION_FAILED"
        private val NODE_TOKEN = Regex("""node_id=(\S+)""")
        private val GOAL_TOKEN = Regex("""expect=(.+)$""")
        private val nextPage = Regex("""\[Partial file; next start_line=(\d+)]$""")
        private val fileRevision = Regex("""^File SHA-256: ([0-9a-f]{64})$""", RegexOption.MULTILINE)
        internal fun githubPageReceipt(arguments: Map<String, String>, output: String): String {
            val start = arguments["start_line"]?.toIntOrNull() ?: 1
            val next = nextPage.find(output)?.groupValues?.get(1) ?: if (output.endsWith("[End of file]")) "end" else return ""
            val revision = fileRevision.find(output)?.groupValues?.get(1)
            return " page=$start:$next" + (revision?.let { ":$it" } ?: "")
        }

        internal fun describeArguments(
            toolName: String,
            arguments: Map<String, String>,
            successfulOutput: String? = null
        ): String {
            // Keep only low-risk identifiers; raw commands, URLs and free-form queries can carry credentials.
            val normalizedRead = toolName == "github_manager" && arguments["action"]?.trim()?.lowercase() == "read_file"
            val explicitPath = if (normalizedRead) {
                com.omnidev.workspace.data.tools.GitHubRequestContract.contentPath(arguments["path"])
            } else listOf("path", "filePath", "file_path", "filepath", "directory", "file", "filename", "output_path")
                .firstNotNullOfOrNull { key -> arguments[key]?.takeIf(String::isNotBlank) }
            val path = (explicitPath ?: EvidenceKinds.explicitMutationTarget(toolName, arguments)
                ?: EvidenceKinds.commandTarget(toolName, arguments))?.let {
                "path=${SensitiveObservationRedactor.redact(it.replace('\n', ' ')).take(120)}"
            }
            val metadataKeys = when (toolName) {
                "read_notifications" -> listOf("operation")
                "app_manager_tool" -> listOf("action", "packageName")
                // A UI action is only identifiable by the node it targeted; without it two clicks look alike.
                "semantic_ui" -> listOf("action", "node_id")
                else -> listOf("action", "repo", "name_pattern", "name")
            }
            val metadata = metadataKeys.mapNotNull { key ->
                val value = when {
                    normalizedRead && key == "action" -> "read_file"
                    normalizedRead && key == "repo" -> arguments[key]?.trim()
                    else -> arguments[key]
                }
                value?.takeIf(String::isNotBlank)?.let {
                    "$key=${SensitiveObservationRedactor.redact(it.replace('\n', ' ')).take(80)}"
                }
            }
            val goal = if (toolName == "semantic_ui") {
                arguments["postcondition"]?.let { postconditionDigest(it) }
            } else null
            val target = (listOfNotNull(path) + metadata + listOfNotNull(goal?.let { "expect=$it" }))
                .take(5).joinToString(" ")
            return if (normalizedRead && successfulOutput != null) {
                target + githubPageReceipt(arguments, successfulOutput.trim())
            } else target
        }

        /** Compact form of a declared goal, so a failure and the call that resolves it share one token. */
        internal fun postconditionDigest(raw: String): String? = when (val parsed = ActionPostcondition.parse(raw)) {
            is ParseOutcome.Parsed ->
                SensitiveObservationRedactor.redact(parsed.postcondition.label).replace(Regex("\\s+"), " ").take(60)
            is ParseOutcome.Invalid -> null
        }

        internal fun extractReadContentEvidence(
            tool: String,
            arguments: Map<String, String>,
            target: String,
            output: String,
            citeId: String,
            alreadyTruncated: Boolean = false
        ): ReadContentEvidence? {
            val supported = tool in setOf("read_file", "read_file_lines", "god_read_file") ||
                (tool == "github_manager" && arguments["action"]?.trim()?.equals("read_file", ignoreCase = true) == true)
            if (!supported) return null
            val path = EvidenceKinds.pathOf(target)?.replace('\\', '/')?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val rawLines = output.split('\n')
            val first = rawLines.indexOfFirst { it.isNotBlank() }
            if (first < 0) return null
            var contentStart = first
            var numberedLines = false
            val firstLine = rawLines[first].trim()
            if (firstLine.startsWith("GitHub ", ignoreCase = true)) {
                // github_manager wraps the actual numbered file page in transport/account/hash metadata.
                numberedLines = true
                contentStart++
                while (contentStart < rawLines.size && rawLines[contentStart].trim().let {
                        it.startsWith("Account:", true) || it.startsWith("File SHA-256:", true)
                    }) contentStart++
            }
            if (contentStart < rawLines.size) {
                val headerLine = rawLines[contentStart].trim()
                val fileHeader = Regex("""(?i)^File\s*:?[ \t]+(.+?):$""").matchEntire(headerLine)
                val dashedHeader = Regex("""(?i)^---\s+(.+?)\s+\(lines\s+\d+.*?\)\s+---$""").matchEntire(headerLine)
                val headerPath = fileHeader?.groupValues?.get(1)?.trim()?.trim('"')
                    ?: dashedHeader?.groupValues?.get(1)?.trim()
                if (headerPath != null) {
                    val normalizedHeader = headerPath.replace('\\', '/').trimStart('/')
                    val normalizedPath = path.trimStart('/')
                    val headerMatches = if ('/' in normalizedHeader) {
                        normalizedHeader.equals(normalizedPath, true) ||
                            normalizedPath.endsWith("/$normalizedHeader", true) ||
                            normalizedHeader.endsWith("/$normalizedPath", true)
                    } else normalizedHeader.equals(normalizedPath.substringAfterLast('/'), true)
                    if (!headerMatches) return null
                    contentStart++
                    numberedLines = numberedLines || dashedHeader != null
                }
            }
            val endMarkers = listOf("[End of file]", "[Partial file;", "[TRUNCATED:", "[🔓 Read via", "[🔓 God Mode]")
            val outputTruncated = rawLines.any { line ->
                val trimmed = line.trim()
                trimmed.startsWith("[Partial file;", true) || trimmed.startsWith("[TRUNCATED:", true)
            }
            val candidateLines = rawLines.drop(contentStart).takeWhile { line ->
                val trimmed = line.trim()
                !endMarkers.any { trimmed.startsWith(it, true) } &&
                    !trimmed.startsWith("File SHA-256:", true)
            }
            val numbered = numberedLines || candidateLines.filter { it.isNotBlank() }.all {
                Regex("""^\s*\d+\s*:\s?""").containsMatchIn(it)
            }
            val contentLines = candidateLines.map { line ->
                if (numbered) line.replaceFirst(Regex("""^\s*\d+\s*:\s?"""), "") else line
            }
            val bounded = ArrayList<String>()
            var chars = 0
            var truncated = outputTruncated || alreadyTruncated
            for (line in contentLines) {
                val cost = line.length + 1
                if (chars + cost > MAX_READ_CONTENT_CHARS) {
                    truncated = true
                    break
                }
                bounded += line
                chars += cost
            }
            if (contentLines.size > bounded.size) truncated = true
            if (bounded.isEmpty()) return null
            return ReadContentEvidence(citeId, path, bounded, truncated)
        }

        private const val MAX_CORPUS_CHARS = 400_000
        private const val MAX_OUTPUT_IN_CORPUS = 60_000
        private const val MAX_VIDEO_LINKS = 200

        /** The two video actions whose own output is a video result this run may act on. */
        private val VIDEO_LINK_ACTIONS = setOf("search_youtube", "get_info")
        private val LINK = Regex("""https?://[^\s"'<>\]]+""")
        private const val MAX_READ_CONTENT_CHARS = 128 * 1024
        private const val MAX_READ_CONTENT_TOTAL_CHARS = 512 * 1024
        private const val MAX_READ_CONTENT_PROOFS = 200
        private val FENCED_CODE = Regex("(?s)```.*?```")
        private val ABSOLUTE_PATH = Regex("(?<![\\w:/.])/(?:[\\w.@+-]+/)+[\\w.@+-]+")
        private val FILE_NAME = Regex("\\b[\\w-]+(?:\\.[\\w-]+)*\\.(?:kt|kts|java|xml|md|json|py|sh|yml|yaml|gradle|toml|properties|txt)\\b")
    }
}
