package com.omnidev.workspace.data.network

import com.omnidev.workspace.data.localllm.LocalEngineHolder
import com.omnidev.workspace.data.auth.CopilotSessionManager
import com.omnidev.workspace.data.model.AttachmentMediaType
import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.model.ModelProvider
import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.TokenUsage
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.registry.ModelRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.BufferedReader
import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

// ─── JSON (de)serialisation config ───────────────────────────────────────────
private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

// ─── Anthropic Messages API DTOs ─────────────────────────────────────────────

@Serializable
private data class AnthropicRequest(
    val model: String,
    @SerialName("max_tokens") val maxTokens: Int,
    val messages: List<AnthropicMessage>,
    val system: String? = null,
    val stream: Boolean = false,
    val temperature: Double? = null,
    val tools: List<AnthropicToolDef>? = null
)

@Serializable
internal data class AnthropicMessage(
    val role: String,
    val content: JsonElement,
    @SerialName("cache_control") val cacheControl: JsonElement? = null
)

@Serializable
private data class AnthropicResponse(
    val content: List<AnthropicContent> = emptyList(),
    @SerialName("stop_reason") val stopReason: String? = null,
    val usage: AnthropicUsage? = null
)

@Serializable
private data class AnthropicContent(
    val type: String = "text",
    val text: String = "",
    // tool_use fields
    val id: String? = null,
    val name: String? = null,
    val input: JsonElement? = null
)

@Serializable
private data class AnthropicUsage(
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @SerialName("output_tokens") val outputTokens: Int? = null
)

// ─── Anthropic Native Tool Calling DTOs ──────────────────────────────────────

@Serializable
private data class AnthropicToolDef(
    val name: String,
    val description: String,
    @SerialName("input_schema") val inputSchema: JsonElement
)

// ─── Anthropic SSE streaming DTOs ────────────────────────────────────────────

@Serializable
private data class AnthropicStreamMessage(
    val usage: AnthropicUsage? = null
)

@Serializable
private data class AnthropicStreamEvent(
    val type: String = "",
    val index: Int? = null,
    val delta: AnthropicStreamDelta? = null,
    @SerialName("content_block") val contentBlock: AnthropicStreamContentBlock? = null,
    val message: AnthropicStreamMessage? = null,
    val usage: AnthropicUsage? = null
)

@Serializable
private data class AnthropicStreamDelta(
    val type: String = "",
    val text: String? = null,
    val thinking: String? = null,
    @SerialName("partial_json") val partialJson: String? = null,
    @SerialName("stop_reason") val stopReason: String? = null
)

// ─── OpenAI-compatible Chat Completions API DTOs ─────────────────────────────

@Serializable
private data class OpenAiRequest(
    val model: String,
    val messages: List<OpenAiMessage>,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    val temperature: Double? = null,
    val stream: Boolean = false,
    @SerialName("stream_options") val streamOptions: Map<String, Boolean>? = null,
    val tools: List<OpenAiToolDef>? = null,
    @SerialName("tool_choice") val toolChoice: String? = null
)

@Serializable
internal data class OpenAiMessage(
    val role: String, val content: JsonElement,
    @SerialName("tool_calls") val toolCalls: List<OpenAiToolCall>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null
)

@Serializable
private data class OpenAiResponse(
    val choices: List<OpenAiChoice> = emptyList(),
    val usage: OpenAiUsage? = null
)

