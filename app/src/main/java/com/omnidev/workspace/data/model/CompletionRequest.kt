package com.omnidev.workspace.data.model

import com.omnidev.workspace.data.tools.ToolDefinition
import kotlinx.serialization.Serializable

/**
 * Represents a single message in the AI conversation, including tool calls and results.
 */
@Serializable
data class ChatMessage(
    val role: MessageRole,
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolResults: List<ToolCallResult> = emptyList(),
    val thinkingContent: String? = null,
    val attachments: List<AttachmentMeta> = emptyList(),
    val timestamp: Long = System.currentTimeMillis(),
    val messageId: String = java.util.UUID.randomUUID().toString(),
    val replyToMessageId: String? = null,
    val executionRequest: ExecutionModeRequest? = null,
    /** Exact composer text, separate from generated reply/file context. Null for legacy rows. */
    val userInput: String? = null,
    /** Mode selected when this user turn began; survives history reloads. */
    val userMode: String? = null,
    val userScopePath: String? = null,
    val titleReplyComplete: Boolean = false,
    /** What the run cost, carried with the message it produced; null on user and legacy rows. */
    val runDetails: com.omnidev.workspace.domain.engine.RunDetails? = null
)

@Serializable
enum class MessageRole {
    USER, ASSISTANT, SYSTEM, TOOL
}

@Serializable
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: Map<String, String>,
    /** Opaque provider metadata (including Gemini thought signatures); replay unchanged. */
    val extraContent: kotlinx.serialization.json.JsonObject? = null,
    /** Preserve malformed provider input so it cannot become a valid zero-argument call. */
    val argumentError: String? = null,
    /** Text-envelope proposals are replayed as text, never forged native calls/signatures. */
    val textProtocol: Boolean = false,
    /** Runtime-owned exact model provenance; survives call-ID normalization. Not a provider argument. */
    val originModelId: String? = null,
    /** Runtime-owned description of a deterministic repair, excluding argument values. */
    val correctionOrigin: String? = null
)

@Serializable
data class ToolCallResult(
    val toolCallId: String,
    val toolName: String,
    val output: String,
    val isError: Boolean = false,
    /** What the tool reported it did, keyed by ToolFacts; see [ToolExecutionResult.facts]. */
    val facts: Map<String, String> = emptyMap()
)

@Serializable
data class AttachmentMeta(
    val uri: String,
    val mimeType: String,
    val fileName: String,
    val sizeBytes: Long,
    val mediaType: AttachmentMediaType,
    val base64Data: String? = null
)

@Serializable
enum class AttachmentMediaType {
    IMAGE, PDF, TEXT, VIDEO, AUDIO, UNKNOWN
}

/**
 * Payload sent to an AI completion endpoint.
 *
 * Request-boundary hygiene is centralized here so every provider/caller receives:
 * - no replayed/private chain-of-thought,
 * - the observable execution policy,
 * - bounded/deduplicated native tool schemas.
 */
@Serializable
data class CompletionRequest(
    val modelId: String,
    var messages: List<ChatMessage>,
    var systemPrompt: String? = null,
    val maxTokens: Int = 4096,
    val temperature: Double = 0.7,
    val enableThinking: Boolean = false,
    val targetContext: String? = null,
    /** The resolved API key for the target provider. */
    val apiKey: String? = null,
    /** Native function-calling definitions, compacted in [init]. */
    var tools: List<ToolDefinition>? = null,
    val customBaseUrl: String? = null,
    val customModelId: String? = null,
    /**
     * Legacy/provider reasoning callback. Cleared in [init] so private reasoning
     * is not streamed into the user-visible console. Operational progress still
     * comes from deterministic AgentEvent phase/tool/result telemetry.
     */
    @kotlinx.serialization.Transient
    var onReasoning: (suspend (String) -> Unit)? = null,
    /** The execution loop owns retries so network retries cannot multiply its budget. */
    @kotlinx.serialization.Transient
    val retryManagedByCaller: Boolean = false,
    /** UI prefix for automatic output continuation; never serialized to the provider. */
    @kotlinx.serialization.Transient
    val responsePrefix: String = "",
    /** Set only for user-selected Auto roles. Never sent to provider endpoints. */
    @kotlinx.serialization.Transient
    val autoRouteRole: ModelRole? = null,
    /** Local durable affinity scope; never included in provider payloads. */
    @kotlinx.serialization.Transient
    val autoRoutePinScope: com.omnidev.workspace.data.network.AutoModelPinScope? = null
) {
    init {
        messages = AgentPromptSanitizer.sanitizeMessages(messages)
        systemPrompt = AgentPromptSanitizer.sanitizeSystemPrompt(systemPrompt)
        tools = ToolSchemaCompactor.compact(tools, messages)
        onReasoning = null
    }
}

/**
 * Response from an AI completion endpoint.
 *
 * Providers may still use hidden reasoning internally, but raw chain-of-thought
 * is not stored, replayed into future turns, or rendered in the agent console.
 */
@Serializable
data class CompletionResponse(
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    var thinkingContent: String? = null,
    val finishReason: String? = null,
    val tokensUsed: TokenUsage? = null,
    /** Model that actually served this response when Auto routing chose it; null otherwise. */
    val routedModelId: String? = null,
    /** Commit affinity before a runtime-generated tool dispatch, even if the model returned plain text. */
    @kotlinx.serialization.Transient
    val beforeAutoToolDispatch: (suspend () -> Unit)? = null
) {
    init {
        thinkingContent = null
    }
}

@Serializable
data class TokenUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    /** Included in promptTokens when reported by the provider. */
    val cachedInputTokens: Int? = null,
    /** Included in completionTokens when reported by the provider. */
    val reasoningTokens: Int? = null
)

/**
 * A user-visible request to move the same execution session to another mode.
 *
 * Extra fields have defaults so old persisted messages remain deserializable.
 * The request never constitutes permission by itself; UI/policy approval is required.
 */
@Serializable
data class ExecutionModeRequest(
    val mode: String,
    val reason: String,
    val originMessageId: String,
    val status: String = "pending",
    val sourceMode: String? = null,
    val confidence: Float? = null,
    val trigger: String? = null
)
