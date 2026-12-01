package com.omnidev.workspace.domain.teamstate

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.domain.engine.AgentEvent
import com.omnidev.workspace.domain.engine.SwarmTask
import com.omnidev.workspace.domain.engine.completion.CompletionReport
import com.omnidev.workspace.domain.engine.teamcompletion.*
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Per-coordinator lease, never the durable source of truth. All writes validate the exact owner. */
internal class DurableTeamRun private constructor(private val store: TeamStateEngine, val id: String,
    private val owner: String, val startingRecord: TeamRecord) {
    companion object {
        private val liveCoordinators = java.util.concurrent.ConcurrentHashMap<String, String>()

        suspend fun open(store: TeamStateEngine, id: String, sessionId: Long?, objective: String,
            scopePath: String, resumed: Boolean): DurableTeamRun {
            val owner = UUID.randomUUID().toString()
            require(liveCoordinators.putIfAbsent(id, owner) == null) { "Team coordinator is still active in this process" }
            try {
                if (resumed) require(store.load(id)?.scopePath == scopePath) { "Resume must retain the saved execution scope" }
                val record = if (resumed) store.claim(id, sessionId, owner) else store.create(id, sessionId, objective, scopePath, owner)
                return DurableTeamRun(store, id, owner, record)
            } catch (error: Throwable) {
                liveCoordinators.remove(id, owner)
                throw error
            }
        }
    }
    suspend fun heartbeat() = store.heartbeat(id, owner)
    suspend fun release() {
        try {
            store.release(id, owner)
        } finally {
            liveCoordinators.remove(id, owner)
        }
    }
    suspend fun plan(revision: Long) = store.load(id)?.plans?.singleOrNull { it.revision == revision }
    suspend fun assertMayPlan() = store.assertMayPlan(id, owner)
    suspend fun savePlan(revision: Long, objective: String, tasks: List<SwarmTask>) = store.savePlan(id, owner, revision, objective, tasks)
    suspend fun remainingBudget(): Int = (TeamStateEngine.TOKEN_LIMIT - requireNotNull(store.load(id)).reservedTokens).coerceAtLeast(0)
    suspend fun reserve(tokens: Int) = store.reserve(id, owner, tokens)
    suspend fun previousAttempt(revision: Long, taskId: String): Int = store.load(id)?.attempts.orEmpty()
        .filter { it.assignment.revision == revision && it.assignment.task.id == taskId }.maxOfOrNull { it.assignment.attempt } ?: 0
    suspend fun previousObservations(taskId: String): String {
        val prior = store.load(id)?.attempts.orEmpty().filter { it.assignment.task.id == taskId }
        val notes = prior.flatMap { it.operations }.filter { it.returned }.takeLast(6).joinToString("\n") {
            "${it.tool}: ${it.classification.ifBlank { if (it.succeeded) "returned" else "failed" }} · ${it.observation.take(300)}"
        }
        return if (notes.isBlank()) "" else "\nPrevious attempt observations (context only; not this attempt's P0 proof):\n$notes"
    }
    suspend fun begin(a: WorkerAssignment, tokens: Int) = store.begin(id, owner, a, tokens)
    suspend fun beforeTool(a: WorkerAssignment, call: ToolCall) = store.beforeTool(id, owner, a, call)
    suspend fun observed(a: WorkerAssignment, event: AgentEvent.ToolResult) = store.observed(id, owner, a, event)
    suspend fun checkpoint(a: WorkerAssignment, observer: WorkerCompletionObserver, report: CompletionReport?,
        output: String, receipt: WorkerReceipt, error: String?, observedTokens: Int?) = withContext(Dispatchers.Default) {
        store.finishWorker(id, owner, a, observer, report, output, receipt, error, observedTokens)
    }
    suspend fun restore(protocol: TeamCompletionProtocol): Map<String, String> = withContext(Dispatchers.Default) {
        val record = requireNotNull(store.load(id))
        val remaining = store.checkpoints(record).toMutableList()
        val outputs = linkedMapOf<String, String>()
        repeat(record.plan?.tasks?.size ?: 0) {
            remaining.toList().forEach { c ->
                if (protocol.restore(c, record.plan?.carriedReceipts?.get(c.assignment.task.id))) { outputs[c.assignment.task.id] = c.output; remaining.remove(c) }
            }
        }
        check(remaining.isEmpty()) { "Saved receipt no longer matches its P0/P5 verification contract" }
        outputs
    }
    suspend fun finish(report: TeamCompletionReport, summary: String) = store.finish(id, owner, report, summary)
}

/** Runtime-known failures pause without speculative model correction. P7/P9 may advise; they cannot override this. */
internal enum class TeamFailureCategory { DNS, RATE_LIMIT, AUTHENTICATION, CONTEXT, SCHEMA, CHECKOUT, BACKEND, PERMISSION, UNKNOWN }
internal object TeamFailurePolicy {
    // Codes in paths, IDs, and line numbers are not provider statuses.
    private val providerStatus = Regex(
        """(?:^\s*|\b(?:http(?:/\d+(?:\.\d+)?)?(?: status)?|api error|status code)(?:\s+|\s*[:=]\s*))(401|429)(?=$|[\s:.,;)])"""
    )

    fun classify(message: String): TeamFailureCategory {
        val s = message.lowercase()
        val status = providerStatus.find(s)?.groupValues?.get(1)
        return when {
            listOf("unable to resolve host", "unknownhost", "no address associated", "name or service not known").any(s::contains) -> TeamFailureCategory.DNS
            status == "429" || listOf("rate limit", "too many requests", "resource_exhausted").any(s::contains) ->
                TeamFailureCategory.RATE_LIMIT
            status == "401" || listOf("authentication", "api key", "unauthorized").any(s::contains) ->
                TeamFailureCategory.AUTHENTICATION
            listOf("context length", "context window", "too many tokens").any(s::contains) -> TeamFailureCategory.CONTEXT
            listOf("invalid_tool", "tool schema", "invalid argument").any(s::contains) -> TeamFailureCategory.SCHEMA
            s.contains("not a git repository") -> TeamFailureCategory.CHECKOUT
            listOf("permission", "tier_denied", "user_action_required", "confirmation_required").any(s::contains) -> TeamFailureCategory.PERMISSION
            listOf("backend", "unavailable", "timeout", "timed out", "connection").any(s::contains) -> TeamFailureCategory.BACKEND
            else -> TeamFailureCategory.UNKNOWN
        }
    }
    fun pauseWithoutWorkerRetry(error: String?) = error != null && classify(error) in setOf(
        TeamFailureCategory.DNS, TeamFailureCategory.RATE_LIMIT, TeamFailureCategory.AUTHENTICATION,
        TeamFailureCategory.CONTEXT, TeamFailureCategory.PERMISSION, TeamFailureCategory.BACKEND)
}