@Serializable
private data class OpenAiChoice(
    val message: OpenAiResponseMessage = OpenAiResponseMessage("assistant"),
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
private data class OpenAiResponseMessage(
    val role: String,
    val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    val thought: String? = null,
    @SerialName("tool_calls") val toolCalls: List<OpenAiToolCall>? = null
)

@Serializable
private data class OpenAiMessageContent(val role: String, val content: String = "")

@Serializable
private data class OpenAiUsage(
    @SerialName("prompt_tokens") val promptTokens: Int = 0,
    @SerialName("completion_tokens") val completionTokens: Int = 0,
    @SerialName("total_tokens") val totalTokens: Int = 0,
    @SerialName("prompt_tokens_details") val promptDetails: JsonElement? = null,
    @SerialName("completion_tokens_details") val completionDetails: JsonElement? = null
) {
    fun toTokenUsage() = TokenUsage(
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
        cachedInputTokens = optionalCount(promptDetails, "cached_tokens"),
        reasoningTokens = optionalCount(completionDetails, "reasoning_tokens")
    )

    // Compatible servers can omit these fields or use a different optional details shape.
    private fun optionalCount(details: JsonElement?, name: String): Int? {
        val value = (details as? JsonObject)?.get(name) as? JsonPrimitive ?: return null
        return value.takeUnless { it.isString }?.intOrNull?.takeIf { it >= 0 }
    }
}

// ─── OpenAI Native Tool Calling DTOs ─────────────────────────────────────────

@OptIn(ExperimentalSerializationApi::class)
@Serializable
private data class OpenAiToolDef(
    @EncodeDefault(EncodeDefault.Mode.ALWAYS) val type: String = "function",
    val function: OpenAiFunction
)

@Serializable
private data class OpenAiFunction(
    val name: String,
    val description: String,
    val parameters: JsonElement
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class OpenAiToolCall(
    val id: String,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS) val type: String = "function",
    val function: OpenAiToolCallFunction,
    @SerialName("extra_content") val extraContent: JsonObject? = null
)

@Serializable
internal data class OpenAiToolCallFunction(
    val name: String,
    val arguments: String = ""
)

// ─── OpenAI SSE streaming DTOs ────────────────────────────────────────────────

@Serializable
private data class OpenAiStreamChunk(
    val choices: List<OpenAiStreamChoice> = emptyList(),
    val usage: OpenAiUsage? = null
)

@Serializable
private data class OpenAiStreamChoice(
    val delta: OpenAiStreamDelta = OpenAiStreamDelta(),
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
private data class OpenAiStreamDelta(
    val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    val thought: String? = null,
    @SerialName("tool_calls") val toolCalls: List<OpenAiStreamToolCallDelta>? = null
)

@Serializable
private data class OpenAiStreamToolCallDelta(
    val index: Int = 0,
    val id: String? = null,
    val type: String? = null,
    val function: OpenAiStreamToolCallFunctionDelta? = null,
    @SerialName("extra_content") val extraContent: JsonObject? = null
)

@Serializable
private data class OpenAiStreamToolCallFunctionDelta(
    val name: String? = null,
    val arguments: String? = null
)

// ─── CompletionService ────────────────────────────────────────────────────────

/**
 * Real HTTP completion service that routes [CompletionRequest]s to the appropriate
 * AI provider endpoint using [HttpURLConnection] and kotlinx-serialization-json.
 *
 * Supported providers:
 *  - **Anthropic** — `api.anthropic.com/v1/messages` (proprietary format)
 *  - **All others** — OpenAI-compatible `chat/completions` endpoint
 *
 * Vision support: when a message contains image [AttachmentMeta] with [base64Data]
 * populated, the content is sent as a multi-part content array (images + text)
 * following the provider's specification.
 */
class CompletionService(
    private val settingsRepository: com.omnidev.workspace.data.repository.SettingsRepository? = null
) {

    companion object {
        private const val CONNECT_TIMEOUT_MS = 30_000
        private const val READ_TIMEOUT_MS    = 120_000
    }

    private suspend fun endpointFor(request: CompletionRequest, provider: ModelProvider): String {
        if (provider != ModelProvider.CUSTOM_OPENAI) return baseUrlFor(provider)
        val raw = request.customBaseUrl ?: settingsRepository?.observeCustomOpenAiBaseUrl()?.first()
            ?: throw IOException("Set the custom provider base URL in Providers.")
        return ProviderEndpoint.normalize(raw)
    }

    // ── Retry helper ──────────────────────────────────────────────────────────

    /**
     * Executes [block] and retries up to [maxRetries] times with exponential backoff
     * when the call throws a retryable [IOException] (HTTP 429 or 5xx).
     *
     * Delays: 1 s → 2 s → 4 s → … capped at 30 s.
     * [CancellationException] is always rethrown immediately.
     */
    private suspend fun <T> withRetry(maxRetries: Int = 3, block: suspend () -> T): T {
        for (attempt in 0..maxRetries) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // AgentPipeline owns cooldown retries; do not multiply its retry budget.
                if (e is RateLimitException || !isRetryableError(e) || attempt >= maxRetries) throw e
                // Exponential backoff: 1s, 2s, 4s (with default maxRetries=3)
                val backoffMs = minOf(1_000L shl attempt, 30_000L)
                delay(backoffMs)
            }
        }
        error("withRetry: loop exited without returning — this should never happen")
    }

    private fun isRetryableError(e: IOException): Boolean {
        val msg = e.message ?: return false
        return msg.contains("429") || msg.contains("Rate limit") ||
            msg.contains("500") || msg.contains("502") || msg.contains("503") ||
            msg.contains("Retrying")
    }

    // ── GitHub Copilot session token ──────────────────────────────────────────
    // Delegated entirely to CopilotSessionManager, which:
    //  • Maintains a persistent cache in SharedPreferences (survives app restarts)
    //  • Keeps an in-memory fast-path to avoid I/O on every request
    //  • Uses a coroutine Mutex to prevent concurrent exchange races
    //  • Exchanges the OAuth token via GET https://api.github.com/copilot_internal/v2/token
    //    with the "vscode-chat" Copilot-Integration-Id — same as VS Code and opencode.

    /**
     * Returns the effective API key for a request.
     * For GITHUB_COPILOT the raw OAuth token is exchanged for a short-lived session
     * token via [CopilotSessionManager].  For all other providers the key is returned
     * as-is.
     *
     * NOTE: This is a blocking wrapper around a suspend function — it must only be
     * called from an existing coroutine context (all call-sites are inside suspend funs).
     */
    private suspend fun resolveApiKey(provider: ModelProvider, rawKey: String): String =
        if (provider == ModelProvider.GITHUB_COPILOT)
            CopilotSessionManager.getSessionToken(rawKey)
        else
            rawKey

    /**
     * Returns the provider's API base URL (no trailing slash).
     */
    private fun baseUrlFor(provider: ModelProvider): String = when (provider) {
        ModelProvider.ANTHROPIC     -> "https://api.anthropic.com"
        ModelProvider.OPENAI        -> "https://api.openai.com/v1"
        ModelProvider.GEMINI        -> "https://generativelanguage.googleapis.com/v1beta/openai"
        ModelProvider.XAI           -> "https://api.x.ai/v1"
        ModelProvider.DEEPSEEK      -> "https://api.deepseek.com/v1"
        ModelProvider.MISTRAL       -> "https://api.mistral.ai/v1"
        ModelProvider.GROQ          -> "https://api.groq.com/openai/v1"
        ModelProvider.CEREBRAS      -> "https://api.cerebras.ai/v1"
        ModelProvider.COHERE        -> "https://api.cohere.ai/compatibility/v1"
        ModelProvider.TOGETHER      -> "https://api.together.xyz/v1"
        ModelProvider.FIREWORKS     -> "https://api.fireworks.ai/inference/v1"
        ModelProvider.PERPLEXITY    -> "https://api.perplexity.ai"
        ModelProvider.NVIDIA        -> "https://integrate.api.nvidia.com/v1"
        ModelProvider.MINIMAX       -> "https://api.minimax.chat/v1"
        ModelProvider.VERCEL_AI_GATEWAY -> "https://ai-gateway.vercel.sh/v1"
        ModelProvider.HUGGING_FACE  -> "https://router.huggingface.co/v1"
        ModelProvider.GITHUB_COPILOT -> "https://api.githubcopilot.com"
        ModelProvider.GITHUB_MODELS  -> throw IOException(GITHUB_MODELS_RETIRED)
        ModelProvider.OPEN_ROUTER   -> "https://openrouter.ai/api/v1"
        ModelProvider.ZENMUX -> "https://zenmux.ai/api/v1"
        ModelProvider.Z_AI -> "https://api.z.ai/api/paas/v4"
        ModelProvider.CUSTOM_OPENAI -> error("Custom provider requires a configured base URL")
        ModelProvider.LOCAL_EDGE    -> "http://localhost"
    }

    /**
     * Executes the completion request, dispatching to the provider-specific HTTP call.
     *
     * @throws IOException if the API call fails (including non-2xx responses).
     * @throws CancellationException on coroutine cancellation.
     */
    suspend operator fun invoke(request: CompletionRequest): CompletionResponse =
        withContext(Dispatchers.IO) {
            requireConcreteModel(request.modelId)
            val model = ModelRegistry.findModelById(request.modelId)
                ?: ModelRegistry.getModelById(request.modelId)

            if (model.provider == ModelProvider.GITHUB_MODELS) throw IOException(GITHUB_MODELS_RETIRED)
            if (model.provider == ModelProvider.LOCAL_EDGE) {
                return@withContext callLocalEdge(request)
            }

            val apiKey = request.apiKey
                ?: throw IOException(
                    "No API key configured for ${model.provider.displayName}. " +
                        "Add one via the Providers screen (Settings → API Keys)."
                )

            if (model.provider == ModelProvider.ANTHROPIC) {
                withRetry(maxRetries = if (request.retryManagedByCaller) 0 else 2) { callAnthropic(request, model.provider, apiKey) }
            } else {
                withRetry(maxRetries = if (request.retryManagedByCaller) 0 else 2) { callOpenAiCompatible(request, model.provider, apiKey) }
            }
        }

    // ── Local Edge (on-device GGUF) ───────────────────────────────────────────

    private suspend fun callLocalEdge(request: CompletionRequest): CompletionResponse {
        requireLocalImageSupport(request)
        val engine = LocalEngineHolder.engine
        if (!engine.isLoaded) {
            throw IOException(
                "No local model loaded. Please load a GGUF model in Settings → Local Edge Model."
            )
        }
        val prompt = buildLocalPrompt(request)
        val sb = StringBuilder()
        engine.generateResponse(prompt).collect { token -> sb.append(token) }
        return CompletionResponse(content = sb.toString())
    }

    private suspend fun streamLocalEdge(
        request: CompletionRequest,
        onChunk: suspend (String) -> Unit
    ): CompletionResponse {
        requireLocalImageSupport(request)
        val engine = LocalEngineHolder.engine
        if (!engine.isLoaded) {
            throw IOException(
                "No local model loaded. Please load a GGUF model in Settings → Local Edge Model."
            )
        }
        val prompt = buildLocalPrompt(request)
        val sb = StringBuilder()
        engine.generateResponse(prompt).collect { token ->
            onChunk(token)
            sb.append(token)
        }
        return CompletionResponse(content = sb.toString())
    }

    private fun requireLocalImageSupport(request: CompletionRequest) {
        if (request.messages.any { message ->
                message.attachments.any { it.mediaType == AttachmentMediaType.IMAGE && !it.base64Data.isNullOrBlank() }
            }
        ) {
            throw IOException("Local Edge cannot inspect image attachments. Choose a vision-capable model.")
        }
    }

    /**
     * Builds a plain-text prompt from the request's system prompt and message history,
     * suitable for local llama.cpp inference (no JSON/tool-call formatting).
     */
    private fun buildLocalPrompt(request: CompletionRequest): String {
        val sb = StringBuilder()
        if (!request.systemPrompt.isNullOrBlank()) {
            sb.append("System: ").append(request.systemPrompt).append("\n\n")
        }
        for (msg in request.messages) {
            val roleLabel = when (msg.role) {
                MessageRole.USER      -> "User"
                MessageRole.ASSISTANT -> "Assistant"
                MessageRole.SYSTEM    -> "System"
                MessageRole.TOOL      -> "Tool"
            }
            if (msg.content.isNotBlank()) {
                sb.append(roleLabel).append(": ").append(msg.content).append("\n")
            }
        }
        sb.append("Assistant:")
        return sb.toString()
    }

    // ── Anthropic Messages API ────────────────────────────────────────────────

    private fun anthropicSystem(request: CompletionRequest): String =
        (listOfNotNull(request.systemPrompt) + request.messages.filter { it.role == MessageRole.SYSTEM }.map { it.content }).joinToString("\n\n")

    internal fun anthropicMessages(request: CompletionRequest): List<AnthropicMessage> =
        request.messages.filter { it.role != MessageRole.SYSTEM }.map { msg ->
            val blocks = buildJsonArray {
                // Anthropic requires tool_result blocks to lead the turn they answer; an image block
                // placed before them is a 400, so the result comes first and the evidence follows.
                msg.toolResults.forEach { result -> add(buildJsonObject {
                    put("type", "tool_result"); put("tool_use_id", result.toolCallId)
                    put("content", result.output); put("is_error", result.isError)
                }) }
                if (msg.content.isNotBlank() && (msg.role != MessageRole.TOOL || msg.toolResults.isEmpty())) {
                    add(buildJsonObject { put("type", "text"); put("text", msg.content) })
                }
                msg.attachments.filter { it.mediaType == AttachmentMediaType.IMAGE && it.base64Data != null }.forEach { img ->
                    add(buildJsonObject { put("type", "image"); putJsonObject("source") {
                        put("type", "base64"); put("media_type", img.mimeType); put("data", img.base64Data!!)
                    } })
                }
                msg.toolCalls.forEach { call -> add(buildJsonObject {
                    put("type", "tool_use"); put("id", call.id); put("name", call.name)
                    putJsonObject("input") { call.arguments.forEach { (key, value) ->
                        put(key, JsonPrimitive(value))
                    } }
                }) }
                if (msg.content.isBlank() && msg.attachments.isEmpty() && msg.toolCalls.isEmpty() && msg.toolResults.isEmpty()) add(buildJsonObject { put("type", "text"); put("text", msg.content.ifBlank { "(empty message)" }) })
            }
            AnthropicMessage(if (msg.role == MessageRole.ASSISTANT) "assistant" else "user", blocks)
        }

    private suspend fun callAnthropic(
        request: CompletionRequest,
        provider: ModelProvider,
        apiKey: String
    ): CompletionResponse {
        val url = URL("${baseUrlFor(provider)}/v1/messages")

        val messages = anthropicMessages(request)

        val anthropicTools = request.tools?.map { it.toAnthropicToolDef() }

        val body = json.encodeToString(
            AnthropicRequest.serializer(),
            AnthropicRequest(
                model = request.modelId.substringAfter("::"),
                maxTokens = request.maxTokens,
                messages = messages,
                system = anthropicSystem(request),
                temperature = anthropicTemperature(request.modelId, request.temperature),
                tools = anthropicTools
            )
        )

        val responseJson = postJson(
            url = url,
            body = body,
            headers = mapOf(
                "x-api-key" to apiKey,
                "anthropic-version" to "2023-06-01",
                "anthropic-beta" to "prompt-caching-2024-07-31"
            )
        )

        val parsed = json.decodeFromString(AnthropicResponse.serializer(), responseJson)
        val textContent = parsed.content
            .filter { it.type == "text" }
            .joinToString("") { it.text }

        val toolCalls = parsed.content
            .filter { it.type == "tool_use" }
            .mapIndexed { idx, block ->
                val decoded = decodeAnthropicToolInput(block.name.orEmpty(), block.input)
                ToolCall(
                    id = block.id ?: "tool_$idx",
                    name = block.name ?: "",
                    arguments = decoded.arguments,
                    argumentError = decoded.error
                )
            }

        return CompletionResponse(
            content = textContent,
            toolCalls = toolCalls,
            finishReason = parsed.stopReason,
            tokensUsed = parsed.usage?.let {
                val input = it.inputTokens ?: 0
                val output = it.outputTokens ?: 0
                TokenUsage(promptTokens = input, completionTokens = output, totalTokens = input + output)
            }
        )
    }

    // ── OpenAI-compatible Chat Completions API ────────────────────────────────

    internal fun openAiMessages(request: CompletionRequest): List<OpenAiMessage> = buildList {
        request.systemPrompt?.let { add(OpenAiMessage("system", JsonPrimitive(it))) }
        request.messages.forEach { msg ->
            if (msg.role == MessageRole.TOOL) {
                msg.toolResults.forEach { result ->
                    add(OpenAiMessage("tool", JsonPrimitive(result.output), toolCallId = result.toolCallId))
                }
                if (msg.toolResults.isEmpty()) add(OpenAiMessage("user", JsonPrimitive(msg.content)))
                // The tool role is text-only here, so a tool's images travel in the turn after it.
                val toolImages = msg.attachments.filter { it.mediaType == AttachmentMediaType.IMAGE && it.base64Data != null }
                if (toolImages.isNotEmpty()) {
                    add(OpenAiMessage("user", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", "Image from the tool result above: " + toolImages.joinToString(", ") { it.fileName })
                        })
                        toolImages.forEach { img ->
                            add(buildJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") { put("url", "data:${img.mimeType};base64,${img.base64Data}") }
                            })
                        }
                    }))
                }
            } else {
                val images = msg.attachments.filter { it.mediaType == AttachmentMediaType.IMAGE && it.base64Data != null }
                val content = if (images.isEmpty()) JsonPrimitive(msg.content) else buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", msg.content) })
                    images.forEach { img -> add(buildJsonObject {
                        put("type", "image_url")
                        putJsonObject("image_url") { put("url", "data:${img.mimeType};base64,${img.base64Data}") }
                    }) }
                }
                val calls = msg.toolCalls.takeIf { it.isNotEmpty() }?.map { call ->
                    OpenAiToolCall(call.id, function = OpenAiToolCallFunction(call.name,
                        buildJsonObject { call.arguments.forEach { (key, value) ->
                            put(key, JsonPrimitive(value))
                        } }.toString()), extraContent = call.extraContent)
                }
                add(OpenAiMessage(msg.role.name.lowercase(java.util.Locale.ROOT), content, toolCalls = calls))
            }
        }
    }

    private suspend fun callOpenAiCompatible(
        request: CompletionRequest,
        provider: ModelProvider,
        apiKey: String
    ): CompletionResponse {
        val url = URL("${endpointFor(request, provider)}/chat/completions")

        val messages = openAiMessages(request)

        val openAiTools = request.tools?.takeIf { it.isNotEmpty() }?.map { it.toOpenAiToolDef() }

        // GitHub Models uses a "github/" prefix in registry IDs for uniqueness;
        // strip it before sending to the Azure inference endpoint.
        // GitHub Copilot uses a "copilot/" prefix similarly; strip before sending to api.githubcopilot.com.
        val rawModelId = request.customModelId ?: request.modelId.substringAfter("::")
        val apiModelId = when (provider) {
            ModelProvider.GITHUB_MODELS  -> rawModelId.removePrefix("github/")
            ModelProvider.GITHUB_COPILOT -> rawModelId.removePrefix("copilot/")
            else                         -> rawModelId
        }

        val body = json.encodeToString(
            OpenAiRequest.serializer(),
            OpenAiRequest(
                model = apiModelId,
                messages = messages,
                maxTokens = request.maxTokens,
                temperature = request.temperature,
                tools = openAiTools,
                toolChoice = if (openAiTools != null) "auto" else null
            )
        )

        val extraHeaders: Map<String, String> = when (provider) {
            ModelProvider.GITHUB_COPILOT -> mapOf(
                "Editor-Version" to "vscode/1.0.0",
                "Editor-Plugin-Version" to "copilot-chat/0.1.0",
                "Copilot-Integration-Id" to "vscode-chat",
                "openai-organization" to "github-copilot"
            )
            ModelProvider.GITHUB_MODELS -> mapOf(
                "X-GitHub-Api-Version" to "2022-11-28"
            )
            else -> emptyMap()
        }

        val responseJson = postJson(
            url = url,
            body = body,
            headers = mapOf("Authorization" to "Bearer ${resolveApiKey(provider, apiKey)}") + extraHeaders
        )

        val parsed = json.decodeFromString(OpenAiResponse.serializer(), responseJson)
        val choice = parsed.choices.firstOrNull()

        val toolCalls = choice?.message?.toolCalls?.map { tc ->
            val decoded = com.omnidev.workspace.data.model.ToolArgumentCodec.decodeProviderCall(tc.function.name, tc.function.arguments)
            ToolCall(
                id = tc.id,
                name = tc.function.name,
                arguments = decoded.arguments,
                argumentError = decoded.error,
                extraContent = tc.extraContent
            )
        } ?: emptyList()

        return CompletionResponse(
            content = choice?.message?.content ?: "",
            toolCalls = toolCalls,
            thinkingContent = choice?.message?.reasoningContent ?: choice?.message?.thought,
            finishReason = choice?.finishReason,
            tokensUsed = parsed.usage?.toTokenUsage()
        )
    }

    // ── Streaming completion (SSE) ────────────────────────────────────────────

    /**
     * Streams a completion request using Server-Sent Events (SSE).
     *
     * Calls the provider with `stream: true`, reads each `data:` line as it arrives,
     * and invokes [onChunk] with each text delta. Returns the accumulated
     * [CompletionResponse] once the stream is complete.
     *
     * This gives users a real-time typewriter-style response experience instead of
     * waiting for the entire response to arrive.
     *
     * @param request The completion request.
     * @param onChunk Called for each streamed text delta.
     * @throws IOException on network failure or non-2xx responses.
     */
    suspend fun stream(
        request: CompletionRequest,
        onChunk: suspend (String) -> Unit
    ): CompletionResponse = withContext(Dispatchers.IO) {
        requireConcreteModel(request.modelId)
        val model = ModelRegistry.findModelById(request.modelId)
                ?: ModelRegistry.getModelById(request.modelId)

        if (model.provider == ModelProvider.GITHUB_MODELS) throw IOException(GITHUB_MODELS_RETIRED)
        if (model.provider == ModelProvider.LOCAL_EDGE) {
            return@withContext streamLocalEdge(request, onChunk)
        }

        val apiKey = request.apiKey
            ?: throw IOException(
                "No API key configured for ${model.provider.displayName}. " +
                    "Add one via the Providers screen (Settings → API Keys)."
            )

        var emitted = false
        val chunks: suspend (String) -> Unit = { chunk -> emitted = true; onChunk(chunk) }
        try {
            if (model.provider == ModelProvider.ANTHROPIC) streamAnthropic(request, model.provider, apiKey, chunks)
            else streamOpenAiCompatible(request, model.provider, apiKey, chunks)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: IOException) {
            if (emitted) throw PartialCompletionException(error)
            throw error
        }
    }

    private suspend fun streamOpenAiCompatible(
        request: CompletionRequest,
        provider: ModelProvider,
        apiKey: String,
        onChunk: suspend (String) -> Unit
    ): CompletionResponse {
        val url = URL("${endpointFor(request, provider)}/chat/completions")

        val messages = openAiMessages(request)

        // GitHub Models uses a "github/" prefix in registry IDs for uniqueness;
        // strip it before sending to the Azure inference endpoint.
        // GitHub Copilot uses a "copilot/" prefix similarly; strip before sending to api.githubcopilot.com.
        val rawModelId = request.customModelId ?: request.modelId.substringAfter("::")
        val apiModelIdStream = when (provider) {
            ModelProvider.GITHUB_MODELS  -> rawModelId.removePrefix("github/")
            ModelProvider.GITHUB_COPILOT -> rawModelId.removePrefix("copilot/")
            else                         -> rawModelId
        }

        val openAiToolsStream = request.tools?.takeIf { it.isNotEmpty() }?.map { it.toOpenAiToolDef() }

        val body = json.encodeToString(
            OpenAiRequest.serializer(),
            OpenAiRequest(
                model = apiModelIdStream,
                messages = messages,
                maxTokens = request.maxTokens,
                temperature = request.temperature,
                stream = true,
                streamOptions = mapOf("include_usage" to true),
                tools = openAiToolsStream,
                toolChoice = if (openAiToolsStream != null) "auto" else null
            )
        )

        val extraHeaders: Map<String, String> = when (provider) {
            ModelProvider.GITHUB_COPILOT -> mapOf(
                "Editor-Version" to "vscode/1.0.0",
                "Editor-Plugin-Version" to "copilot-chat/0.1.0",
                "Copilot-Integration-Id" to "vscode-chat",
                "openai-organization" to "github-copilot"
            )
            ModelProvider.GITHUB_MODELS -> mapOf(
                "X-GitHub-Api-Version" to "2022-11-28"
            )
            else -> emptyMap()
        }

        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout    = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("Authorization", "Bearer ${resolveApiKey(provider, apiKey)}")
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
        }

        conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }

        val responseCode = conn.responseCode
        if (responseCode == 429) {
            val retryAfterMs = parseRetryAfter(conn.getHeaderField("Retry-After"))
            conn.disconnect()
            throw RateLimitException(retryAfterMs)
        }
        if (responseCode !in 200..299) {
            val errorBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            conn.disconnect()
            if (ModelCapabilityException.fromHttp(responseCode, errorBody)) throw ModelCapabilityException()
            val friendlyMessage = when (responseCode) {
                401 -> "API key is invalid or expired. Update it in Settings → API Keys."
                402 -> "Insufficient quota or billing issue. Check your account on the provider's dashboard."
                403 -> "Access forbidden. Your API key may not have permission to use this model."
                404 -> "Model not found (${url.host}). The selected model may not be available on your API tier."
                422 -> "Invalid request format. The provider rejected the payload (unprocessable entity)."
                429 -> "Rate limit exceeded. The agent will retry automatically after a short delay."
                500, 502, 503 -> "The provider's server encountered an error ($responseCode). Try again shortly."
                else -> "API error $responseCode from ${url.host}: $errorBody"
            }
            throw IOException(friendlyMessage)
        }

        var finished = false
        var finishReason: String? = null
        val fullContent = StringBuilder()
        val fullReasoning = StringBuilder()
        var totalTokens: OpenAiUsage? = null
        // Tool call accumulation: indexed by tool call index
        val tcIds   = mutableMapOf<Int, String>()
        val tcNames = mutableMapOf<Int, String>()
        val tcArgs  = mutableMapOf<Int, StringBuilder>()
        val tcExtra = mutableMapOf<Int, JsonObject>()

        conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            while (true) {
                // Usage can follow the terminal choice. A disconnect here cannot truncate that choice.
                val l = try { reader.readLine() } catch (error: IOException) {
                    if (finished) break else throw error
                } ?: break
                if (!l.startsWith("data:")) continue
                val data = l.substring(5).trim()
                if (data == "[DONE]") { finished = true; break }
                try {
                    if (json.parseToJsonElement(data).jsonObject["error"] != null) throw IOException("Provider reported a streaming error.")
                    val chunk = json.decodeFromString(OpenAiStreamChunk.serializer(), data)
                    if (chunk.usage != null) {
                        totalTokens = chunk.usage
                    }
                    val choice = chunk.choices.firstOrNull() ?: continue
                    choice.finishReason?.let { finishReason = it; finished = true }
                    val reasoning = choice.delta.reasoningContent ?: choice.delta.thought
                    if (!reasoning.isNullOrEmpty()) {
                        fullReasoning.append(reasoning)
                        request.onReasoning?.invoke(reasoning)
                    }
                    // Accumulate text content
                    val textDelta = choice.delta.content
                    if (!textDelta.isNullOrEmpty()) {
                        fullContent.append(textDelta)
                        onChunk(textDelta)
                    }
                    // Accumulate tool call deltas
                    choice.delta.toolCalls?.forEach { tcDelta ->
                        val idx = tcDelta.index
                        tcDelta.extraContent?.let { tcExtra[idx] = it }
                        tcDelta.id?.let { if (it.isNotEmpty()) tcIds[idx] = it }
                        tcDelta.function?.name?.let { name ->
                            tcNames[idx] = mergeToolName(tcNames[idx].orEmpty(), name)
                        }
                        tcDelta.function?.arguments?.let { args ->
                            tcArgs.getOrPut(idx) { StringBuilder() }.append(args)
                        }
                    }
                } catch (_: kotlinx.serialization.SerializationException) { /* skip malformed SSE events */ }
            }
        }
        conn.disconnect()
        if (!finished) throw EOFException("Provider stream ended before a finish event.")

        val toolCalls = tcIds.keys.sorted().map { idx ->
            val decoded = com.omnidev.workspace.data.model.ToolArgumentCodec.decodeProviderCall(tcNames[idx].orEmpty(), tcArgs[idx]?.toString())
            ToolCall(
                id        = tcIds[idx]   ?: "tool_$idx",
                name      = tcNames[idx]?.toString() ?: "",
                arguments = decoded.arguments,
                argumentError = decoded.error,
                extraContent = tcExtra[idx]
            )
        }

        return CompletionResponse(
            content      = fullContent.toString(),
            thinkingContent = fullReasoning.toString().ifBlank { null },
            toolCalls    = toolCalls,
            finishReason = finishReason,
            tokensUsed   = totalTokens?.toTokenUsage()
        )
    }

    private suspend fun streamAnthropic(
        request: CompletionRequest,
        provider: ModelProvider,
        apiKey: String,
        onChunk: suspend (String) -> Unit
    ): CompletionResponse {
        val url = URL("${baseUrlFor(provider)}/v1/messages")

        val messages = anthropicMessages(request)

        val anthropicTools = request.tools?.map { it.toAnthropicToolDef() }

        val body = json.encodeToString(
            AnthropicRequest.serializer(),
            AnthropicRequest(
                model = request.modelId.substringAfter("::"),
                maxTokens = request.maxTokens,
                messages = messages,
                system = anthropicSystem(request),
                temperature = anthropicTemperature(request.modelId, request.temperature),
                stream = true,
                tools = anthropicTools
            )
        )

        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout    = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
            setRequestProperty("anthropic-beta", "prompt-caching-2024-07-31")
        }

        conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }

        val responseCode = conn.responseCode
        if (responseCode == 429) {
            val retryAfterMs = parseRetryAfter(conn.getHeaderField("Retry-After"))
            conn.disconnect()
            throw RateLimitException(retryAfterMs)
        }
        if (responseCode !in 200..299) {
            val errorBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            conn.disconnect()
            if (ModelCapabilityException.fromHttp(responseCode, errorBody)) throw ModelCapabilityException()
            val friendlyMessage = when (responseCode) {
                401 -> "API key is invalid or expired. Update it in Settings → API Keys."
                402 -> "Insufficient quota or billing issue. Check your account on the provider's dashboard."
                403 -> "Access forbidden. Your API key may not have permission to use this model."
                404 -> "Model not found. The selected model may not be available on your API tier."
                429 -> "Rate limit exceeded. The agent will retry automatically after a short delay."
                500, 502, 503 -> "Anthropic server error ($responseCode). Try again shortly."
                else -> "API error $responseCode from ${url.host}: $errorBody"
            }
            throw IOException(friendlyMessage)
        }

        return try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                readAnthropicStream(reader, request.onReasoning, onChunk)
            }
        } finally {
            conn.disconnect()
        }
    }

    // ── Shared HTTP helper ─────────────────────────────────────────────────────

    /**
     * Makes a POST request with a JSON body and returns the response body string.
     *
     * HTTP error codes are mapped to user-friendly [IOException] messages so the
     * [AgentPipeline] can surface them directly without exposing raw JSON to the user.
     */
    private fun postJson(
        url: URL,
        body: String,
        headers: Map<String, String>
    ): String {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }

        conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }

        val responseCode = conn.responseCode
        if (responseCode == 429) {
            val retryAfterMs = parseRetryAfter(conn.getHeaderField("Retry-After"))
            conn.disconnect()
            throw RateLimitException(retryAfterMs)
        }
        if (responseCode in 200..299) {
            val responseBody = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            conn.disconnect()
            return responseBody
        }

        val errorBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        conn.disconnect()
        if (ModelCapabilityException.fromHttp(responseCode, errorBody)) throw ModelCapabilityException()

        // Map common HTTP error codes to actionable user-facing messages.
        val friendlyMessage = when (responseCode) {
            401 -> "API key is invalid or expired. Update it in Settings → API Keys."
            402 -> "Insufficient quota or billing issue. Check your account on the provider's dashboard."
            403 -> "Access forbidden. Your API key may not have permission to use this model."
            404 -> "Model not found (${url.host}). The selected model may not be available on your API tier."
            422 -> "Invalid request format. The provider rejected the payload (unprocessable entity). Check model parameters."
            429 -> "Rate limit exceeded. The agent will retry automatically after a short delay."
            500, 502, 503 -> "The provider's server encountered an error ($responseCode). Try again shortly."
            else -> "API error $responseCode from ${url.host}: $errorBody"
        }
        throw IOException(friendlyMessage)
    }
}

