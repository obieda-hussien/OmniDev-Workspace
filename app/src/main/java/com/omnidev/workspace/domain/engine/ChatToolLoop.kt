package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.ExecutionModeRequest
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.model.ToolCallResult
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolExecutionSemantics
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Bounded native-tool loop for Chat.
 *
 * Chat uses the permitted flavor/scoped tool set. Before spending a model call, a deterministic
 * local preflight detects obvious execution-capability gaps and proposes Agent/Team directly.
 * Completed Chat runs feed local mode-outcome learning so AUTO routing can compare real outcomes
 * instead of assuming execution modes are always superior.
 */
class ChatToolLoop(
    private val tools: ToolManager?,
    private val connected: com.omnidev.workspace.data.mcp.McpRegistry? = null,
    private val confirmConnected: (suspend (String, String?) -> Boolean)? = null
) {
    companion object {
        val WEB_TOOLS = setOf(
            "web_search", "web_search_deep", "web_scraper", "fetch_page", "scrape_multiple"
        )
        val CHAT_TOOLS = WEB_TOOLS + setOf("compress_context", "eval_expression", "brain_reflexion_search", "brain_episode_search", "brain_recent_episodes", "brain_stats", "get_trust_profile", "list_earned_capabilities", "media_generation", "headless_browser", "read_file", "read_file_lines", "search_knowledge", "vector_search", "vector_similar", "list_chat_sessions", "search_messages", "read_chat_session", "read_chat_message")
        internal const val MAX_ROUNDS = 16
        internal const val TOKEN_BUDGET = 128_000
        const val REQUEST_MODE = "request_execution_mode"

        val MODE_TOOL = ToolDefinition(
            REQUEST_MODE,
            "Ask the user to enable execution. Never needed for web research. Use AGENT for sequential execution; SWARM only for independent parallel tasks. This only proposes a mode; it does not execute anything.",
            listOf(
                ToolParameter("mode", "string", "AGENT or SWARM", allowedValues = listOf("AGENT", "SWARM")),
                ToolParameter(
                    "reason",
                    "string",
                    "Explain the missing capability and ask permission, in the user's language."
                )
            )
        )
    }

    private fun isMediaRequest(text: String): Boolean =
        !Regex("(?i)implement|debug|repository|project|script|build an app|create an app|video editor|تطبيق|مشروع|برمج|كود|واتساب|whatsapp|telegram|publish").containsMatchIn(text) &&
        Regex("(?i)image|picture|photo|video|audio|music|song|صورة|صوره|صور|فيديو|صوت|موسيقى|موسيقي|أغنية|اغنية|اغاني|أغاني").containsMatchIn(text) &&
            Regex("(?i)generat|create|draw|make|send|attach|generate|ارسم|اعمل|ولّد|ولد|انشئ|أنشئ|ابعت|اعرض").containsMatchIn(text)

    data class Result(val content: String, val request: ExecutionModeRequest? = null)

    suspend fun run(
        base: CompletionRequest,
        disabled: Set<String>,
        originMessageId: String,
        complete: suspend (CompletionRequest) -> CompletionResponse,
        event: suspend (AgentEvent) -> Unit,
        toolAccessMode: String = "ON_DEMAND",
        mentionFocus: MentionFocus = MentionFocus.parse(base.messages.lastOrNull { it.role == MessageRole.USER }?.userInput
            ?: base.messages.lastOrNull { it.role == MessageRole.USER }?.content.orEmpty())
    ): Result {
        val userRequest = base.messages.lastOrNull { it.role == MessageRole.USER }?.content.orEmpty()
        val startedAt = System.currentTimeMillis()
        var roundsObserved = 0
        var tokens = 0

        fun learnedResult(
            content: String,
            outcome: ModeOutcomeLearner.Outcome,
            request: ExecutionModeRequest? = null
        ): Result {
            try {
                ModeOutcomeLearner.recordOutcome(
                    userRequest = userRequest,
                    mode = OmniMode.CHAT,
                    outcome = outcome,
                    iterations = roundsObserved,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    tokens = tokens.takeIf { it > 0 },
                    verified = false
                )
            } catch (_: Throwable) {
                // Learning is advisory and must never affect the primary response path.
            }
            return Result(content, request)
        }

        val mediaRequest = isMediaRequest(userRequest)
        val localSuggestion = if (!OmniMode.permitted(OmniMode.AGENT) || mediaRequest || mentionFocus.active) null else AdaptiveModeRouter.fromChatRequest(userRequest)
        if (localSuggestion != null && localSuggestion.confidence >= 0.72f) {
            val request = ExecutionModeRequest(
                mode = localSuggestion.to.name,
                reason = localSuggestion.reason,
                originMessageId = originMessageId,
                sourceMode = OmniMode.CHAT.name,
                confidence = localSuggestion.confidence,
                trigger = localSuggestion.trigger.name
            )
            // Correct capability-gap detection is not a failed Chat attempt.
            return Result(localSuggestion.reason, request)
        }

        val remote = if (toolAccessMode != "DISABLED" && connected != null &&
            (toolAccessMode == "AUTO" || mentionFocus.tools.any { it.startsWith("mcp_") })) {
            kotlinx.coroutines.withTimeoutOrNull(8_000) { connected.fetchAllAvailableTools() }.orEmpty()
        } else emptyList()
        val remoteNames = remote.map { it.name }.toSet()
        val definitions = (tools?.getToolDefinitions().orEmpty() + remote)
            .filter { toolAccessMode != "DISABLED" && (it.name in CHAT_TOOLS || it.name in remoteNames) && it.name !in disabled }
            .distinct()
        mentionFocus.validateTools(definitions.map { it.name }.toSet())
        val ranked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            LocalSpecialistAdvice.rank(userRequest, definitions)
        }
        val orderedDefinitions = definitions.sortedBy { definition ->
            if (definition.name in mentionFocus.tools) -1
            else ranked.indexOf(definition.name).takeIf { it >= 0 } ?: ranked.size
        }.take(48)
        val specialistContext = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            LocalSpecialistAdvice.explanationContext(userRequest) +
                LocalSpecialistAdvice.operationContext(userRequest, orderedDefinitions)
        }
        val allowed = definitions.map { it.name }.toSet()
        val history = base.messages.toMutableList()
        val seen = mutableSetOf<String>()
        val readAttempts = mutableMapOf<String, Int>()
        var stalledBatches = 0
        val answer = StringBuilder()
        var lastTruncatedChunk: String? = null
        var finalize = false
        var continuingAnswer = false
        var round = 0

        fun fingerprint(name: String, arguments: Map<String, String>): String {
            val encoded = kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                put("arguments", kotlinx.serialization.json.buildJsonObject {
                    arguments.toSortedMap().forEach { (key, value) -> put(key, kotlinx.serialization.json.JsonPrimitive(value)) }
                })
            }.toString()
            return java.security.MessageDigest.getInstance("SHA-256").digest(encoded.toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
        }

        fun budgetReached() = learnedResult(
            answer.toString() + (if (answer.isEmpty()) "" else "\n\n") +
                "Chat reached its execution limit. Any remaining work is unfinished.",
            ModeOutcomeLearner.Outcome.ABANDONED
        )

        while (round < MAX_ROUNDS && tokens < TOKEN_BUDGET) {
            currentCoroutineContext().ensureActive()
            round++
            roundsObserved = round
            val compactions = mutableListOf<AgentEvent.ContextCompaction>()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                if (history.lastOrNull()?.toolResults?.any { it.toolName == "compress_context" && !it.isError } == true)
                    ContextCompressor.compactLocally(history) { compactions += it }
                else ContextCompressor.compactHistoricalToolEvidence(history, keepRecentToolGroups = 1)
                // Compact the prompt copy off Main; keep all saved messages and the task itself.
                ContextCompressor.checkAndCompact(history, tokenBudget = 12_000, modelId = base.modelId,
                    completionProvider = { error("Chat compaction is local") }, allowModelSummary = false,
                    emitCompaction = { compactions += it })
            }
            compactions.forEach { event(it) }
            val request = base.copy(
                messages = history.toList(),
                tools = if (!finalize && round < MAX_ROUNDS) orderedDefinitions + if (OmniMode.permitted(OmniMode.AGENT)) listOf(MODE_TOOL) else emptyList() else null,
                responsePrefix = answer.toString(),
                systemPrompt = base.systemPrompt.orEmpty() + "\n" + mentionFocus.prompt() + if (!finalize) specialistContext else if (continuingAnswer)
                    "\nContinue the interrupted final answer without tools or repetition." else
                    "\nThe last tool batch made no executable progress. Give the best answer from verified evidence, explain blocked actions, and do not request more tools or claim unfinished work is complete."
            )
            val outputAllowance = TOKEN_BUDGET - tokens - TokenAccounting.estimateInputTokens(request)
            if (outputAllowance <= 0) return budgetReached()
            val boundedRequest = request.copy(maxTokens = minOf(request.maxTokens, outputAllowance))
            val canUseTools = !finalize && request.tools?.isNotEmpty() == true

            event(AgentEvent.Thinking(round))
            val response = CompletionRetry.run(onRetry = { attempt ->
                event(AgentEvent.PhaseChanged(AgentExecutionPhase.ANALYZE, "Provider temporarily unavailable. Retrying the response ($attempt/2); completed tools will not run again."))
            }) { complete(boundedRequest.copy(retryManagedByCaller = true)) }
            val usage = TokenAccounting.usage(boundedRequest, response)
            tokens = (tokens.toLong() + usage.totalTokens).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            event(
                AgentEvent.TokenUsageUpdate(
                    iterationTokens = usage.totalTokens,
                    totalTokens = tokens,
                    budget = TOKEN_BUDGET
                )
            )

            if (response.toolCalls.isEmpty()) {
                val truncated = response.finishReason?.lowercase() in setOf("length", "max_tokens", "max_output_tokens")
                if (response.content.isBlank()) return learnedResult(
                    answer.toString().ifBlank { "The provider returned no answer. Check its response/output settings and retry." },
                    ModeOutcomeLearner.Outcome.ABANDONED)
                val chunk = fingerprint("continuation", mapOf("text" to response.content))
                if (truncated && chunk == lastTruncatedChunk) return learnedResult(
                    answer.toString() + "\n\nThe provider repeated an identical continuation; generation stopped to avoid a loop.",
                    ModeOutcomeLearner.Outcome.ABANDONED)
                answer.append(response.content)
                if (truncated) {
                    lastTruncatedChunk = chunk
                    // A provider's per-response limit is not the end of the user's task.
                    // Continue in the same saved response until EOS or user cancellation.
                    history += ChatMessage(MessageRole.ASSISTANT, response.content)
                    history += ChatMessage(MessageRole.SYSTEM,
                        "Continue the interrupted answer exactly where it ended. Do not restart, repeat previous text or use tools. Finish the original user's request.")
                    finalize = true
                    continuingAnswer = true
                    event(AgentEvent.PhaseChanged(AgentExecutionPhase.IMPLEMENT, "Continuing the response after the provider's output limit."))
                    continue
                }
                return learnedResult(
                    content = answer.toString(),
                    outcome = ModeOutcomeLearner.Outcome.SUCCESS
                )
            }
            if (tokens >= TOKEN_BUDGET || round == MAX_ROUNDS) return budgetReached()
            if (!canUseTools) {
                return learnedResult(
                    content = answer.toString() + response.content.ifBlank {
                        "The model did not provide a final answer after a blocked or repeated tool batch. Saved tool results remain available."
                    },
                    outcome = ModeOutcomeLearner.Outcome.ABANDONED
                )
            }

            history += ChatMessage(
                MessageRole.ASSISTANT,
                response.content,
                toolCalls = response.toolCalls,
                thinkingContent = response.thinkingContent
            )
            val results = mutableListOf<ToolCallResult>()

            val preflight = ToolCallPreflight(request.tools.orEmpty())
            val batchErrors = preflight.checkBatch(response.toolCalls)
            // A mode proposal is UI-only. Evaluate it independently before dispatching any
            // ordinary call, even if another call failed preflight. Never auto-escalate.
            val modeCalls = response.toolCalls.filter { it.name == REQUEST_MODE }
            val proposal = modeCalls.singleOrNull()?.takeIf { call ->
                response.toolCalls.size <= ToolCallPreflight.MAX_BATCH_SIZE &&
                    call.id.isNotBlank() && response.toolCalls.count { it.id == call.id } == 1 &&
                    preflight.check(call) == null
            }
            val proposedMode = proposal?.arguments?.get("mode")?.takeIf { it == "AGENT" || it == "SWARM" }
            val proposedReason = proposal?.arguments?.get("reason")?.trim()?.take(1200)
            if (proposal != null && proposedMode != null && OmniMode.permitted(OmniMode.valueOf(proposedMode)) &&
                !proposedReason.isNullOrBlank()) {
                event(AgentEvent.ToolExecution(proposal.name, proposal.arguments, round))
                event(AgentEvent.ToolResult(proposal.name, "Awaiting user approval; no execution started.", false, round))
                return Result(proposedReason, ExecutionModeRequest(
                    mode = proposedMode, reason = proposedReason, originMessageId = originMessageId,
                    sourceMode = OmniMode.CHAT.name, confidence = 0.90f,
                    trigger = AdaptiveModeRouter.Trigger.CHAT_CAPABILITY_GAP.name))
            }
            var madeProgress = false
            for ((callIndex, call) in response.toolCalls.withIndex()) {
                event(AgentEvent.ToolExecution(call.name, call.arguments, round))
                val validationError = batchErrors[callIndex]
                val fingerprint = fingerprint(call.name, call.arguments)
                val readOnly = call.name !in remoteNames && ToolBatchPolicy.isReadOnly(call)
                val rawResult = when {
                    validationError != null -> validationError
                    call.name !in allowed -> ToolExecutionResult(
                        "Tool unavailable in Chat. Use request_execution_mode only if execution is required.",
                        true
                    )
                    fingerprint in seen -> ToolExecutionResult(
                        "Identical request already executed or retry limit reached. Use verified prior evidence or choose a different permitted approach. Never replay an uncertain mutation.",
                        true, classification = "DUPLICATE_CALL_BLOCKED", retryable = false
                    )
                    else -> {
                        seen.add(fingerprint)
                        if (readOnly) readAttempts[fingerprint] = (readAttempts[fingerprint] ?: 0) + 1
                        try {
                            withTimeoutOrNull(60_000) {
                                if (call.name in remoteNames) {
                                    val approved = confirmConnected?.invoke("Connected service action: ${call.name}",
                                        com.omnidev.workspace.ui.chat.ConsoleRedactor.text(call.arguments.toString())) == true
                                    if (!approved) ToolExecutionResult("Connected action denied. Do not retry.", true)
                                    else {
                                        val output = connected!!.executeMcpTool(call.name, call.arguments)
                                        ToolExecutionResult(output, output.startsWith("Error", true))
                                    }
                                } else tools!!.executeTool(call.name, call.arguments, null)
                            } ?: ToolExecutionResult("Tool timed out after 60 seconds. " + if (readOnly) "A bounded read retry is allowed." else "Mutation outcome may be unknown. Verify before retrying.", true,
                                classification = if (readOnly) "TOOL_TRANSPORT_FAILURE" else "MUTATION_OUTCOME_UNKNOWN", retryable = readOnly)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            ToolExecutionResult(error.message ?: "Tool failed.", true,
                                classification = if (readOnly) "TOOL_TRANSPORT_FAILURE" else "MUTATION_OUTCOME_UNKNOWN", retryable = readOnly)
                        }
                    }
                }

                val normalized = ToolExecutionSemantics.normalize(call.name, rawResult, retrySafe = readOnly)
                val modelSafe = normalized.copy(
                    output = SensitiveObservationRedactor.redact(normalized.output)
                )
                if (modelSafe.isError) {
                    // Only actual read failures can reopen the exact fingerprint; successful
                    // reads and all mutation attempts remain protected against duplicate dispatch.
                    if (validationError == null && readOnly && readAttempts[fingerprint] == 1 &&
                        modelSafe.classification != "DUPLICATE_CALL_BLOCKED" && call.name in allowed &&
                        (modelSafe.retryable || modelSafe.classification in setOf("TOOL_TRANSPORT_FAILURE", "TIMEOUT", "NETWORK_ERROR"))) {
                        seen.remove(fingerprint)
                    }
                } else madeProgress = true
                val output = modelSafe.output.take(12_000)
                event(AgentEvent.ToolResult(call.name, output, modelSafe.isError, round))
                results += ToolCallResult(
                    call.id,
                    call.name,
                    output,
                    modelSafe.isError
                )
            }

            // Give correction, read retry or an alternate route room to work. Bound consecutive
            // failed batches even when the model changes arguments or invents new tools.
            stalledBatches = if (madeProgress) 0 else stalledBatches + 1
            if (stalledBatches >= 3) finalize = true
            history += ChatMessage(
                MessageRole.TOOL,
                results.joinToString("\n") { it.output } +
                    if (!madeProgress) "\nNo verified progress in this batch. Correct the schema or choose a different permitted route. Retry only safe reads, and verify uncertain mutations before any replay. Continue independent steps." else "",
                toolResults = results
            )
        }
        return budgetReached()
    }
}
