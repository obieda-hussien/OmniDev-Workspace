package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolExecutionResult

/**
 * The operations this run was refused before dispatch, kept as work the run still owes.
 *
 * A refusal used to say only "correct the call using its advertised schema". The model read that as the
 * approach being wrong, left the operation, and the run could finish green on something the user never
 * asked for. The goal being present in the run state every turn does not fix that: it was present in the
 * failing run too. What was missing is something that notices the next call is a different operation.
 *
 * Before dispatch the runtime holds both the call and the operation it was for, so the refusal itself can
 * say the operation still stands, and this ledger says it again when the run's next calls do not touch it.
 * A tool that refused on the merits is not recorded: the operation was attempted and the world answered,
 * so the honest message there is about the failure and what remains, not about the call shape.
 */
internal class RefusedOperation {
    private data class Outstanding(val tool: String, val target: String, val code: String, val authorization: Boolean)

    private val outstanding = LinkedHashMap<String, Outstanding>()
    private val reported = mutableSetOf<String>()

    /** Keeps every call the runtime refused before it ran, so the operation can be named again later. */
    fun record(calls: List<ToolCall>, results: List<ToolExecutionResult>) {
        calls.zip(results).forEach { (call, result) ->
            if (!result.isError) return@forEach
            val code = result.classification ?: return@forEach
            if (code !in REFUSED_BEFORE_DISPATCH) return@forEach
            outstanding[call.name] = Outstanding(call.name, target(call), code, code in AUTHORIZATION_REFUSALS)
            reported.remove(call.name)
        }
    }

    /**
     * What the run must hear when its next calls do not touch a refused operation, or null when it does.
     *
     * A call to the same tool is the repair route, so it settles the entry. Each operation is named once:
     * repeating the sentence every turn would bury the tool results it is meant to qualify.
     */
    fun notice(calls: List<ToolCall>): String? {
        val named = calls.map { it.name }.toSet()
        outstanding.keys.retainAll { it !in named }
        reported.retainAll(outstanding.keys)
        val fresh = outstanding.values.filter { it.tool !in reported }
        if (fresh.isEmpty()) return null
        reported += fresh.map { it.tool }
        return fresh.joinToString(" ", prefix = "Refused operation still outstanding: ") { sentence(it) } + " " + FOLLOW_UP
    }

    private fun sentence(entry: Outstanding): String = buildString {
        append(entry.tool).append(" for ").append(entry.target)
            .append(" was refused before it ran (").append(entry.code)
            .append("), so that operation still stands and nothing in this run has done it. ")
        append(
            if (entry.authorization) "It needs the permission it was refused for; a different task does not replace it."
            else "Re-issue it as a corrected " + entry.tool + " call for the same target."
        )
    }

    companion object {
        /** The same statement inside the refusal itself, for a call the runtime held before dispatch. */
        fun stillStands(call: ToolCall): String =
            "The operation this call was for (" + call.name + " for " + target(call) + ") still stands: the repair is a " +
                "corrected " + call.name + " call for the same target, not a different task."

        /** Batch-level refusals name no single call, so they carry the statement without a target. */
        const val STILL_STANDS_WITHOUT_CALL: String =
            "The operation the refused call was for still stands: correct that call rather than switching to a different task."

        private const val FOLLOW_UP: String =
            "If you are reaching the same operation through a different tool, say so and do that; if it cannot be done, " +
                "say it was not done instead of finishing on something else."

        /** Codes that mean the call never ran, so a corrected call for the same operation can still do the work. */
        private val REFUSED_BEFORE_DISPATCH = setOf(
            "TOOL_NOT_EXPOSED", "AMBIGUOUS_TOOL_CONTRACT", "INVALID_TOOL_ARGUMENTS", "INVALID_TOOL_BATCH",
            "BATCH_PREFLIGHT_BLOCKED", "OPERATION_UNRESOLVED", "DUPLICATE_CALL_BLOCKED", "TOOL_DEPENDENCY_MISSING",
            "TOOL_NOT_AVAILABLE", "TOOL_POLICY_DENIED", "PERMISSION_DENIED", "TIER_DENIED",
            "ANDROID_PERMISSION_DENIED", "GITHUB_AUTH_REQUIRED", "GITHUB_PERMISSION_DENIED"
        )

        /** The refusals whose repair is an authorization, not a corrected call shape. */
        private val AUTHORIZATION_REFUSALS = setOf(
            "TOOL_POLICY_DENIED", "PERMISSION_DENIED", "TIER_DENIED", "ANDROID_PERMISSION_DENIED",
            "GITHUB_AUTH_REQUIRED", "GITHUB_PERMISSION_DENIED"
        )

        /** The call's own target, short enough to sit inside a refusal without crowding out the repair. */
        private fun target(call: ToolCall): String {
            val entries = call.arguments.entries.sortedBy { if (it.key == "action" || it.key == "operation") "" else it.key }
            val parts = entries.take(3).map { (key, value) ->
                val flat = value.replace('\n', ' ').replace('\r', ' ')
                key + "=" + if (flat.length > 40) flat.take(40) + "..." else flat
            }
            return if (parts.isEmpty()) "no arguments" else parts.joinToString(", ")
        }
    }
}
