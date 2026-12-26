package com.omnidev.workspace.data.background

import android.content.Context
import com.omnidev.workspace.data.autopilot.AutopilotControl
import com.omnidev.workspace.data.autopilot.AutopilotRunHistory
import com.omnidev.workspace.data.autopilot.EventRunToolPolicy
import com.omnidev.workspace.data.autopilot.WakeMoneyLedger
import com.omnidev.workspace.data.autopilot.WakeScope
import com.omnidev.workspace.data.autopilot.WakeScopeGate
import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.model.ModelRole
import com.omnidev.workspace.domain.engine.AgentEvent
import com.omnidev.workspace.domain.engine.AgentRuntime
import com.omnidev.workspace.domain.engine.ChatPromptAssembly
import com.omnidev.workspace.domain.engine.ChatToolLoop
import com.omnidev.workspace.domain.engine.IntentClassifier
import com.omnidev.workspace.domain.engine.OmniMode
import com.omnidev.workspace.domain.engine.SwarmEvent
import com.omnidev.workspace.registry.ModelRegistry
import com.omnidev.workspace.ui.chat.AgentConsoleEntry
import com.omnidev.workspace.ui.chat.consoleEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Rebuilds an interrupted chat run from Room after process death.
 *
 * Recovery is checkpoint-aware: the existing conversation (including partial assistant rows and
 * persisted console activity) is fed back to the model with an explicit continuation directive.
 * This greatly reduces repeated work/tool calls compared with blindly replaying the original prompt.
 */
class BackgroundChatRecoveryExecutor(private val context: Context) {

    data class Progress(
        val status: String,
        val partialText: String = "",
        val toolsUsed: Int = 0
    )

    data class Outcome(
        val success: Boolean,
        val result: String,
        val error: String? = null,
        val transientFailure: Boolean = false,
        val resultMessageId: String? = null,
        /** Tools the run actually used, so a wake that only read does not announce itself. */
        val toolsUsed: Int = 0
    )

