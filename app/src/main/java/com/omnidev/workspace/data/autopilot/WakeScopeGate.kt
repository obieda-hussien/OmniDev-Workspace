package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.core.policy.GateRefusal
import com.omnidev.workspace.data.tools.DeleteFileEffect
import com.omnidev.workspace.data.tools.RestrictedEffects
import com.omnidev.workspace.data.tools.ToolExecutionResult

/** Never grants authority from an interactive gate's presentation text. */
internal class WakeScopeGate(
    private val scope: WakeScope,
    private val record: (String) -> Unit,
) : ConfirmationGate, GateRefusal {
    override suspend fun request(kind: ConfirmationKind, preview: String, diffContent: String?): Boolean {
        denied(kind.name, "no supported typed target")
        return false
    }

    fun checkTool(name: String, arguments: Map<String, String>): ToolExecutionResult? =
        if (RestrictedEffects.isReviewedRead(name) || RestrictedEffects.mayResolveDelete(name, arguments)) null
        else denied(name, "not a reviewed read or supported exact effect")

    /** Runs after path resolution, immediately before the backend's single-file delete. */
    fun authorizeDelete(effect: DeleteFileEffect): ToolExecutionResult? {
        if (!scope.allows(effect)) return denied("delete_file ${effect.path}", "the armed task does not name this exact file")
        record("Authorized: delete_file ${effect.path} - the armed task names this exact file")
        return null
    }

    override fun refusal(preview: String): String = refusalFor("this action", "no supported typed target")

    private fun refusalFor(operation: String, reason: String): String =
        "Not permitted in this run: ${oneLine(operation)} is not authorized by the armed task " +
            "(\"${oneLine(scope.task).ifEmpty { "no matching armed task" }}\"): $reason. " +
            "Nothing was dispatched. Report it instead of doing it."

    private fun denied(operation: String, reason: String): ToolExecutionResult {
        val message = refusalFor(operation, reason)
        record("Refused: $message")
        return ToolExecutionResult(message, true, classification = "TASK_SCOPE_DENIED", retryable = false)
    }

    private fun oneLine(value: String): String = value.trim().replace(Regex("\\s+"), " ").take(160)

    companion object {
        internal fun unreadableLine(): String =
            "No exact file deletion is authorized for this wake. To authorize one, arm a task like " +
                "delete /absolute/path.txt. Other tool effects are refused."
    }
}
