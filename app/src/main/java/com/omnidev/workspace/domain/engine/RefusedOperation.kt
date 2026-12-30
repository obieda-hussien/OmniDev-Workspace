package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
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
 *
 * Nothing the refused call supplied is repeated in what the run reads: not a value and not a key. Either can
 * carry a credential or an instruction, which is the rule the correction feedback already follows.
 */
internal class RefusedOperation {
    /**
     * One refused operation: what it was for, and the arguments that make it *this* operation rather than
     * another one on the same tool. A refused send to Sam and a later send to Pat are two operations, so
     * the tool name alone cannot settle the first one.
     */
    private data class Outstanding(
        val tool: String,
        val identity: Map<String, String>,
        val code: String,
        val authorization: Boolean,
    )

    private val outstanding = mutableListOf<Outstanding>()
    private val reported = mutableSetOf<String>()

    /**
     * Keeps every call the runtime refused before it ran, so the operation can be named again later.
     *
     * [definitions] identify the operation: the tool's required parameters that the refused call set are
     * its target. Without a contract for the tool, the whole call is the identity, which is the narrower
     * reading - an operation is not settled by a call that disagrees with it.
     */
    fun record(
        calls: List<ToolCall>,
        results: List<ToolExecutionResult>,
        definitions: List<ToolDefinition> = emptyList(),
    ) {
        val required = definitions.groupBy { it.name }
            .mapValues { (_, contracts) -> contracts.first().parameters.filter { it.required }.map { it.name }.toSet() }
        calls.zip(results).forEach { (call, result) ->
            if (!result.isError) return@forEach
            val code = result.classification ?: return@forEach
            if (code !in REFUSED_BEFORE_DISPATCH) return@forEach
            val contract = required[call.name]?.takeIf { it.isNotEmpty() }
            val names = contract?.filter { name -> name in call.arguments } ?: call.arguments.keys
            // A parameter the refusal complained about is the one the repair is meant to change, so it
            // cannot also be part of what makes this the same operation.
            val repaired = implicated(result.output, names.toSet() + contract.orEmpty())
            val identity = call.arguments.filterKeys { it in names && it !in repaired }
            val entry = Outstanding(call.name, identity, code, code in AUTHORIZATION_REFUSALS)
            val existing = outstanding.indexOfFirst { it.tool == entry.tool && it.identity == entry.identity }
            if (existing >= 0) outstanding[existing] = entry else outstanding += entry
            reported.remove(key(entry))
        }
    }

    /**
     * What the run must hear when its next calls do not address a refused operation, or null when they do.
     *
     * A call that keeps the operation's own target is the repair route, so it settles that operation and
     * only that one. Each operation is named once: repeating the sentence every turn would bury the tool
     * results it is meant to qualify.
     */
    fun notice(calls: List<ToolCall>): String? {
        outstanding.removeAll { entry ->
            calls.any { call ->
                call.name == entry.tool && entry.identity.all { (name, value) -> call.arguments[name] == value }
            }
        }
        reported.retainAll(outstanding.map(::key).toSet())
        val fresh = outstanding.filter { key(it) !in reported }
        if (fresh.isEmpty()) return null
        reported += fresh.map(::key)
        return fresh.joinToString(" ", prefix = "Refused operation still outstanding: ") { sentence(it) }
    }

    /**
     * The refused operations nothing has addressed yet, as the finish gate says them.
     *
     * Guidance is not enforcement: a run can hear the notice and still finish on something else. The gate
     * asks this before it accepts a completed claim, so the operation it was refused cannot end green.
     */
    fun problems(): List<String> = outstanding.map { entry ->
        entry.tool + " was refused before it ran (" + entry.code + ") and nothing in this run has done it" +
            if (entry.authorization) "; it needs the permission it was refused for" else ""
    }

    /**
     * The parameters a refusal named as the thing to fix, read from the runtime's own refusal text
     * ("Missing required parameter(s): x", "Unknown parameter(s): x", "x must be ...", "x cannot be blank",
     * or the correction advisor's "field=x").
     *
     * Reading the text is deliberate, and it is the one dependency in this class worth knowing about: the
     * identity can only exclude the parameter at fault if the refusal says which one it is. That holds while
     * the wording is the runtime's own and structured - `ToolCallPreflight` and `ToolCorrectionAdvisor` both
     * build it. If a refusal ever carries prose composed by a tool or a model, the identity would inherit that
     * prose's ambiguity, and the right fix then is to pass the parameter names beside the text instead of
     * reading them out of it.
     */
    private fun implicated(output: String, names: Set<String>): Set<String> {
        val listed = output.substringAfter("parameter(s): ", "")
            .substringBefore('.')
            .split(',', ' ')
            .map { it.trim().trimEnd('.') }
            .filter { it.isNotEmpty() }
            .toSet()
        return names.filterTo(mutableSetOf()) { name ->
            name in listed || output.contains("$name must ") || output.contains("$name cannot be ") ||
                Regex("field=" + Regex.escape(name) + "(\\s|;|$)").containsMatchIn(output)
        }
    }

    /** A correction replaces the objective, so what the old objective was refused for is no longer owed. */
    fun clear() {
        outstanding.clear()
        reported.clear()
    }

    private fun key(entry: Outstanding): String = entry.tool + entry.identity.toSortedMap()

    private fun sentence(entry: Outstanding): String = buildString {
        append(entry.tool)
            .append(" was refused before it ran (").append(entry.code)
            .append("), so that operation still stands and nothing in this run has done it. ")
        append(
            if (entry.authorization) {
                "It needs the permission it was refused for; do not bypass it with another tool, another account " +
                    "or a shell, and say it was not done if it cannot be done with what is allowed."
            } else {
                "Re-issue it as a corrected " + entry.tool + " call for the same target, or say it was not done " +
                    "instead of finishing on something else."
            }
        )
    }

    companion object {
        /** The same statement inside the refusal itself, for a call the runtime held before dispatch. */
        fun stillStands(call: ToolCall): String =
            "The operation this call was for (" + call.name + ") still stands: the repair is a corrected " +
                call.name + " call for the same target, not a different task."

        /** Batch-level refusals name no single call, so they carry the statement without a target. */
        const val STILL_STANDS_WITHOUT_CALL: String =
            "The operation the refused call was for still stands: correct that call rather than switching to a different task."

        /**
         * The codes the runtime itself produces before dispatch, so the call never ran.
         *
         * Deliberately not the codes a tool returns after it ran - TOOL_NOT_AVAILABLE, TOOL_DEPENDENCY_MISSING,
         * TIER_DENIED, PERMISSION_DENIED, ANDROID_PERMISSION_DENIED, GITHUB_AUTH_REQUIRED and
         * GITHUB_PERMISSION_DENIED. The operation was attempted there and the world answered, which is the line
         * the audit drew between a refusal and a failure.
         */
        private val REFUSED_BEFORE_DISPATCH = setOf(
            "TOOL_NOT_EXPOSED", "AMBIGUOUS_TOOL_CONTRACT", "INVALID_TOOL_ARGUMENTS", "INVALID_TOOL_BATCH",
            "BATCH_PREFLIGHT_BLOCKED", "OPERATION_UNRESOLVED", "DUPLICATE_CALL_BLOCKED", "TOOL_POLICY_DENIED"
        )

        /** The refusals whose repair is an authorization, not a corrected call shape. */
        private val AUTHORIZATION_REFUSALS = setOf("TOOL_POLICY_DENIED")

    }
}