    suspend fun execute(
        run: BackgroundChatRun,
        onProgress: suspend (Progress) -> Unit
    ): Outcome {
        val runtime = AgentRuntime(context.applicationContext, restrictedEffects = run.eventTriggered)
        runtime.fileToolManager.godModeEnabled = !run.eventTriggered && runtime.settingsRepository.observeGodMode().first()
        runtime.toolManager.currentSessionId = run.sessionId

        val (allMessages, _) = runtime.chatRepository.loadMessages(run.sessionId)
        val origin = runtime.chatRepository.getMessageById(run.userMessageId)
            ?: return Outcome(false, "", "Original user message is no longer available.")
        // A wake keeps the mode it was armed in. It used to be forced into Chat, which cut it off
        // from every action tool an in-app run has.
        val mode = resolveMode(EventRunToolPolicy.mode(run.mode), origin.content)
        val recentHistory = allMessages.takeLast(30)
        val scope = resolveScope(runtime, run)
        // A wake keeps its mode, but only reviewed reads and explicitly typed effects can dispatch.
        if (run.eventTriggered) {
            val app = context.applicationContext
            runtime.toolManager.wakeMoneyNote = { name, arguments, result ->
                WakeMoneyLedger.note(app, run.token, name, arguments, result.isError, result.classification)
            }
            // Match the queued owner's task against the current armed task before granting anything.
            val armedTask = AutopilotControl.state(app).value.takeIf { it.enabled }?.armedTaskPrompt
            val wakeScope = WakeScope.forRun(armedTask, origin.content)
            val scopeGate = WakeScopeGate(wakeScope) { line ->
                AutopilotRunHistory.note(app, run.token, line)
            }
            runtime.fileToolManager.restrictedDeleteCheck = scopeGate::authorizeDelete
            runtime.toolManager.confirmationGate = scopeGate
            runtime.toolManager.wakeScopeCheck = { name, arguments -> scopeGate.checkTool(name, arguments) }
            // A task nothing in the scope recognises must never fail in silence: the run writes
            // down that it could not read the task, and the owner is told once, in his own words,
            // so he can re-arm it with wording the scope knows.
            if (wakeScope.isUnreadable) {
                AutopilotRunHistory.note(app, run.token, WakeScopeGate.unreadableLine())
                // Read and separately authorized notification replies need no file grant.
                armedTask?.takeIf { WakeScope.requestsFileDeletion(it) }?.let {
                    AutopilotControl.notifyUnreadableTask(app, it)
                }
            }
        }
        val firstEventAttempt = run.eventTriggered && run.attempts == 1
        val resumePrompt = if (firstEventAttempt) {
            origin.content
        } else {
            buildResumePrompt(origin, recentHistory, run.eventTriggered)
        }

        var assistant = ChatMessage(
            role = MessageRole.ASSISTANT,
            content = if (firstEventAttempt) "Starting background task…" else "Resuming interrupted task in background…",
            replyToMessageId = origin.messageId.takeIf { run.eventTriggered }
        )
        val rowId = runtime.chatRepository.saveMessage(run.sessionId, assistant)
        val entries = mutableListOf<AgentConsoleEntry>()
        var lastPersistMs = 0L
        var partial = ""
        var toolsUsed = 0

        suspend fun persist(status: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            // Keep the entire trace. Throttle large JSON snapshots to avoid
            // repeated heavy DB writes and ANRs during long background runs.
            val persistIntervalMs = when {
                entries.size > 2_000 -> 5_000L
                entries.size > 500 -> 2_000L
                else -> 700L
            }
            if (!force && now - lastPersistMs < persistIntervalMs) return
            lastPersistMs = now
            val display = partial.trim().ifBlank { status }
            runtime.chatRepository.updateRun(
                rowId,
                assistant.copy(content = display.take(100_000)),
                entries
            )
            onProgress(Progress(status = status, partialText = partial.takeLast(1_500), toolsUsed = toolsUsed))
        }

        return try {
            val result = when (mode) {
                OmniMode.CHAT -> executeChat(
                    runtime = runtime,
                    origin = origin,
                    // Chat compacts its working prompt; recovery must not cut saved history.
                    history = if (firstEventAttempt) allMessages.filterNot { it.messageId == origin.messageId } else allMessages,
                    resumePrompt = resumePrompt,
                    eventTriggered = run.eventTriggered,
                    onText = { text -> partial = text; persist("Writing response…") },
                    onEvent = { event ->
                        event.consoleEntry()?.let(entries::add)
                        if (event is AgentEvent.ToolExecution) toolsUsed++
                        persist(agentStatus(event))
                    }
                )

                OmniMode.AGENT -> executeAgent(
                    runtime = runtime,
                    origin = origin,
                    history = recentHistory,
                    resumePrompt = resumePrompt,
                    scope = scope,
                    onEvent = { event ->
                        event.consoleEntry()?.let(entries::add)
                        when (event) {
                            is AgentEvent.StreamChunk -> partial += event.delta
                            is AgentEvent.FinalAnswer -> partial = event.content
                            is AgentEvent.ToolExecution -> toolsUsed++
                            else -> Unit
                        }
                        persist(agentStatus(event))
                    }
                )

                OmniMode.SWARM -> executeSwarm(
                    runtime = runtime,
                    resumePrompt = resumePrompt,
                    scope = scope,
                    onEvent = { event ->
                        when (event) {
                            is SwarmEvent.SteeringApplied -> entries += AgentConsoleEntry.PhaseEntry("Redirect", "User follow-up #${event.revision}")
                            SwarmEvent.PlanningStarted -> entries += AgentConsoleEntry.ThinkingEntry(0)
                            is SwarmEvent.TaskStarted -> entries += AgentConsoleEntry.ToolEntry(
                                toolName = "worker:${event.task.id}",
                                params = event.task.description.take(120),
                                iteration = event.task.priority
                            )
                            is SwarmEvent.WorkerToolUse -> {
                                toolsUsed++
                                entries += AgentConsoleEntry.ToolEntry(
                                    event.toolName,
                                    event.arguments.entries.joinToString(", ") { "${it.key}=${it.value.take(40)}" },
                                    event.task.priority
                                )
                            }
                            is SwarmEvent.WorkerToolResult -> entries += AgentConsoleEntry.ResultEntry(
                                event.toolName,
                                event.output.lineSequence().firstOrNull()?.take(140).orEmpty(),
                                event.isError,
                                event.output
                            )
                            is SwarmEvent.WorkerThinking -> entries += AgentConsoleEntry.ThinkingEntry(event.iteration)
                            is SwarmEvent.WorkerThinkingBlock -> entries += AgentConsoleEntry.DeepThinkingEntry(event.content.take(280))
                            is SwarmEvent.WorkerTokenUsage -> entries += AgentConsoleEntry.TokenEntry(event.totalTokens, event.budget)
                            is SwarmEvent.WorkerPhaseChanged -> entries += AgentConsoleEntry.PhaseEntry(event.phase, event.detail)
                            // A worker's model call adds nothing to the background console; the token
                            // entry above already reports what it cost.
                            is SwarmEvent.WorkerModelCall -> Unit
                            is SwarmEvent.WorkerStreamChunk -> partial += event.delta
                            is SwarmEvent.Completed -> partial = event.summary
                            is SwarmEvent.Error -> entries += AgentConsoleEntry.ErrorEntry(event.message)
                            is SwarmEvent.TaskFailed -> entries += AgentConsoleEntry.ResultEntry(
                                "worker:${event.task.id}", event.error.take(160), true, event.error
                            )
                            is SwarmEvent.TaskCompleted -> Unit
                            is SwarmEvent.TaskSkipped -> entries += AgentConsoleEntry.ResultEntry(
                                "worker:${event.task.id}", "Skipped: ${event.reason}", true
                            )
                            SwarmEvent.SynthesisStarted -> entries += AgentConsoleEntry.ThinkingEntry(99)
                            is SwarmEvent.PlanCompleted -> Unit
                        }
                        persist(swarmStatus(event))
                    }
                )

                OmniMode.AUTO -> error("AUTO is resolved before execution")
            }

            assistant = assistant.copy(content = result.content, executionRequest = result.executionRequest)
            val finalEntries = entries + AgentConsoleEntry.ReplyEntry()
            runtime.chatRepository.updateRun(rowId, assistant, finalEntries)
            runtime.chatRepository.updateSessionRunStatus(run.sessionId, "Completed")
            runtime.chatRepository.touchSession(run.sessionId, sessionTitle(allMessages, origin))
            onProgress(Progress("Completed", result.content.takeLast(1_500), toolsUsed))
            Outcome(
                success = true,
                result = result.content,
                resultMessageId = assistant.messageId.takeIf { run.eventTriggered },
                toolsUsed = toolsUsed
            )
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                runtime.chatRepository.updateRun(
                    rowId,
                    assistant.copy(content = partial.ifBlank { "Background run interrupted; recovery checkpoint saved." }),
                    entries.takeLast(500)
                )
            }
            throw cancelled
        } catch (failure: Exception) {
            val message = failure.message ?: "Background execution failed"
            entries += AgentConsoleEntry.ErrorEntry(message)
            runtime.chatRepository.updateRun(
                rowId,
                assistant.copy(content = partial.ifBlank { "Background execution paused: $message" }),
                entries.takeLast(500)
            )
            runtime.chatRepository.updateSessionRunStatus(run.sessionId, "Interrupted")
            Outcome(
                success = false,
                result = partial,
                error = message,
                transientFailure = isTransient(failure, message),
                toolsUsed = toolsUsed
            )
        }
    }

    private data class ExecutionResult(
        val content: String,
        val executionRequest: com.omnidev.workspace.data.model.ExecutionModeRequest? = null
    )

    private suspend fun executeChat(
        runtime: AgentRuntime,
        origin: ChatMessage,
        history: List<ChatMessage>,
        resumePrompt: String,
        eventTriggered: Boolean,
        onText: suspend (String) -> Unit,
        onEvent: suspend (AgentEvent) -> Unit
    ): ExecutionResult {
        val modelId = runtime.settingsRepository.observeModelIdForRole(ModelRole.CHAT).first()
        val model = ModelRegistry.findModelById(modelId) ?: ModelRegistry.getModelById(modelId)
        val settings = runtime.settingsRepository.observeChatSettings().first()
        var streamed = ""
        val manager = com.omnidev.workspace.data.tools.MemoryManager(
            com.omnidev.workspace.data.db.OmniDevDatabase.getInstance(context).knowledgeDao()
        )
        val memoryContext = runCatching { manager.buildKnowledgeContext(includeSkills = false) }.getOrNull()?.take(4_000)
        val historyContext = runCatching { manager.buildHistoryContext(resumePrompt, null) }.getOrNull()?.take(2_400)
        val request = CompletionRequest(
            modelId = modelId,
            messages = history + ChatMessage(MessageRole.USER, resumePrompt),
            systemPrompt = ChatPromptAssembly.assemble(
                if (eventTriggered) {
                    "You are Omni. Run the standing task with the tools available to you and put your reply in this conversation.\n"
                } else {
                    "You are Omni. Continue the interrupted in-app conversation from its durable checkpoint. " +
                        "Use chat web tools when useful. Never repeat an already-finished external action merely because the process restarted.\n"
                },
                listOf(
                    runtime.settingsRepository.observeUserPromptContext().first(),
                    memoryContext,
                    historyContext
                )
            ),
            maxTokens = model.maxOutputTokens,
            enableThinking = runtime.settingsRepository.observeDeepThinking().first() && model.supportsThinking,
            apiKey = runtime.apiKeyRepository.getApiKey(model.provider)
        )
        val result = ChatToolLoop(runtime.toolManager).run(
            base = request,
            disabled = if (eventTriggered) {
                EventRunToolPolicy.disabledForEventRun(settings.disabledToolNames(), ChatToolLoop.CHAT_TOOLS)
            } else {
                settings.disabledToolNames()
            },
            toolAccessMode = settings.toolAccessMode.name,
            originMessageId = origin.messageId,
            complete = { next ->
                streamed = next.responsePrefix
                if (streamed.isNotEmpty()) onText(streamed)
                runtime.completionService.stream(next) { delta ->
                    streamed += delta
                    onText(streamed)
                }
            },
            event = onEvent
        )
        return ExecutionResult(result.content.ifBlank { streamed }, result.request)
    }

    private suspend fun executeAgent(
        runtime: AgentRuntime,
        origin: ChatMessage,
        history: List<ChatMessage>,
        resumePrompt: String,
        scope: String,
        onEvent: suspend (AgentEvent) -> Unit
    ): ExecutionResult {
        val modelId = runtime.settingsRepository.observeModelIdForRole(ModelRole.AGENT).first()
        val settings = runtime.settingsRepository.observeChatSettings().first()
        var final = ""
        var error: String? = null
        runtime.agentPipeline.execute(
            userMessage = resumePrompt,
            conversationHistory = history,
            modelId = modelId,
            scopePath = scope,
            enableDeepThinking = runtime.settingsRepository.observeDeepThinking().first(),
            userAttachments = origin.attachments,
            userContext = runtime.settingsRepository.observeUserPromptContext().first(),
            disabledToolNames = settings.disabledToolNames(),
            toolAccessMode = settings.toolAccessMode.name
        ).collect { event ->
            when (event) {
                is AgentEvent.FinalAnswer -> final = event.content
                is AgentEvent.Error -> error = event.message
                else -> Unit
            }
            onEvent(event)
        }
        error?.let { throw IllegalStateException(it) }
        if (final.isBlank()) throw IllegalStateException("Agent ended without a final response.")
        return ExecutionResult(final)
    }

    /** A lost coordinator cannot reconstruct exact attempt ownership from a prose checkpoint. */
    @Suppress("UNUSED_PARAMETER")
    private suspend fun executeSwarm(
        runtime: AgentRuntime,
        resumePrompt: String,
        scope: String,
        onEvent: suspend (SwarmEvent) -> Unit
    ): ExecutionResult = throw IllegalStateException(
        "Team execution was interrupted. Review the saved worker observations before starting a new Team run; unfinished attempts are not automatically replayed.")

    private suspend fun resolveScope(runtime: AgentRuntime, run: BackgroundChatRun): String {
        if (run.scopePath.isNotBlank()) return run.scopePath
        if (runtime.settingsRepository.observeGodMode().first()) return "/"
        return runtime.settingsRepository.observeTargetContext().first().orEmpty()
    }

    private fun resolveMode(raw: String, prompt: String): OmniMode {
        val parsed = runCatching { OmniMode.valueOf(raw) }.getOrDefault(OmniMode.AGENT)
        return if (parsed == OmniMode.AUTO) IntentClassifier.classify(prompt) else parsed
    }

    private fun buildResumePrompt(
        origin: ChatMessage,
        history: List<ChatMessage>,
        eventTriggered: Boolean
    ): String = buildString {
        appendLine("Resume this interrupted task from the durable checkpoint after an Android process restart.")
        appendLine("Do not redo completed tool calls or external side effects already evidenced in conversation history.")
        appendLine("Verify existing state first, then continue only unfinished work.")
        appendLine()
        appendLine("Original user request:")
        appendLine(origin.content)
        val partial = history.asReversed().firstOrNull {
            it.role == MessageRole.ASSISTANT && it.timestamp >= origin.timestamp && it.content.isNotBlank() &&
                (!eventTriggered || it.replyToMessageId == origin.messageId)
        }?.content
        if (!partial.isNullOrBlank()) {
            appendLine()
            appendLine("Latest persisted assistant checkpoint:")
            appendLine(partial.takeLast(4_000))
        }
    }

    private fun agentStatus(event: AgentEvent): String = when (event) {
        is AgentEvent.SteeringApplied -> "Applied user follow-up #${event.revision}"
        is AgentEvent.Started -> "Agent started…"
        is AgentEvent.Thinking -> "Thinking • iteration ${event.iteration}"
        is AgentEvent.ThinkingBlock -> "Deep thinking…"
        is AgentEvent.ToolExecution -> "Using ${event.toolName}…"
        is AgentEvent.ToolResult -> if (event.isError) "${event.toolName} returned an error" else "${event.toolName} completed"
        // The token-usage update right after carries the cumulative figure; showing a per-call number
        // here would flash a value that changes under it on a line he watches.
        is AgentEvent.ModelCall -> "Thinking…"
        is AgentEvent.TokenUsageUpdate -> "Thinking • ${event.totalTokens} tokens"
        is AgentEvent.StreamChunk -> "Writing response…"
        is AgentEvent.FinalAnswer -> "Finalizing…"
        is AgentEvent.Error -> "Error • ${event.message.take(100)}"
        is AgentEvent.CeilingReached -> "Stopped at the call ceiling • ${event.used} requests"
        is AgentEvent.Reflecting -> "Reviewing the answer…"
        is AgentEvent.ContextCompaction -> "Compressing context…"
        is AgentEvent.PhaseChanged -> event.detail?.let { "${event.phase.name} • ${it.take(90)}" } ?: event.phase.name
    }

    private fun swarmStatus(event: SwarmEvent): String = when (event) {
        is SwarmEvent.SteeringApplied -> "Team applying user follow-up #${event.revision}"
        SwarmEvent.PlanningStarted -> "Swarm is planning…"
        is SwarmEvent.PlanCompleted -> "Plan ready • ${event.tasks.size} sub-tasks"
        is SwarmEvent.TaskStarted -> "Worker ${event.task.id} started…"
        is SwarmEvent.WorkerModelCall -> "Worker ${event.task.id} is thinking…"
        is SwarmEvent.TaskCompleted -> "Worker ${event.task.id} completed"
        is SwarmEvent.TaskFailed -> "Worker ${event.task.id} failed"
        is SwarmEvent.TaskSkipped -> "Worker ${event.task.id} skipped"
        is SwarmEvent.WorkerToolUse -> "${event.task.id} • ${event.toolName}…"
        is SwarmEvent.WorkerToolResult -> "${event.task.id} • ${event.toolName} completed"
        is SwarmEvent.WorkerThinking -> "${event.task.id} • thinking ${event.iteration}"
        is SwarmEvent.WorkerThinkingBlock -> "${event.task.id} • deep thinking…"
        is SwarmEvent.WorkerTokenUsage -> "${event.task.id} • ${event.totalTokens} tokens"
        is SwarmEvent.WorkerPhaseChanged -> "${event.task.id} • ${event.phase}"
        SwarmEvent.SynthesisStarted -> "Synthesizing worker results…"
        is SwarmEvent.WorkerStreamChunk -> "Worker is writing…"
        is SwarmEvent.Completed -> "Finalizing swarm response…"
        is SwarmEvent.Error -> "Swarm error • ${event.message.take(100)}"
    }

    private fun sessionTitle(history: List<ChatMessage>, origin: ChatMessage): String =
        history.firstOrNull { it.role == MessageRole.USER }?.content?.take(50)
            ?.ifBlank { origin.content.take(50) }
            ?: origin.content.take(50).ifBlank { "Conversation" }

    private fun isTransient(error: Throwable, message: String): Boolean {
        if (error is IOException) return true
        val lower = message.lowercase()
        return listOf(
            "timeout", "timed out", "network", "connection", "socket", "dns", "unavailable",
            "temporarily", "429", "502", "503", "504", "rate limit"
        ).any(lower::contains)
    }
}
