package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.*
import kotlinx.serialization.json.*
import java.util.UUID

/** Bounded retrieval assistance. It never executes an operation or repairs arguments. */
class AutomaticToolRouter(private val catalog: RunToolCatalog) {
    private var recoveries = 0

    fun recovery(objective: String, signal: String, recoverySpent: Boolean = false): String? {
        if (recoveries >= 2) return null
        // Automatic retrieval is a turn without a tool observation: it may not outlive the step ceiling.
        if (recoverySpent) return null
        recoveries++
        catalog.prepare(objective, signal)
        return "Runtime automatically retrieved tools (recovery $recoveries/2). " +
            "Read the current schemas and propose a valid call or clarify missing/ambiguous information. " +
            "No operation was executed by retrieval. Do not claim completion without evidence."
    }

    /** Real progress starts a fresh recovery episode instead of spending one budget per whole run. */
    fun resetRecoveries() {
        recoveries = 0
    }

    fun unavailableToolReply(content: String): Boolean = UNAVAILABLE.any { it in content.lowercase() }

    /** A whole-response operation proposal, never extraction from prose or observations. */
    fun adapt(response: CompletionResponse, exposedNames: Set<String>): CompletionResponse {
        if (response.toolCalls.isNotEmpty()) return response
        val raw = WholeResponseEnvelope.normalize(response.content)
        val attempted = Regex("^\\{\\s*\"omni_operation\"").containsMatchIn(raw)
        val root = try { Json.parseToJsonElement(raw) as? JsonObject } catch (_: Exception) { null }
        if (root == null && !attempted || root != null && "omni_operation" !in root) return response
        fun rejected(reason: String) = response.copy(content = "", toolCalls = listOf(ToolCall(
            "operation_${UUID.randomUUID()}", "discover_tools", emptyMap(), argumentError = reason, textProtocol = true, originModelId = response.routedModelId
        )))
        val operation = root?.get("omni_operation") as? JsonObject
            ?: return rejected("Return one JSON object containing omni_operation with intent and arguments.")
        val intent = operation["intent"] as? JsonPrimitive
        val omittedDiscoveryArgs = intent?.content == RunToolCatalog.DISCOVER.name && operation.keys == setOf("intent")
        if (root.keys != setOf("omni_operation") || (!omittedDiscoveryArgs && operation.keys != setOf("intent", "arguments")) ||
            intent?.isString != true || intent.content.isBlank() || intent.content.length > 800)
            return rejected("Operation needs only a concrete nonempty intent (up to 800 characters) and arguments object.")
        val decoded = if (omittedDiscoveryArgs) ToolArgumentCodec.Decoded(emptyMap()) else ToolArgumentCodec.decode(operation["arguments"])
        decoded.error?.let { return rejected(it) }
        // Discovery is a runtime control, intentionally absent from the ordinary capability index.
        // Exact exposed controls must not be sent through semantic matching.
        if (intent.content == RunToolCatalog.DISCOVER.name || intent.content in exposedNames &&
            intent.content in setOf(com.omnidev.workspace.domain.engine.completion.FinishTool.NAME,
                com.omnidev.workspace.domain.planning.TaskPlanningCoordinator.COMPLETE,
                com.omnidev.workspace.domain.planning.TaskPlanningCoordinator.REPLAN)) {
            return response.copy(content = "", toolCalls = listOf(ToolCall(
                "operation_${UUID.randomUUID()}", intent.content, decoded.arguments, textProtocol = true, originModelId = response.routedModelId)))
        }
        val match = catalog.matchOperation(intent.content)
        catalog.loadCandidates(match.candidates)
        val tool = match.tool ?: run {
            // Strict matching needs overlapping English terms, so an intent in another language finds nothing.
            // Offer the wider retrieval result (with exact signatures) instead of a dead-end, still without executing.
            val candidates = match.candidates.ifEmpty { catalog.looseCandidates(intent.content).also { catalog.loadCandidates(it) } }
            return rejected("OPERATION_UNRESOLVED: " + buildString {
                append("Operation is ambiguous or unregistered. ")
                if (candidates.isEmpty()) append("No close tool was found; name an exact tool from: ${catalog.exactToolDigest(12)}.")
                else append("Candidates loaded for the next request: ${candidates.joinToString("; ") { catalog.signature(it) }}.")
                append(" Clarify the operation; no action was executed.")
            })
        }
        // A unique, permitted match carrying explicit arguments is executed even if its schema was not
        // loaded yet. Loading is only prompt economy; the strict argument contract still runs afterwards.
        if (tool.name !in exposedNames) catalog.ensureLoaded(tool.name)
        return response.copy(content = "", toolCalls = listOf(ToolCall(
            "operation_${UUID.randomUUID()}", tool.name, decoded.arguments, textProtocol = true, originModelId = response.routedModelId
        )))
    }

    companion object {
        const val CONTRACT = "Runtime automatically retrieves relevant tools each turn; discover_tools is optional. Never use Markdown fences. " +
            "Instead of naming a tool you may output ONLY {\"omni_operation\":{\"intent\":\"concrete operation\",\"arguments\":{}}}. " +
            "Use exact parameter keys from current schemas. Ambiguous matches require clarification; retrieval never executes an action."
        private val UNAVAILABLE = listOf("no suitable tool", "cannot find a tool", "can't find a tool", "no tool available", "don't have a tool", "do not have a tool",
            "مش لاقي اداة", "مش لاقي أداة", "مفيش اداة", "مفيش أداة", "لا توجد أداة", "لا أملك أداة")
    }
}
