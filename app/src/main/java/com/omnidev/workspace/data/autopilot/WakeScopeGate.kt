package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.core.policy.GateRefusal
import com.omnidev.workspace.data.tools.ToolExecutionResult

/**
 * The approval boundary inside a woken run.
 *
 * Nobody is holding the phone, so a wake cannot ask. The question this gate answers is the owner's
 * own rule: does the task he armed ask for this? If it does, the step runs without a prompt; if it
 * does not, the step is refused and written into the run history so he can read what the run wanted
 * and did not do.
 *
 * The gate never widens the scope it was built with, and it never treats a refusal as a failure of
 * the run: a refused step is reported back to the model as a refusal, and the run carries on with
 * the part of the task that is in scope.
 */
internal class WakeScopeGate(
    private val scope: WakeScope,
    private val record: (String) -> Unit,
) : ConfirmationGate, GateRefusal {

    override suspend fun request(
        kind: ConfirmationKind,
        preview: String,
        diffContent: String?,
    ): Boolean {
        val capability = capabilityFor(kind) ?: run {
            record(refusedLine(preview))
            return false
        }
        return decide(capability, preview)
    }

    /** The single decision point, used by the gate and by the file tools the gate never sees. */
    fun decide(capability: WakeScope.Capability, preview: String): Boolean {
        val why = scope.why(capability)
        return if (why != null) {
            record(tookLine(preview, why))
            true
        } else {
            record(refusedLine(preview))
            false
        }
    }

    /**
     * What the model is told when a step is refused. The generic gate says the owner must approve,
     * which is not true here and invites the model to wait for him: there is no one to ask, and the
     * honest answer is that the task does not cover the step.
     */
    override fun refusal(preview: String): String =
        "Not permitted in this run: " + oneLine(preview) + " is not part of the task you were " +
            "armed with (\"" + oneLine(scope.task) + "\"). Nothing was dispatched. Report it " +
            "instead of doing it."

    /**
     * The tools that never see a gate. Same decision, same record, and a refusal the model can read
     * instead of a step that quietly happened.
     */
    fun checkTool(name: String, arguments: Map<String, String>): ToolExecutionResult? {
        val capability = toolCapabilityFor(name) ?: return null
        val target = arguments["path"] ?: arguments["file_path"] ?: arguments["source"]
            ?: arguments["command"] ?: arguments["script"] ?: ""
        val preview = if (target.isBlank()) name else name + " " + target
        if (decide(capability, preview)) return null
        return ToolExecutionResult(refusal(preview), isError = true,
            classification = "TASK_SCOPE_DENIED", retryable = false)
    }

    internal fun tookLine(preview: String, why: String): String =
        "Took: " + oneLine(preview) + " - required by the task (\"" + why + "\")"

    internal fun refusedLine(preview: String): String =
        "Refused: " + oneLine(preview) + " - the task does not ask for it"

    companion object {
        private const val MAX_PREVIEW_CHARS = 90

        /**
         * What the run history and the owner are told when the armed task maps to no step at all.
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