internal suspend fun readAnthropicStream(
    reader: BufferedReader,
    onReasoning: (suspend (String) -> Unit)? = null,
    onChunk: suspend (String) -> Unit = {}
): CompletionResponse {
    val fullContent = StringBuilder()
    val fullReasoning = StringBuilder()
    var finished = false
    var stopReason: String? = null
    // Tool-use accumulation: indexed by content block index
    val toolUseIds   = mutableMapOf<Int, String>()
    val toolUseNames = mutableMapOf<Int, String>()
    val toolUseArgs  = mutableMapOf<Int, StringBuilder>()
    val toolInitialInputs = mutableMapOf<Int, JsonElement>()
    var inputTokens = 0
    var outputTokens = 0

    var line: String?
    while (reader.readLine().also { line = it } != null) {
        val l = line!!
        if (!l.startsWith("data:")) continue
        val data = l.substring(5).trim()
        try {
            val event = json.decodeFromString(AnthropicStreamEvent.serializer(), data)
            val usage = when (event.type) {
                "message_start" -> event.message?.usage
                "message_delta" -> event.usage
                else -> null
            }
            // Anthropic reports cumulative usage. A missing field leaves its previous count intact.
            usage?.inputTokens?.let { inputTokens = it }
            usage?.outputTokens?.let { outputTokens = it }
            if (event.type == "message_delta") event.delta?.stopReason?.let { stopReason = it }
            if (event.type == "message_stop") {
                finished = true
                break
            }
            if (event.type == "error") throw IOException("Provider reported an error during streaming.")
            when (event.type) {
                "content_block_start" -> {
                    val block = event.contentBlock
                    if (block?.type == "tool_use") {
                        val idx = event.index ?: 0
                        toolUseIds[idx]   = block.id   ?: "tool_$idx"
                        toolUseNames[idx] = block.name ?: ""
                        block.input?.let { toolInitialInputs[idx] = it }
                    }
                }
                "content_block_delta" -> {
                    val idx = event.index ?: 0
                    val delta = event.delta
                    when (delta?.type) {
                        "thinking_delta" -> {
                            delta.thinking?.let { fullReasoning.append(it); onReasoning?.invoke(it) }
                        }
                        "text_delta" -> {
                            val text = delta.text
                            if (!text.isNullOrEmpty()) {
                                fullContent.append(text)
                                onChunk(text)
                            }
                        }
                        "input_json_delta" -> {
                            val partial = delta.partialJson
                            if (!partial.isNullOrEmpty()) {
                                toolUseArgs.getOrPut(idx) { StringBuilder() }.append(partial)
                            }
                        }
                    }
                }
            }
        } catch (_: kotlinx.serialization.SerializationException) { /* skip malformed SSE events */ }
    }
    if (!finished) throw EOFException("Provider stream ended before message_stop.")

    val toolCalls = toolUseIds.keys.sorted().map { idx ->
        val decoded = decodeAnthropicToolInput(
            toolUseNames[idx].orEmpty(), toolInitialInputs[idx], toolUseArgs[idx]?.toString()
        )
        ToolCall(
            id        = toolUseIds[idx]   ?: "tool_$idx",
            name      = toolUseNames[idx] ?: "",
            arguments = decoded.arguments,
            argumentError = decoded.error
        )
    }

    return CompletionResponse(
        content      = fullContent.toString(),
        thinkingContent = fullReasoning.toString().ifBlank { null },
        toolCalls    = toolCalls,
        finishReason = stopReason ?: "end_turn",
        tokensUsed   = if (inputTokens > 0 || outputTokens > 0) TokenUsage(inputTokens, outputTokens, inputTokens + outputTokens) else null
    )
}

