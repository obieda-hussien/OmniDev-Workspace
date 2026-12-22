package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.core.policy.GateRefusal
import com.omnidev.workspace.data.tools.ToolExecutionResult

/**
 * The approval boundary inside a woken run.
 *
 * Nobody is holding the phone, so a wake cannot ask. The question this gate answers is the owner's
 * own rule: does the task he armed require this, on this target? A step the task names, on a target
 * the task names, runs without a prompt. Anything else is refused and written into the run history
 * so he can read what the run wanted to do and did not do.
 *
 * The gate never widens the scope it was built with, and a refusal is not a failure of the run: it
 * is reported back to the model as a refusal, and the run carries on with the part of the task that
 * is in scope.
 */
internal class WakeScopeGate(
    private val scope: WakeScope,
    private val record: (String) -> Unit,
) : ConfirmationGate, GateRefusal {

    /** Why the last refusal happened, so the model is told the truth rather than a generic line. */
    private var lastReason: String? = null

    override suspend fun request(
        kind: ConfirmationKind,
        preview: String,
        diffContent: String?,
    ): Boolean {
        val capability = capabilityFor(kind)
            ?: return decide(null, preview, destructive = true, reason = "the task does not ask for it")
        // Only a command can be harmless; every other kind of step here changes something.
        val destructive = kind != ConfirmationKind.SHIZUKU_COMMAND || isDestructiveCommand(preview)
        return decide(capability, preview, destructive)
    }

    /** The single decision point, used by the gate and by the file and terminal tools. */
    fun decide(
        capability: WakeScope.Capability?,
        step: String,
        destructive: Boolean,
        reason: String? = null,
    ): Boolean {
        val decision = if (capability == null) {
            WakeScope.Decision.Refused(reason ?: "the task does not ask for it")
        } else {
            scope.decide(capability, step, destructive)
        }
        return when (decision) {
            is WakeScope.Decision.Allowed -> {
                record(tookLine(step, decision.target))
                true
            }
            is WakeScope.Decision.Refused -> {
                lastReason = decision.reason
                record(refusedLine(step, decision.reason))
                false
            }
        }
    }

    /**
     * The tools that never see a gate. Same decision, same record, and a refusal the model can read
     * instead of a step that quietly happened.
     */
    fun checkTool(name: String, arguments: Map<String, String>): ToolExecutionResult? {
        val capability = toolCapabilityFor(name) ?: return null
        val target = arguments["path"] ?: arguments["file_path"] ?: arguments["source"]
            ?: arguments["command"] ?: arguments["script"] ?: ""
        val preview = if (target.isBlank()) name else name + " " + target
        val destructive = capability != WakeScope.Capability.SHELL || isDestructiveTool(name, target)
        if (decide(capability, preview, destructive)) return null
        return ToolExecutionResult(refusal(preview), isError = true,
            classification = "TASK_SCOPE_DENIED", retryable = false)
    }

    /**
     * What the model is told when a step is refused. The generic gate says the owner must approve,
     * which is not true here and invites the model to wait for him: there is no one to ask, and the
     * honest answer is that the task does not cover the step.
     */
    override fun refusal(preview: String): String =
        "Not permitted in this run: " + oneLine(preview) + " is not required by the task you were " +
            "armed with (\"" + oneLine(scope.task) + "\")" +
            (lastReason?.let { " - " + it } ?: "") +
            ". Nothing was dispatched. Report it instead of doing it."

    internal fun tookLine(step: String, target: WakeScope.Target?): String =
        "Took: " + oneLine(step) +
            (target?.let { " - the task requires it (\"" + oneLine(it.text) + "\")" }
                ?: " - the task requires it")

    internal fun refusedLine(step: String, reason: String): String =
        "Refused: " + oneLine(step) + " - " + reason

    companion object {
        private const val MAX_PREVIEW_CHARS = 90

        /**
         * What the run history and the owner are told when the armed task names no step at all.
         *
         * Silence here is the failure he would hate most: the run does nothing, and from his side
         * the feature looks broken rather than careful. So the line says what could not be read and
         * what was therefore not done, and he is notified once with the same words.
         */
        internal fun unreadableLine(task: String): String =
            "Could not read the armed task: \"" + oneLine(task) + "\" - no step in it matched, " +
                "so every change, command, message and payment was refused. Re-arm it with words " +
                "it knows: delete, edit, run, send, pay."

        /** A tool preview spans several lines; the history holds one, so collapse and cut it. */
        internal fun oneLine(preview: String): String {
            val flat = preview.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" ")
                .replace(Regex("\\s+"), " ")
            return if (flat.length <= MAX_PREVIEW_CHARS) flat else flat.take(MAX_PREVIEW_CHARS - 1) + "…"
        }
    }
}
