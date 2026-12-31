package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.domain.engine.RunEvidenceLedger
import java.security.MessageDigest
import java.util.UUID

/**
 * Terminal states of a run under the finish protocol. The runtime, never the model, decides which
 * of them is *accepted*; the model only proposes one.
 */
@kotlinx.serialization.Serializable
enum class FinishStatus(val wire: String, val label: String) {
    COMPLETED("completed", ""),
    BLOCKED("blocked", "[Blocked]"),
    FAILED("failed", "[Failed]"),
    AWAITING_APPROVAL("awaiting_approval", "[Awaiting approval]"),
    // Must stay equal to PipelineRecovery.INCOMPLETE_PREFIX: workers/coordinator already key off it.
    INCOMPLETE("incomplete", "[Incomplete]");

    companion object {
        fun parse(raw: String?): FinishStatus? {
            val key = raw?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_') ?: return null
            return entries.firstOrNull { it.wire == key }
        }
    }
}

/** What the assigned objective is, as far as the runtime must enforce evidence for it. */
@kotlinx.serialization.Serializable
enum class TaskKind {
    /** Single-agent run or chat-like task: only baseline checks. */
    GENERAL,
    /** Read-only research/review work: needs real tool evidence, never forced to modify anything. */
    ANALYSIS,
    /** Work that changes state: needs at least one successful non-read action as well. */
    IMPLEMENTATION
}

/** Identity of one run (and of the worker inside a team run). Created by the runtime only. */
data class RunIdentity(
    val runId: String = "run-" + UUID.randomUUID().toString().take(8),
    val workerId: String? = null,
    /** Checkable acceptance criteria for this run, usually from the coordinator's task. */
    val acceptance: List<String> = emptyList(),
    /**
     * True when [acceptance] was read from the request's own enumeration. Those parts are the plan
     * the person wrote, so the run does not spend a planning call deciding what the plan is.
     */
    val acceptanceIsPlan: Boolean = false,
    /** null = decide from task signals. */
    val requireExecution: Boolean? = null,
    /** null = decide from this turn's intent. A resume restores the run's original decision. */
    val requiresImplementation: Boolean? = null,
    val taskKind: TaskKind = TaskKind.GENERAL,
    /** Conversation the task belongs to, for the persistent task record. */
    val sessionId: Long? = null,
    val parentTaskId: String? = null,
    /** Evidence restored from the task store when an interrupted task of the same [runId] is resumed. */
    val resume: List<com.omnidev.workspace.domain.taskstate.ResumeEntry>? = null,
    /** True only when TaskStateStore already acquired the atomic RUNNING claim for this resume. */
    val resumeClaimed: Boolean = false,
    /** Existing persistent tasks were created only when P0 was enforced; preserve that decision on resume. */
    val forceFinishProtocol: Boolean = false
)

/** Counters for measuring how often the protocol intervenes (benchmark input, never trusted by the gate). */
@kotlinx.serialization.Serializable
data class FinishStats(val rejections: Int = 0, val malformed: Int = 0, val implicit: Boolean = false)

/** Immutable, runtime-produced snapshot of one ledger entry. Models can cite it but never create it. */
@kotlinx.serialization.Serializable
data class EvidenceRef(
    val callId: String,
    val seq: Int,
    val tool: String,
    val target: String,
    val outcome: RunEvidenceLedger.Outcome,
    val kind: EvidenceKinds.Kind,
    val runId: String,
    val workerId: String?
) {
    /** The id a model is told to cite. Falls back to the sequence number for legacy entries. */
    val citeId: String get() = callId.ifBlank { "#$seq" }
}

data class CriterionClaim(val key: String, val text: String, val evidenceIds: List<String>)

@kotlinx.serialization.Serializable
data class AcceptanceCriterion(val id: String, val text: String, val source: Source) {
@kotlinx.serialization.Serializable
    enum class Source { RUNTIME, TASK, MODEL }
}

@kotlinx.serialization.Serializable
data class CriterionResult(
    val criterion: AcceptanceCriterion,
    val met: Boolean,
    val evidenceIds: List<String> = emptyList(),
    val reason: String? = null
)