/** Counts the JSON tool array sent by the selected native provider adapter. */
internal fun nativeToolSchemaChars(tools: List<ToolDefinition>, provider: ModelProvider): Int {
    if (tools.isEmpty()) return 0
    return when (provider) {
        ModelProvider.ANTHROPIC -> json.encodeToString(tools.map { it.toAnthropicToolDef() }).length
        else -> json.encodeToString(tools.map { it.toOpenAiToolDef() }).length
    }
}

/**
 * Converts a generic [ToolDefinition] to Anthropic's `input_schema` format.
 */
private fun ToolDefinition.toAnthropicToolDef(): AnthropicToolDef {
    val required = parameters.filter { it.required }.map { it.name }
    val inputSchema: JsonElement = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            parameters.forEach { param ->
                putJsonObject(param.name) {
                    put("type", param.type.lowercase())
                    put("description", param.description + if (param.requiredForActions.isEmpty()) "" else " Required for actions: ${param.requiredForActions.joinToString()}.")
                    if (param.allowedValues.isNotEmpty()) {
                        putJsonArray("enum") { param.allowedValues.forEach { add(JsonPrimitive(it)) } }
                    }
                }
            }
        }
        if (required.isNotEmpty()) {
            putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
        }
    }
    return AnthropicToolDef(name = name, description = description, inputSchema = inputSchema)
}

