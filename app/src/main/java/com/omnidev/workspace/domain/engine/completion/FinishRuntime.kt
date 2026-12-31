package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.domain.engine.CeilingReason
import com.omnidev.workspace.domain.engine.DeviceWorkflow
import com.omnidev.workspace.data.brain.EpisodeOutcome
import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.CompletionResponse
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.domain.engine.IntentClassifier
import com.omnidev.workspace.domain.engine.ConversationLanguage
import com.omnidev.workspace.domain.engine.ModelActionProgressBudget
import com.omnidev.workspace.domain.engine.RuntimeCopy
import com.omnidev.workspace.domain.engine.RuntimeNotice
import com.omnidev.workspace.domain.engine.TerminalOutcome
import com.omnidev.workspace.domain.engine.UnfulfilledPromiseDetector
import com.omnidev.workspace.domain.engine.ContextCompressor
import com.omnidev.workspace.domain.engine.RunEvidenceLedger
import com.omnidev.workspace.domain.engine.SensitiveObservationRedactor
import com.omnidev.workspace.domain.engine.ToolBatchPolicy
import com.omnidev.workspace.domain.planning.*
import com.omnidev.workspace.data.model.CompletionRequest
import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.domain.taskstate.Effect
import com.omnidev.workspace.domain.taskstate.TaskRunRecorder
import com.omnidev.workspace.domain.taskstate.TaskResumeMetadata
import com.omnidev.workspace.domain.taskstate.TaskStateStore

/**
 * Everything the finish protocol needs for one run, behind a handful of calls. AgentPipeline's flow
 * lambda is at the JVM method-size limit ("Method too large" fails the build), so no protocol logic
 * may live inline there: the lambda only calls these methods.
 */