/**
 * Self-contained, runtime-produced record of how a run ended. Carried on FinalAnswer so a
 * coordinator can re-check the evidence instead of trusting the worker's prose.
 */
/**
 * Bounded, typed content proof extracted from a successful file-read result before any
 * user-facing snippet truncation. The path is the exact read target recorded by the ledger.
 */
@kotlinx.serialization.Serializable
data class ReadContentEvidence(
    val citeId: String,
    val path: String,
    val lines: List<String>,
    /** True when the bounded capture did not include the complete returned read output. */
    val truncated: Boolean = false
) {
    fun matchesRequiredContent(expected: String): Boolean {
        val value = expected.trim()
        if (value.isEmpty()) return false
        // Configuration assignments and version-like values are atomic: RELEASE=1.01
        // must never satisfy RELEASE=1.0, and a negating sentence is not the file value.
        val atomicValue = '=' in value || Regex("""\b\d+(?:\.\d+)+\b""").containsMatchIn(value)
        return lines.any { rawLine ->
            val line = rawLine.trim()
            if (atomicValue) line == value
            else Regex("""(?<![\p{L}\p{N}_])""" + Regex.escape(value) + """(?![\p{L}\p{N}_])""")
                .containsMatchIn(line)
        }
    }

    // Do not leak file paths or file contents through report/debug toString output.
    override fun toString(): String = "ReadContentEvidence(citeId=$citeId, lineCount=${lines.size}, truncated=$truncated)"
}

@kotlinx.serialization.Serializable
data class CompletionReport(
    val runId: String,
    val workerId: String?,
    val status: FinishStatus,
    val summary: String,
    /** true only when status == COMPLETED and every criterion was met against the ledger. */
    val verified: Boolean,
    val criteria: List<CriterionResult>,
    val evidence: List<EvidenceRef>,
    val problems: List<String>,
    val ledgerDigest: String,
    val stats: FinishStats = FinishStats(),
    /** Typed file-content proofs accompany the identity-only EvidenceRef records across worker review. */
    val readContentEvidence: List<ReadContentEvidence> = emptyList()
) {
    companion object {
        fun digest(evidence: List<EvidenceRef>, readContentEvidence: List<ReadContentEvidence> = emptyList()): String {
            // Length-prefix every field so separators inside paths and ids cannot make an ambiguous payload.
            fun field(value: String): String = value.length.toString() + ":" + value
            val evidenceCanonical = evidence.joinToString("\n") { entry ->
                listOf(
                    entry.seq.toString(), entry.callId, entry.tool, entry.target,
                    entry.outcome.name, entry.kind.name, entry.runId, entry.workerId.orEmpty()
                ).joinToString("") { field(it) }
            }
            val contentCanonical = readContentEvidence.sortedBy { it.citeId }.joinToString("\n") { proof ->
                listOf(proof.citeId, proof.path, proof.truncated.toString())
                    .plus(proof.lines)
                    .joinToString("") { field(it) }
            }
            // Preserve the original digest for legacy reports with no typed content proof.
            val canonical = if (readContentEvidence.isEmpty()) evidenceCanonical
                else field(evidenceCanonical) + field(contentCanonical)
            return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }
    }
}

object EvidenceKinds {
@kotlinx.serialization.Serializable
    enum class Kind { READ, MUTATION, ACTION, OTHER }