/**
 * Converts a generic [ToolDefinition] to OpenAI's function tool format.
 * Always includes a `required` array (even when empty) to satisfy strict validators
 * such as the Gemini OpenAI-compatibility endpoint.
 */
private fun ToolDefinition.toOpenAiToolDef(): OpenAiToolDef {
    val required = parameters.filter { it.required }.map { it.name }
    val parameters: JsonElement = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            this@toOpenAiToolDef.parameters.forEach { param ->
                putJsonObject(param.name) {
                    put("type", param.type.lowercase())
                    put("description", param.description + if (param.requiredForActions.isEmpty()) "" else " Required for actions: ${param.requiredForActions.joinToString()}.")
                    if (param.allowedValues.isNotEmpty()) {
                        putJsonArray("enum") { param.allowedValues.forEach { add(JsonPrimitive(it)) } }
                    }
                }
            }
        }
        // Always include 'required' — even as an empty array — to satisfy
        // strict OpenAPI validators (required by Gemini's OpenAI-compatible endpoint).
        putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    }
    return OpenAiToolDef(function = OpenAiFunction(
        name = name,
        description = description,
        parameters = parameters
    ))
}

/**
 * Auto selections are policies, not models. If one reaches the provider boundary (for example from a
 * background service that found no eligible candidate) fail with an accurate setup error instead of
 * letting the registry treat the policy id as an unknown or local model.
 */
internal fun requireConcreteModel(modelId: String) {
    if (modelId.startsWith("GITHUB_MODELS::", ignoreCase = true)) throw IOException(GITHUB_MODELS_RETIRED)
    if (com.omnidev.workspace.data.routing.AutoModelRouter.isAuto(modelId)) {
        throw java.io.IOException(
            "Auto has no eligible connected model. Connect a provider or choose a model in Settings."
        )
    }
}

internal const val GITHUB_MODELS_RETIRED = "GitHub Models was retired on July 30, 2026. Choose another provider; GitHub Copilot is separate."

/** Sampling is no longer supported on Claude 4.7+ (including Mythos/Fable/5).
 * Only send it for known compatible families; unknown future models fail safe by omission. */
internal fun anthropicTemperature(modelId: String, value: Double): Double? {
    val id = modelId.substringAfter("::").lowercase()
    val compatible = Regex("""^claude-(?:3(?:[-.]|$)|2(?:[-.]|$)|instant(?:[-.]|$)|(?:opus|sonnet|haiku)-4(?:[-.]([0-6])(?:-|$)|-\d{8}$|$))""").containsMatchIn(id)
    return value.takeIf { compatible && it.isFinite() }?.coerceIn(0.0, 1.0)
}