class FinishRuntime private constructor(
    val identity: RunIdentity,
    private val profile: ModelExecutionProfile,
    private val policy: FinalizationPolicy,
    contract: CompletionContract,
    /** Recomputes the contract for a new objective (used only to raise the bar on steering). */
    private val contractFor: (String) -> CompletionContract,
    val ledger: RunEvidenceLedger,
    private val state: RunState,
    private val gate: FinishGate,
    private val ids: ToolCallIdentity,
    /** Persistent task state for this run; null for plain chat or when no store is wired. */
    val recorder: TaskRunRecorder? = null
) {
    /**
     * The run's one requirement authority. Built once in [create] from the turn's request, then only ever
     * raised: a steering turn that adds work raises the bar, and nothing can lower it.
     */
    @Volatile var contract: CompletionContract = contract
        private set

    val enforce: Boolean get() = policy.enforce
    /** Verdict of the current turn; cleared at the start of every turn. */
    private var verdict: GateResult.Publish? = null

    /** Result of a protocol step: the (possibly rewritten) response, or messages to append before another turn. */
    class Step(val response: CompletionResponse, val append: List<ChatMessage> = emptyList(), val rejected: Boolean = false)

    private var planner: TaskPlanningCoordinator? = null
    val sequentialPlanning: Boolean get() = planner?.active == true

    /**
     * The plan's open step, as a stable string, or null when no structured plan is active.
     *
     * It reads the plan rather than asking it to advance: [TaskPlanningCoordinator.pending] only
     * inspects the saved snapshot, so calling this on every turn cannot trigger an approval prompt or
     * a replan as a side effect. A run that has a plan and does not move this value is not progressing,
     * whatever its prose says.
     */
    fun openPlanStep(): String? = planner?.takeIf { it.active }?.pending()
        ?.firstOrNull { it.startsWith("Unverified plan step") }
    /** What the task ledger could not record this run, or null when it recorded everything. */
    fun recordingNote(): String? = recorder?.recordingNote()
    internal var recoveryBudget: ModelActionProgressBudget? = null
    internal data class StepRecovery(
        val guidance: String,
        /** Set when the step cannot be recovered: the run ends on this typed reason. */
        val outcome: TerminalOutcome? = null,
        /**
         * The stalled step as a kind and its knowledge, so an ending can name the part that did not
         * happen in the conversation's own language. Null when this recovery was not about a step.
         */
        val reason: CeilingReason? = null,
    )

    internal fun recoverStalledStep(
        response: CompletionResponse, modelId: String, usedTokens: Int, toolsAvailable: Boolean,
        lastFailure: RuntimeNotice? = null, earlierWorkKept: Boolean = false,
        language: ConversationLanguage = ConversationLanguage.ENGLISH,
    ): StepRecovery? {
        val budget = recoveryBudget ?: return null
        budget.observeModel(response.routedModelId ?: modelId)
        budget.onModelResponse(usedTokens, response.toolCalls, response.content, toolsAvailable)
        if (!toolsAvailable || response.toolCalls.isNotEmpty() ||
            (response.content.isNotBlank() && !UnfulfilledPromiseDetector.isUnfulfilled(response.content))) return null
        // A retryable failure that retrying did not clear is a known end, not a stall: the model was
        // shown the failure and proposed nothing. No strategy is spent re-deciding the same step.
        if ((lastFailure as? RuntimeNotice.ToolFailure)?.transient == true) {
            val sentence = RuntimeCopy.text(RuntimeNotice.Exhausted(lastFailure, earlierWorkKept), language)
            return StepRecovery(sentence, outcome = TerminalOutcome.of(lastFailure, sentence))
        }
        val strategy = budget.nextStrategy() ?: return null
        val step = toolSurfaceFocus()?.query ?: ledger.missingSteps(currentGoal).firstOrNull()
            ?: currentGoal.take(220)
        val guidance = when (strategy) {
            ModelActionProgressBudget.Strategy.FOCUS -> "Use the loaded schema for the next unfinished operation now."
            ModelActionProgressBudget.Strategy.DECOMPOSE ->
                if (planner?.decomposeStalledStep() == true) "Use the revised structured plan when available. If it cannot be revised, perform the smallest independently verifiable operation."
                else "Break only this step down and perform its smallest independently verifiable operation."
            ModelActionProgressBudget.Strategy.ALTERNATIVE ->
                "Choose a different available tool or environment for this step. If none is eligible, report the exact missing input or capability."
            // The user gets one sentence about what could not be reached; the budget's own
            // account of strategies and steps goes to the console log.
            ModelActionProgressBudget.Strategy.EXHAUSTED -> {
                val sentence = RuntimeCopy.text(RuntimeNotice.Exhausted(lastFailure, earlierWorkKept), language)
                return StepRecovery(sentence, outcome = TerminalOutcome.exhausted(lastFailure, sentence))
            }
        }
        // The model gets the precise English guidance. The person gets the part, in their words.
        val part = state.unprovenCriteria().firstOrNull() ?: state.taskCriteria.firstOrNull()
        return StepRecovery(
            "Recovery for unfinished step: $step. $guidance Preserve verified work and do not repeat equivalent calls.",
            reason = CeilingReason.UnfinishedStep(RuntimeNotice.UnfinishedStep(part))
        )
    }

    fun toolSurfaceFocus() = planner?.toolSurfaceFocus()

    /** The reason planning produced no plan this run can use, or null when it has one. */
    fun planningFailure(): String? = planner?.failure()

    /** Which part of planning failed, when it did: MALFORMED_JSON or the validator's own codes. */
    fun planningFailureDetail(): String? = planner?.failureDetail()
    /** Additional resource-specific failures must be considered before any success verdict. */
    fun additionalCompletionProblems(problems: () -> List<String>) {
        gate.additionalProblems = problems
    }

    /** A refused operation that is still unaddressed keeps the run from claiming completion. */
    fun outstandingRefusedOperations(problems: () -> List<String>) {
        gate.refusedOperations = problems
    }

    fun configurePlanning(provider: suspend (CompletionRequest) -> CompletionResponse, prototype: CompletionRequest,
        contextWindow: Int, definitions: List<ToolDefinition>, history: List<ChatMessage>, approval: ConfirmationGate?) {
        val r = recorder ?: return
        val capabilities = definitions.groupBy { IntentClassifier.getToolDomain(it.name) }.entries.sortedBy { it.key.name }.map {
            "${it.key.name}: ${it.value.take(4).joinToString { tool -> tool.name }} (${it.value.size} capabilities)"
        }
        planner = TaskPlanningCoordinator(r.store, r.taskId, ModelStructuredPlanGenerator(prototype, { request ->
            provider(recoveryBudget?.pinRecoveryRequest(request) ?: request)
        }, contextWindow, definitions.mapTo(hashSetOf()) { it.name }),
            capabilities, history.filter { it.role == MessageRole.USER }.takeLast(2).map { PlanningPrivacy.safe(it.content).take(400) },
            identity.acceptance, approval)
        gate.planProblems = { planner?.pending().orEmpty() }
    }

    suspend fun beginTurn(budget: Int? = null): Int {
        verdict = null
        recorder?.synchronize()
        val used = planner?.prepare(budget) ?: 0
        recoveryBudget?.chargePlanning(used)
        recorder?.planningActive = planner?.active == true
        recorder?.beginTurn(planner?.nextStep(), explicit = planner != null)
        recorder?.synchronize()
        planner?.refresh()
        return used
    }
    internal val currentGoal: String get() = state.goal

    fun setGoal(goal: String, steering: List<String> = emptyList()) {
        if (state.goal != goal) {
            if (steering.isNotEmpty()) state.steer(steering)
            if (planner != null) planner?.redirect(goal) else recorder?.replan("steering: the user changed the objective", goal)
            state.goal = goal
            // The bar is read off what the user just asked for, not off the original restated around it:
            // the classifier's question and prohibition checks are anchored to the opening words, so a run
            // that opened as a question would never raise its implementation bar when the correction asks
            // for work. The goal still carries the whole objective for rendering and the planner redirect,
            // and or() means the bar can only rise.
            raiseBar(steering.joinToString("\n").ifBlank { goal })
        }
    }

    /** A steering turn may add work; it may never remove the bar the run already carries. */
    private fun raiseBar(goal: String) {
        val raised = contract.or(contractFor(goal))
        if (raised == contract) return
        contract = raised
        state.raiseBar(raised)
        gate.raiseBar(raised)
    }

    /**
     * Hands the task back before the ending is announced, so a screen that re-reads the task the moment
     * the run stops reads the truth rather than a lease the run no longer holds.
     */
    fun releaseTask() {
        recorder?.releaseTask()
    }

    /** Persists the run's end (verdict or interruption) when its job completes, even on cancellation. */
    fun attach(job: kotlinx.coroutines.Job?) {
        val r = recorder ?: return
        job?.invokeOnCompletion { r.closeAsync() }
    }

    private fun decided(p: GateResult.Publish) { verdict = p; recorder?.finalizeAsync(p) }
    fun report(): CompletionReport? = verdict?.report
    fun reportDetail(blocked: Boolean): String = when {
        blocked -> "Reporting completed work and runtime limitation"
        verdict?.status == FinishStatus.COMPLETED && verdict?.report?.verified == true -> "Publishing verified result"
        verdict != null -> "Reporting ${verdict!!.status.wire}; completion was not verified"
        else -> "Publishing response"
    }
    fun reflectionEnabled(configured: Boolean): Boolean = profile.selfReflection ?: configured
    /** Honest non-success terminal texts must not be rewritten by the critic. */
    fun keepsText(): Boolean = verdict?.let { it.status != FinishStatus.COMPLETED } == true
    /** True when a verdict exists, so the stall detector must not re-judge the accepted text. */
    fun hasVerdict(): Boolean = verdict != null
    private fun hasRuntimeState(iteration: Int): Boolean =
        policy.enforce && (iteration > 1 || DeviceWorkflow.tracked(state.goal) ||
            ledger.size() > 0 || planner?.active == true)

    fun inputReserveTokens(iteration: Int): Int = if (policy.enforce) {
        // The state message is appended after ContextCompressor trims conversation history.
        // Its measured size is the complete reserve: adding RunState.RESERVE_TOKENS here would
        // count the same state-block cost twice and can reject requests that otherwise fit.
        stateMessages(iteration).sumOf(ContextCompressor::estimatedTokens)
    } else 0

    /** finish_task is a control signal: exposed to the model, intercepted before execution. */
    fun exposed(defs: List<ToolDefinition>, reportOnly: Boolean): List<ToolDefinition> =
        if (policy.enforce && !reportOnly && defs.isNotEmpty()) defs + FinishTool.DEFINITION +
            (if (planner?.active == true) TaskPlanningCoordinator.TOOLS else emptyList()) else defs

    /** Tool names the model may call this turn, including the control tool. */
    fun callableNames(defs: List<ToolDefinition>, reportOnly: Boolean): Set<String> =
        exposed(defs, reportOnly).mapTo(mutableSetOf()) { it.name }

    /** Runtime-owned Goal/Plan/Ledger/Next Action, appended fresh to every request and never stored in history. */
    fun stateMessages(iteration: Int): List<ChatMessage> =
        if (hasRuntimeState(iteration))
            listOf(ChatMessage(MessageRole.USER, state.render() + "\n" + planner?.render().orEmpty() +
                "\n" + ledger.missingSteps(state.goal).joinToString("\n"))) else emptyList()

    /** Stabilizes tool-call ids and decides an explicit finish_task call. */
    suspend fun afterModel(response: CompletionResponse): Step {
        planner?.refresh()
        if (response.toolCalls.isEmpty()) return Step(response)
        val stable = response.copy(toolCalls = ids.stabilize(response.toolCalls))
        val orderError = DeviceWorkflow.orderError(
            state.goal, ledger.snapshot(), stable.toolCalls, state.userWords(), ledger.videoLinks()
        )
        if (orderError != null) {
            return Step(stable, listOf(ChatMessage(MessageRole.ASSISTANT, stable.content, toolCalls = stable.toolCalls),
                ChatMessage(MessageRole.TOOL, orderError, toolResults = stable.toolCalls.map {
                    com.omnidev.workspace.data.model.ToolCallResult(it.id, it.name, orderError, true)
                })), rejected = true)
        }
        val control = stable.toolCalls.firstOrNull { it.name == TaskPlanningCoordinator.COMPLETE || it.name == TaskPlanningCoordinator.REPLAN }
        if (control != null) {
            val feedback = if (stable.toolCalls.size != 1) "Planning control must be called alone. Nothing executed."
                else planner?.takeIf { it.active }?.control(control) ?: "No structured plan is active."
            return Step(stable, listOf(ChatMessage(MessageRole.ASSISTANT, stable.content, toolCalls = stable.toolCalls),
                ChatMessage(MessageRole.TOOL, feedback, toolResults = stable.toolCalls.map {
                    com.omnidev.workspace.data.model.ToolCallResult(it.id, it.name, feedback)
                })), rejected = true)
        }
        val finishCall = (if (policy.enforce) stable.toolCalls.firstOrNull { it.name == FinishTool.NAME } else null)
            ?: return Step(stable)
        val step = FinishDispatch.explicit(gate, finishCall, stable)
        val published = step.publish ?: return Step(stable, step.append, rejected = true)
        decided(published)
        return Step(stable.copy(toolCalls = emptyList(), content = published.text))
    }

    /** Plain-text final in a bound run = implicit `completed` claim. */
    fun beforePublish(response: CompletionResponse, blocked: Boolean): Step {
        if (verdict != null || !policy.enforce || blocked) return Step(response)
        val step = FinishDispatch.implicit(gate, response.content)
        val published = step.publish ?: return Step(response, step.append, rejected = true)
        decided(published)
        return Step(response.copy(content = published.text))
    }

    fun episodeOutcome(blocked: Boolean): EpisodeOutcome {
        val status = verdict?.status
        return when {
            blocked -> EpisodeOutcome.BLOCKED
            status == null || status == FinishStatus.COMPLETED -> EpisodeOutcome.SUCCESS
            status == FinishStatus.BLOCKED || status == FinishStatus.AWAITING_APPROVAL -> EpisodeOutcome.BLOCKED
            status == FinishStatus.FAILED -> EpisodeOutcome.FAILURE
            else -> EpisodeOutcome.ABANDONED
        }
    }

    companion object {
        /**
         * Whether this run's plan is deferred to the planner.
         *
         * A list the person wrote is already a plan, so its parts must not buy a planning call on
         * top of the work itself. Every other reason to plan - an ordered workflow in the objective,
         * a long complex objective - still applies.
         */
        internal fun defersPlan(goal: String, identity: RunIdentity): Boolean =
            identity.resume == null &&
                PlanningTrigger.complex(goal, if (identity.acceptanceIsPlan) emptyList() else identity.acceptance)

        fun create(
            runIdentity: RunIdentity?, goal: String, signals: IntentClassifier.TaskSignals, isWorker: Boolean,
            toolsAvailable: Boolean, modelId: String, enableModelProfiles: Boolean,
            store: TaskStateStore? = null, originalRequest: String = goal, workspaceScope: String? = null
        ): FinishRuntime {
            val requestedIdentity = runIdentity ?: RunIdentity()
            val identity = requestedIdentity.copy(
                taskKind = FinalizationPolicy.resolveTaskKind(signals, requestedIdentity.taskKind)
            )
            val profile = ModelExecutionProfile.resolve(modelId, enableModelProfiles)
            // One authority for this run's requirements; every consumer below only reads it.
            val contractFor: (String) -> CompletionContract = { g ->
                CompletionContract.forRun(g, IntentClassifier.analyze(g), isWorker, toolsAvailable, identity)
            }
            val contract = CompletionContract.forRun(goal, signals, isWorker, toolsAvailable, identity)
            val policy = FinalizationPolicy.of(contract)
            val ledger = RunEvidenceLedger(identity.runId, identity.workerId)
            val state = RunState(goal, ledger, identity.acceptance, policy.requireExecution, originalRequest, contract)
            // Only runs bound by the finish protocol become persistent tasks; plain chat never touches the task store.
            val recorder = if (store != null && policy.enforce) {
                identity.resume?.let { ledger.restore(it) }
                TaskRunRecorder(store, identity.runId, identity.sessionId, originalRequest, identity.parentTaskId, identity.workerId, identity.acceptance,
                    resumed = identity.resume != null,
                    effectOf = { if (ToolBatchPolicy.isReadOnly(it)) Effect.READ_ONLY else Effect.SIDE_EFFECT },
                    redact = SensitiveObservationRedactor::redact,
                    constraintsJson = TaskResumeMetadata.encode(identity, policy, workspaceScope),
                    resumeClaimed = identity.resumeClaimed,
                    deferInitialPlan = defersPlan(goal, identity)).also { it.start(goal) }
            } else null
            val runtime = FinishRuntime(identity, profile, policy, contract, contractFor, ledger, state,
                FinishGate(ledger, state, policy, identity, profile.maxFinishRejections, contract), ToolCallIdentity(identity.runId, identity.resume.orEmpty().map { it.callId }), recorder)
            ledger.fin = runtime
            return runtime
        }
    }
}