    private val MUTATION = setOf(
        "create_file", "append_to_file", "clear_file", "delete_file", "delete_lines", "delete_text",
        "insert_lines", "replace_lines", "patch_file_content", "multi_patch_file_content",
        "god_write_file", "god_copy_file", "god_delete_file", "copy_move", "secure_delete", "write_file"
    )
    private val ACTION = setOf(
        "install_tool", "package_installer_tool", "create_notion_page", "remember_fact", "update_memory", "delete_memory",
        "device_admin", "hardware_toggle_tool", "app_manager_tool", "communicate_tool", "oem_system"
    )
    private val READ = setOf(
        "read_file", "read_file_lines", "multi_read", "god_read_file", "god_list_directory",
        "god_stat_file", "find_files", "file_info", "hex_dump", "diff_files", "grep_search",
        "search_codebase", "repo_find_context", "repo_file_symbols", "repo_search_symbols",
        "search_messages", "list_chat_sessions", "read_chat_session", "read_chat_message",
        "fetch_page", "web_search", "web_search_deep", "web_scraper", "scrape_multiple"
    )
    /**
     * Device actions. `semantic_ui` and `ui_automation` both read and act, so their kind comes from the
     * action they were asked to perform, never from the tool name: putting the tool in [ACTION] wholesale
     * would let a dump_tree-only run earn implementation credit.
     */
    private val UI_ACTIONS = setOf(
        "click", "long_click", "type", "force_click", "force_long_click", "force_type",
        "tap_xy", "tap_image", "swipe", "scroll", "scroll_to", "smart_fill", "chain", "chain_steps",
        "back", "home", "recents", "macro_play", "record_start", "record_stop", "auto_enable",
        "tap", "long_press", "drag_and_drop", "press_and_drag", "input_text", "press_key"
    )
    private val UI_READS = setOf(
        "dump_tree", "get_summary", "find_element", "get_text", "describe", "verify", "wait_for",
        "macro_list", "screenshot", "dump_screen"
    )
    private val COMMAND_TOOLS = setOf(
        "run_terminal", "agent_runtime", "privileged_tool", "root_shell_tool", "advanced_root_shell",
        "direct_terminal", "execute_terminal_command", "python_runner", "python_runtime"
    )
    private val COMMAND_ARGUMENTS = setOf("command", "cmd", "shell_command", "script", "code", "source", "expression")
    private val PATH = Regex("""(?:path|filePath|file_path|filepath|directory|file|filename|output_path)=(\S+)""")
    private val MUTATING_COMMAND = Regex(
        """(?is)(?:^|[;&|]\s*)(?:sudo\s+)?(?:tee|touch|mkdir|rmdir|rm|mv|cp|install|truncate|patch)\b|(?:sed|perl)\s+-i\b|\bgit\s+(?:apply|checkout|merge|cherry-pick|reset|revert|clean)\b|\b(?:write_text|write_bytes|unlink|mkdir|remove|rename|replace)\s*\(|\bopen\s*\([^)]*,\s*['"][wax]|(?<!>)>(?!>)"""
    )
    private val BUILD_TEST_COMMAND = Regex(
        """(?im)(?:^|[;&|]\s*)(?:\./)?(?:gradlew?|mvnw?)\s+(?:[^\s;&|]+\s+)*:?(?:[A-Za-z0-9_-]+:)*(?:test[A-Za-z0-9_]*|compile[A-Za-z0-9_]*|assemble[A-Za-z0-9_]*|build|lint[A-Za-z0-9_]*|check)(?=\s|$|[;&|])|(?:^|[;&|]\s*)(?:python[23]?\s+-m\s+)?pytest(?=\s|$|[;&|])"""
    )
    private val READ_ONLY_COMMAND = Regex(
        """(?is)(?:^|[;&|]\s*)(?:cd\s+[^;&|]+\s*(?:&&|;)\s*)?(?:pwd|ls|find|cat|head|tail|grep|rg|stat|file|wc|git\s+(?:status|diff|log|show|branch|rev-parse))\b|\b(?:read_text|read_bytes|exists|is_file|is_dir)\s*\(|\bopen\s*\([^)]*,\s*['"]r"""
    )
    private val SYSTEM_ACTION_COMMAND = Regex(
        """(?is)(?:^|[;&|]\s*)(?:settings\s+put|pm\s+(?:install|uninstall|enable|disable)|svc\s+\w+\s+(?:enable|disable)|setprop|chmod|chown|am\s+(?:start|force-stop)|reboot)\b"""
    )
    private val REDIRECT_TARGET = Regex(
        """(?:>>?|\btee\s+)\s*["']?(/[^\s"';&|]+|~?/[^\s"';&|]+|(?:\./)?[A-Za-z0-9_.-]+\.[A-Za-z0-9_-]+)"""
    )
    private val FILE_TARGET = Regex(
        """(?is)\b(?:touch|mkdir|rmdir|rm|mv|cp|install|truncate|patch)\b(?:\s+-[^\s]+)*\s+(/[^\s;&|]+|~?/[^\s;&|]+|(?:\./)?[A-Za-z0-9_.-]+\.[A-Za-z0-9_-]+)"""
    )
    private val PYTHON_TARGET = Regex(
        """(?:write_text|write_bytes|open)\s*\(\s*['"]([^'"]+)['"]"""
    )

