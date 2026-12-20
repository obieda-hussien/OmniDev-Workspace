package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.AttachmentMediaType
import com.omnidev.workspace.data.model.AttachmentMeta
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
import com.omnidev.workspace.data.tools.ToolOrigin
import com.omnidev.workspace.data.tools.ToolParameter
import com.omnidev.workspace.data.tools.ToolFallbackPlan
import com.omnidev.workspace.registry.ModelRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Native-tool loop for Chat with no application-imposed run budget.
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
        val CHAT_TOOLS = WEB_TOOLS + setOf("compress_context", "eval_expression", "brain_reflexion_search", "brain_episode_search", "brain_recent_episodes", "brain_stats", "get_trust_profile", "list_earned_capabilities", "media_generation", "headless_browser", "read_file", "read_file_lines", "create_file", "patch_file_content", "append_to_file", "delete_file", "remember_fact", "search_knowledge", "update_memory", "delete_memory", "vector_store", "vector_search", "vector_similar", "omni_link", "planner_tool", "list_chat_sessions", "search_messages", "read_chat_session", "read_chat_message")
        const val REQUEST_MODE = "request_execution_mode"

        /** A temporary remote failure is retried this many times before it is reported. */
        private const val TRANSIENT_RETRIES = 2
        private const val TRANSIENT_BACKOFF_MS = 400L

        /** What the model is told when a tool image travels beside its text. */
        private const val TOOL_IMAGE_MARKER = "image attached for model inspection"

        /** What the model is told when it cannot receive the image at all. */
        internal const val TOOL_IMAGE_UNSUPPORTED =
            "Selected model cannot view images. Use a vision model or review samples locally."

        /** Failures that prove the call did not take effect, so repeating it is safe. */
        internal fun isTransient(classification: String?): Boolean {
            if (classification == null) return false
            return classification == ToolExecutionSemantics.TRANSIENT_CLASSIFICATION ||
                classification.uppercase() in setOf("TOOL_TRANSPORT_FAILURE", "NETWORK_ERROR", "TIMEOUT")
        }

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
        // A tool image is only worth carrying when this run's model can see one.
        val visionCapable = runCatching {
            (ModelRegistry.findModelById(base.modelId) ?: ModelRegistry.getModelById(base.modelId)).supportsVision
        }.getOrDefault(false)
        val startedAt = System.currentTimeMillis()
        var roundsObserved = 0
        var calls = 0
        var tokens = 0
        var hadToolError = false
        /** Tool outputs of this run, so the answer sanitizer keeps text that came from evidence. */
        val evidence = mutableListOf<String>()
        /** The plain sentence to use if the run ends with a failed tool and no prose. */
        var lastToolFailure: String? = null

        fun learnedResult(
            content: String,
            outcome: ModeOutcomeLearner.Outcome,
            request: ExecutionModeRequest? = null,
            verified: Boolean = false
        ): Result {
            try {
                ModeOutcomeLearner.recordOutcome(
                    userRequest = userRequest,
                    mode = OmniMode.CHAT,
                    outcome = outcome,
                    iterations = roundsObserved,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    tokens = tokens.takeIf { it > 0 },
                    verified = verified
                )
            } catch (_: Throwable) {
                // Learning is advisory and must never affect the primary response path.
            }
            // Tool envelopes and calls the model wrote as JSON are diagnostics, not an answer.
            val stripped = FinalAnswerSanitizer.stripToolCallObjects(content)
            val visible = if (stripped.trim() == content.trim()) content
                else FinalAnswerSanitizer.clean(content, (evidence + userRequest).asSequence())
            // A run that never performed a successful call cannot report one. Saying so, and
            // offering the mode that can actually act, is the honest answer.
            val acted = calls > 0 && !hadToolError
            var modeRequest = request
            var guarded = visible
            val canEscalate = OmniMode.permitted(OmniMode.AGENT)
            if (!acted && ChatActionClaimGuard.claimsAction(visible)) {
                guarded = ChatActionClaimGuard.honest(canEscalate)
                if (modeRequest == null && canEscalate) {
                    modeRequest = ExecutionModeRequest(
                        mode = OmniMode.AGENT.name,
                        reason = ChatActionClaimGuard.honest(canEscalate = true),
                        originMessageId = originMessageId,
                        sourceMode = OmniMode.CHAT.name,
                        confidence = 0.7f,
                        trigger = AdaptiveModeRouter.Trigger.CHAT_CAPABILITY_GAP.name
                    )
                }
            }
            // An empty answer is never delivered as if it were one.
            val delivered = guarded.ifBlank {
                lastToolFailure
                    ?: "I don't have an answer I can show you from that run. Nothing was opened or changed. Ask me again and I will retry."
            }
            return Result(delivered, modeRequest)
        }

        // Chat has no device tool. A request that needs the phone is a capability gap, so it is
        // handed to Agent mode before a model call instead of becoming a promise in prose.
        if (!mentionFocus.active && ChatDeviceIntent.needsDevice(userRequest)) {
            if (OmniMode.permitted(OmniMode.AGENT)) {
                return Result(
                    ChatDeviceIntent.reason(),
                    ExecutionModeRequest(
                        mode = OmniMode.AGENT.name,
                        reason = ChatDeviceIntent.reason(),
                        originMessageId = originMessageId,
                        sourceMode = OmniMode.CHAT.name,
                        confidence = 0.78f,
                        trigger = AdaptiveModeRouter.Trigger.CHAT_CAPABILITY_GAP.name
                    )
                )
            }
            // No execution mode in this build: say so instead of promising the action in prose.
            return Result(ChatDeviceIntent.unavailable())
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
        /** One substitution per run, so a failing search cannot loop and the console shows one entry. */
        var fallbackUsed = false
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

        while (true) {
            currentCoroutineContext().ensureActive()
            round = (round.toLong() + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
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
                tools = if (!finalize) orderedDefinitions + if (OmniMode.permitted(OmniMode.AGENT)) listOf(MODE_TOOL) else emptyList() else null,
                responsePrefix = answer.toString(),
                systemPrompt = base.systemPrompt.orEmpty() + "\n" + mentionFocus.prompt() + if (!finalize) specialistContext else if (continuingAnswer)
                    "\nContinue the interrupted final answer without tools or repetition." else
                    "\nThe last tool batch made no executable progress. Give the best answer from verified evidence, explain blocked actions, and do not request more tools or claim unfinished work is complete."
            )
            val canUseTools = !finalize && request.tools?.isNotEmpty() == true

            event(AgentEvent.Thinking(round))
            val response = CompletionRetry.run(onRetry = { attempt ->
                event(AgentEvent.PhaseChanged(AgentExecutionPhase.ANALYZE, "Provider temporarily unavailable. Retrying the response ($attempt/2); completed tools will not run again."))
            }) { complete(request.copy(retryManagedByCaller = true)) }
            val usage = TokenAccounting.usage(request, response)
            tokens = (tokens.toLong() + usage.totalTokens).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            event(
                AgentEvent.TokenUsageUpdate(
                    iterationTokens = usage.totalTokens,
                    totalTokens = tokens,
                    budget = null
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
                    outcome = ModeOutcomeLearner.Outcome.SUCCESS,
                    verified = calls > 0 && !hadToolError
                )
            }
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
            val roundImages = mutableListOf<AttachmentMeta>()
            for ((callIndex, call) in response.toolCalls.withIndex()) {
                event(AgentEvent.ToolExecution(call.name, call.arguments, round))
                val validationError = batchErrors[callIndex]
                val fingerprint = fingerprint(call.name, call.arguments)
                val readOnly = call.name !in remoteNames && ToolBatchPolicy.isReadOnly(call)

                /** One execution of [call]. Duplicate and preflight decisions belong to the caller. */
                suspend fun dispatch(): ToolExecutionResult {
                    calls++
                    return try {
                        withTimeoutOrNull(60_000) {
                            if (call.name in remoteNames) {
                                val approved = confirmConnected?.invoke("Connected service action: ${call.name}",
                                    com.omnidev.workspace.ui.chat.ConsoleRedactor.text(call.arguments.toString())) == true
                                if (!approved) ToolExecutionResult("Connected action denied. Do not retry.", true)
                                else {
                                    val output = connected!!.executeMcpTool(call.name, call.arguments)
                                    ToolExecutionResult(output, output.startsWith("Error", true))
                                }
                            } else tools!!.executeTool(call.name, call.arguments, null,
                                ToolOrigin("chat_message", originMessageId))
                        } ?: ToolExecutionResult("Tool timed out after 60 seconds. " + if (readOnly) "A bounded read retry is allowed." else "Mutation outcome may be unknown. Verify before retrying.", true,
                            classification = if (readOnly) "TOOL_TRANSPORT_FAILURE" else "MUTATION_OUTCOME_UNKNOWN", retryable = readOnly)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        ToolExecutionResult(error.message ?: "Tool failed.", true,
                            classification = if (readOnly) "TOOL_TRANSPORT_FAILURE" else "MUTATION_OUTCOME_UNKNOWN", retryable = readOnly)
                    }
                }

                // Only a call that reached the tool can be substituted: a preflight rejection, an
                // unavailable tool or a duplicate block never sent the query anywhere.
                var reachedTool = false
                var rawResult = when {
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
                        reachedTool = true
                        dispatch()
                    }
                }

                var normalized = ToolExecutionSemantics.normalize(call.name, rawResult, retrySafe = readOnly)

                // A temporary remote failure has not done anything, so it is retried here with
                // backoff instead of being handed to the user as a final answer.
                var transientAttempt = 0
                while (normalized.isError && isTransient(normalized.classification) &&
                    transientAttempt < TRANSIENT_RETRIES) {
                    transientAttempt++
                    delay(TRANSIENT_BACKOFF_MS * transientAttempt)
                    rawResult = dispatch()
                    normalized = ToolExecutionSemantics.normalize(call.name, rawResult, retrySafe = readOnly)
                }

                // Still failing: try the second path (a web search for a search that is down) so the
                // request continues with real results instead of ending on one broken service. One
                // substitution per run: the console shows exactly what left the device in its place.
                // Only a failure the app itself calls retryable: a tool that refused the query on its
                // merits never sent it, so nothing may be re-sent on its behalf.
                if (normalized.isError && normalized.retryable && !fallbackUsed && reachedTool) {
                    val plan = ToolFallbackPlan.forFailure(call.name, call.arguments, allowed, remoteNames)
                    if (plan != null) {
                        fallbackUsed = true
                        event(AgentEvent.ToolExecution(plan.name, plan.arguments, round))
                        calls++
                        val fallbackRaw = try {
                            withTimeoutOrNull(60_000) {
                                tools!!.executeTool(plan.name, plan.arguments, null, ToolOrigin("chat_message", originMessageId))
                            } ?: ToolExecutionResult("Fallback timed out.", true, classification = "TIMEOUT", retryable = true)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            ToolExecutionResult(error.message ?: "Fallback failed.", true,
                                classification = "TOOL_TRANSPORT_FAILURE", retryable = true)
                        }
                        val fallback = ToolExecutionSemantics.normalize(plan.name, fallbackRaw, retrySafe = true)
                        event(AgentEvent.ToolResult(plan.name, fallback.output.take(12_000), fallback.isError, round))
                        if (!fallback.isError) {
                            normalized = fallback.copy(
                                output = "Result from ${plan.name}, used because ${call.name} failed:\n" + fallback.output
                            )
                        }
                    }
                }
                if (normalized.isError) {
                    lastToolFailure = ToolFailureNotice.sentence(
                        toolName = call.name,
                        classification = normalized.classification,
                        detail = ToolFailureNotice.detail(normalized.output),
                        action = call.arguments["action"],
                    )
                }
                val modelSafe = normalized.copy(
                    output = SensitiveObservationRedactor.redact(normalized.output)
                )
                if (modelSafe.isError) {
                    hadToolError = true
                    // Only actual read failures can reopen the exact fingerprint; successful
                    // reads and all mutation attempts remain protected against duplicate dispatch.
                    // A transient failure proves nothing ran, so the same call may be repeated even
                    // when the tool is a connected service rather than a local read.
                    if (validationError == null && call.name in allowed &&
                        modelSafe.classification != "DUPLICATE_CALL_BLOCKED" &&
                        ((readOnly && readAttempts[fingerprint] == 1) || isTransient(modelSafe.classification)) &&
                        (modelSafe.retryable || modelSafe.classification in setOf("TOOL_TRANSPORT_FAILURE", "TIMEOUT", "NETWORK_ERROR"))) {
                        seen.remove(fingerprint)
                    }
                } else madeProgress = true
                evidence += modelSafe.output.take(12_000)
                val carried = modelSafe.images.takeIf { visionCapable }.orEmpty()
                roundImages += carried.map { image ->
                    AttachmentMeta(
                        uri = "tool-image:${call.name}",
                        mimeType = image.mimeType,
                        fileName = image.label,
                        sizeBytes = image.base64.length * 3L / 4L,
                        mediaType = AttachmentMediaType.IMAGE,
                        base64Data = image.base64
                    )
                }
                val output = buildString {
                    append(modelSafe.output.take(12_000))
                    if (modelSafe.images.isNotEmpty()) {
                        // The bytes never become text; the model gets the image itself, or the reason it cannot.
                        append('\n')
                        append(if (carried.isEmpty()) TOOL_IMAGE_UNSUPPORTED
                        else "[${carried.size} $TOOL_IMAGE_MARKER]")
                    }
                }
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
                toolResults = results,
                attachments = roundImages
            )
        }

    }
}
