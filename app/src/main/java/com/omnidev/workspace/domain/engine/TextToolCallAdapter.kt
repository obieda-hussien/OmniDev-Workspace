package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.*
import kotlinx.serialization.json.*
import java.util.UUID

/** Opt-in syntax in the agent contract, never regex extraction from prose or tool results. */
object TextToolCallAdapter {
    internal const val ENVELOPE_EXAMPLE = "{\"omni_tool_call\":{\"name\":\"exact_name\",\"arguments\":{}}}"
    internal const val MALFORMED_ENVELOPE = "Malformed text tool envelope. Return one valid JSON object with omni_tool_call, name and arguments."
    const val CONTRACT = "If native function calling is unavailable, output ONLY $ENVELOPE_EXAMPLE. One call per response. Replace exact_name and supply required fields inside arguments. Never output a call transcript or a list of tool names as the answer. Use only loaded tools; call discover_tools with arguments {\"query\":\"concrete operation\"} to load missing tools. Never embed this envelope in prose."

    fun adapt(response: CompletionResponse): CompletionResponse {
        if (response.toolCalls.isNotEmpty()) return response
        val raw = WholeResponseEnvelope.normalize(response.content)
        fun malformed(): CompletionResponse = response.copy(content = "", toolCalls = listOf(ToolCall(
            "text_${UUID.randomUUID()}", "discover_tools", emptyMap(),
            argumentError = MALFORMED_ENVELOPE,
            textProtocol = true, originModelId = response.routedModelId
        )))
        val tagged = raw.startsWith(WholeResponseEnvelope.OPEN_TAG)
        val json = if (tagged) {
            val end = raw.lastIndexOf(WholeResponseEnvelope.CLOSE_TAG)
            if (end < 0) return malformed()
            if (end + WholeResponseEnvelope.CLOSE_TAG.length != raw.length) return response
            raw.substring(WholeResponseEnvelope.OPEN_TAG.length, end)
        } else {
            raw
        }
        val envelopeKeys = setOf("omni_tool_call", "omni_call", "omnitool/call", "tool_call")
        val candidate = raw.trimStart()
        val looksLikeEnvelope = candidate.startsWith("{") && (envelopeKeys.any { key -> candidate.contains("\"" + key + "\"") } || (candidate.take(240).contains("\"name\"") && candidate.take(320).contains("\"arguments\"")))
        val root = try { Json.parseToJsonElement(json) as? JsonObject } catch (_: Exception) { null } ?: return if (tagged || looksLikeEnvelope) malformed() else response
        val envelopeKey = envelopeKeys.firstOrNull { it in root }
        val envelope = if (envelopeKey != null) {
            if (root.keys != setOf(envelopeKey)) return malformed()
            root[envelopeKey] as? JsonObject ?: return malformed()
        } else if (root.keys == setOf("name", "arguments") && !tagged) {
            root
        } else if (!tagged && ("name" in root || "arguments" in root)) {
            return malformed()
        } else {
            if (tagged) return malformed()
            return response
        }
        val name = envelope["name"] as? JsonPrimitive ?: return malformed()
        if (!name.isString) return malformed()
        val omittedDiscoveryArgs = name.content == "discover_tools" && envelope.keys == setOf("name")
        val decoded = if (omittedDiscoveryArgs) ToolArgumentCodec.Decoded(emptyMap()) else ToolArgumentCodec.decode(envelope["arguments"])
        val error = if (!omittedDiscoveryArgs && envelope.keys != setOf("name", "arguments")) "Only name and arguments are allowed in the envelope." else decoded.error
        return response.copy(content = "", toolCalls = listOf(ToolCall(
            "text_${UUID.randomUUID()}", name.content, decoded.arguments, argumentError = error, textProtocol = true, originModelId = response.routedModelId
        )))
    }
}