    fun classify(tool: String): Kind = when (tool) {
        in MUTATION -> Kind.MUTATION
        in ACTION -> Kind.ACTION
        in READ -> Kind.READ
        else -> Kind.OTHER
    }

    /** Inspect command payload only to classify side effects; raw command text is never persisted as evidence. */
    fun classify(tool: String, arguments: Map<String, String>): Kind {
        if (tool == "headless_browser") return when (arguments["action"]?.trim()?.lowercase()) {
            "navigate", "back", "forward", "reload" -> Kind.ACTION
            "list_sessions", "get_current_url", "get_title", "get_dom", "get_readiness_score" -> Kind.READ
            else -> Kind.OTHER
        }
        if (tool == "semantic_ui" || tool == "ui_automation") {
            val action = arguments["action"]?.trim()?.lowercase().orEmpty()
            return when {
                action in UI_ACTIONS -> Kind.ACTION
                action in UI_READS -> Kind.READ
                else -> Kind.OTHER
            }
        }
        if (tool == "symlink_manager") return when (arguments["action"]?.trim()?.lowercase()) {
            "create", "remove" -> Kind.MUTATION
            "inspect" -> Kind.READ
            else -> Kind.OTHER
        }
        if (tool == "github_manager" &&
            arguments["action"]?.trim()?.equals("read_file", ignoreCase = true) == true) return Kind.READ
        val known = classify(tool)
        if (known != Kind.OTHER || tool !in COMMAND_TOOLS) return known
        val command = arguments.entries.filter { it.key.lowercase() in COMMAND_ARGUMENTS }
            .joinToString("\n") { it.value.take(20_000) }
        return when {
            MUTATING_COMMAND.containsMatchIn(command) -> Kind.MUTATION
            SYSTEM_ACTION_COMMAND.containsMatchIn(command) || BUILD_TEST_COMMAND.containsMatchIn(command) -> Kind.ACTION
            READ_ONLY_COMMAND.containsMatchIn(command) -> Kind.READ
            else -> Kind.OTHER
        }
    }

    /** Destination path mutated by typed file/link tools with non-standard argument names. */
    fun explicitMutationTarget(tool: String, arguments: Map<String, String>): String? = when (tool) {
        "copy_move" -> arguments["destination"]
        "god_copy_file" -> arguments["destPath"]
        "symlink_manager" -> arguments["link_path"]
        else -> null
    }?.takeIf(String::isNotBlank)

    /** Best-effort target extraction for common shell redirection and file mutation operations. */
    fun commandTarget(tool: String, arguments: Map<String, String>): String? {
        if (tool !in COMMAND_TOOLS) return null
        val command = arguments.entries.filter { it.key.lowercase() in COMMAND_ARGUMENTS }
            .joinToString("\n") { it.value.take(20_000) }
        if (!MUTATING_COMMAND.containsMatchIn(command)) return null
        return REDIRECT_TARGET.find(command)?.groupValues?.getOrNull(1)
            ?: PYTHON_TARGET.find(command)?.groupValues?.getOrNull(1)
            ?: FILE_TARGET.find(command)?.groupValues?.getOrNull(1)
    }

    /** Path-like target recorded by the ledger (already redacted), or null. */
    fun pathOf(target: String): String? = PATH.find(target)?.groupValues?.get(1)

    /** GitHub recovery uses its dedicated canonical resource ledger across legacy and typed calls. */
    internal fun matchesRecoveryTarget(tool: String, failedTarget: String, successfulTarget: String): Boolean =
        tool == "github_manager" || failedTarget == successfulTarget
}
