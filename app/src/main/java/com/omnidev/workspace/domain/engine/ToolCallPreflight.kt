package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import kotlinx.serialization.json.*

/** Exact contract checks; no fuzzy dispatch, guessed arguments, or silent repairs. */
class ToolCallPreflight(definitions: List<ToolDefinition>) {
    private val contracts = definitions.distinct().groupBy { it.name }
    private val catalog = contracts.mapValues { (_, candidates) -> candidates.first() }
    private val corrections = ToolCorrectionAdvisor(definitions.distinct())

    /** Only the documented legacy field names are rewritten, with no change to script bytes. */
    internal fun correctRuntimeAlias(call: ToolCall): ToolCall {
        if (!isRuntimeShellAlias(call) || call.correctionOrigin != null ||
            call.arguments.keys != setOf("action", "command") || !corrections.hasUniqueContract(call.name)) return call
        val script = call.arguments.getValue("command")
        if (script.isBlank()) return call
        val corrected = call.copy(
            arguments = mapOf("action" to "shell_script", "script" to script),
            correctionOrigin = "action=shell, parameter=command"
        )
        return if (checkExact(corrected) == null) corrected else call
    }

    /**
     * A shell command that is exactly a launcher launch is corrected to the tool that opens apps, so
     * the request never depends on a shell backend the device may not have (#560).
     *
     * The accepted shapes are an allowlist: `am start -p <package>` with an optional launcher
     * category and the harmless `-W`/`-S` flags, or `monkey -p <package> -c LAUNCHER 1`. Anything else
     * is left alone, because a component launch can name a specific screen, and a denylist would
     * silently drop intent the correction cannot reproduce.
     */
    internal fun correctAppLaunch(call: ToolCall, shellExplicitlyRequested: Boolean = false): ToolCall {
        if (shellExplicitlyRequested || call.correctionOrigin != null || call.argumentError != null) return call
        if (call.arguments.keys.any { it !in SHELL_ARGUMENT_KEYS }) return call
        val packageName = launchPackage(shellCommand(call) ?: return call) ?: return call
        if (catalog["app_manager_tool"] == null || !corrections.hasUniqueContract("app_manager_tool")) return call
        val corrected = call.copy(
            name = "app_manager_tool",
            arguments = mapOf("action" to "launch_app", "packageName" to packageName),
            correctionOrigin = "shell app launch, package=$packageName"
        )
        return if (checkExact(corrected) == null) corrected else call
    }

    /** The single command a shell call would run, or null when it is not one simple statement. */
    private fun shellCommand(call: ToolCall): String? {
        val arguments = call.arguments
        val raw = when {
            call.name in SHELL_TOOLS && call.arguments.keys == setOf("command") -> arguments["command"]
            call.name == "agent_runtime" && arguments["action"]?.trim()?.lowercase() in SHELL_ACTIONS &&
                arguments.keys == setOf("action", "script") -> arguments["script"]
            call.name == "agent_runtime" && arguments["action"]?.trim()?.lowercase() in SHELL_ACTIONS &&
                arguments.keys == setOf("action", "command") -> arguments["command"]
            else -> null
        } ?: return null
        val command = raw.trim()
        if (command.isEmpty() || COMPOUND_OPERATORS.any(command::contains)) return null
        return command
    }

    /** The package a bare launcher launch names, or null for anything else. */
    private fun launchPackage(command: String): String? {
        val tokens = command.split(WHITESPACE).filter(String::isNotEmpty)
        val head = tokens.take(2).joinToString(" ")
        val named = when {
            head == "am start" || head == "am start-activity" -> amLaunch(tokens.drop(2))
            tokens.firstOrNull() == "monkey" -> monkeyLaunch(tokens.drop(1))
            else -> null
        } ?: return null
        return named.takeIf(PACKAGE_NAME::matches)
    }

    /** `am start -p <package>` plus an optional launcher category and `-W`/`-S`. Nothing else. */
    private fun amLaunch(tokens: List<String>): String? {
        var packageName: String? = null
        var index = 0
        while (index < tokens.size) {
            when (tokens[index]) {
                "-p" -> packageName = tokens.getOrNull(++index)
                "-c" -> if (tokens.getOrNull(++index) != LAUNCHER_CATEGORY) return null
                "-W", "-S" -> Unit
                else -> return null
            }
            index++
        }
        return packageName
    }

    /** `monkey -p <package> -c android.intent.category.LAUNCHER 1`, the documented launcher idiom. */
    private fun monkeyLaunch(tokens: List<String>): String? {
        var packageName: String? = null
        var launcherCategory = false
        var eventCount: String? = null
        var index = 0
        while (index < tokens.size) {
            val token = tokens[index]
            when {
                token == "-p" -> packageName = tokens.getOrNull(++index)
                token == "-c" -> launcherCategory = tokens.getOrNull(++index) == LAUNCHER_CATEGORY
                token == "-v" -> Unit
                token.startsWith("-") -> return null
                else -> eventCount = token
            }
            index++
        }
        return packageName?.takeIf { launcherCategory && eventCount == "1" }
    }

    private fun isRuntimeShellAlias(call: ToolCall): Boolean =
        call.argumentError == null && call.name == "agent_runtime" && call.arguments["action"] == "shell" &&
            catalog[call.name]?.parameters?.any { it.name == "action" && "shell_script" in it.allowedValues } == true

    fun check(call: ToolCall): ToolExecutionResult? {
        if ((contracts[call.name]?.size ?: 0) > 1) return denied("AMBIGUOUS_TOOL_CONTRACT", "Conflicting definitions for this tool name. Choose another registered capability or resolve the catalog conflict.", call)
        val failure = checkExact(call)
        if (failure == null && corrections.hasUniqueContract(call.name)) return null
        val report = corrections.review(call)
        // Preserve the router's separately owned candidate-loading control, never its raw payload.
        if (call.argumentError?.startsWith("OPERATION_UNRESOLVED:") == true) return failure
        val code = if (report.issues.any { it.kind == ToolContractIssueKind.UNKNOWN_TOOL }) "TOOL_NOT_EXPOSED"
            else failure?.classification ?: "INVALID_TOOL_ARGUMENTS"
        val exactAlias = if (isRuntimeShellAlias(call)) {
            " Exact schema candidate: shell_script with script; provide only one script value."
        } else ""
        return denied(code, report.render() + exactAlias, call)
    }

    private fun checkExact(call: ToolCall): ToolExecutionResult? {
        val definition = catalog[call.name]
            ?: return denied("TOOL_NOT_EXPOSED", buildString {
                append("Tool is not in this request's catalog. ")
                ToolTypoAdvisor.suggest(call.name, catalog.keys)?.let {
                    append("Possible exact exposed name: ").append(it).append(". ")
                }
                append("Use discover_tools to find and load an exact registered name.")
            }, call)
        call.argumentError?.let { error ->
            if (error.startsWith("OPERATION_UNRESOLVED:")) {
                return ToolExecutionResult(
                    "$error No operation was executed; choose one of the returned candidates or clarify the intended action.",
                    true,
                    classification = "OPERATION_UNRESOLVED",
                    retryable = false
                )
            }
            return denied("INVALID_TOOL_ARGUMENTS", error, call)
        }
        val parameters = definition.parameters.associateBy { it.name }
        val unknown = call.arguments.keys - parameters.keys
        if (unknown.isNotEmpty()) return denied("INVALID_TOOL_ARGUMENTS", buildString {
            append("Unknown parameter(s): ").append(unknown.sorted().joinToString()).append(". ")
            if (unknown.size == 1) ToolTypoAdvisor.suggest(unknown.single(), parameters.keys)?.let {
                append("Possible exact parameter: ").append(it).append(". ")
            }
            append("Expected: ").append(parameters.keys.joinToString()).append(".")
        }, call)
        // The action a tool will dispatch is the one it reads: lowercased and trimmed. Both the required-parameter
        // list and the declared-action list are matched against that, so a call written "SEND_EMAIL" needs exactly
        // what "send_email" needs, and a case variant cannot slip past the requirement check.
        val action = (call.arguments["action"] ?: call.arguments["operation"])?.trim()?.lowercase()
        val missing = definition.parameters
            .filter { it.required || action in it.requiredForActions }
            .filter { parameter -> parameter.name !in call.arguments && parameter.satisfiedBy.none { it in call.arguments } }
            .map { it.name }
        if (missing.isNotEmpty()) return denied("INVALID_TOOL_ARGUMENTS", "Missing required parameter(s): ${missing.joinToString()}.", call)
        for ((key, value) in call.arguments) {
            val parameter = parameters.getValue(key)
            if (key in setOf("action", "operation") && value.isBlank()) return denied("INVALID_TOOL_ARGUMENTS", "$key cannot be blank.", call)
            if (parameter.allowedValues.isNotEmpty() && !accepts(parameter, key, value)) {
                return denied("INVALID_TOOL_ARGUMENTS", "$key must be one of: ${parameter.allowedValues.joinToString()}.", call)
            }
            val valid = when (parameter.type.lowercase()) {
                "integer" -> value.toLongOrNull() != null
                "number" -> value.toDoubleOrNull()?.isFinite() == true
                "boolean" -> value == "true" || value == "false"
                "object" -> parse(value) is JsonObject
                "array" -> parse(value) is JsonArray
                "string" -> true // Empty content is legitimate for file creation/clearing.
                else -> false
            }
            if (!valid) return denied("INVALID_TOOL_ARGUMENTS", "$key must have type ${parameter.type}.", call)
        }
        return null
    }

    /** Validate the entire response before any side effect; duplicate writes are not two intents. */
    fun checkBatch(calls: List<ToolCall>): List<ToolExecutionResult?> {
        val errors = calls.map(::check).toMutableList()
        val duplicateIds = calls.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
        var structuralViolation = false
        val mutations = mutableSetOf<Pair<String, Map<String, String>>>()
        calls.forEachIndexed { index, call ->
            if (call.id.isBlank() || call.id in duplicateIds) {
                structuralViolation = true
                errors[index] = denied("INVALID_TOOL_BATCH", "Tool call IDs must be nonempty and unique.", calls[index])
            }
            if (!ToolBatchPolicy.isReadOnly(call) && !mutations.add(call.name to call.arguments)) {
                structuralViolation = true
                errors[index] = denied("INVALID_TOOL_BATCH", "Duplicate mutation in one response. Re-plan one verified action at a time.", calls[index])
            }
        }
        if (calls.size > MAX_BATCH_SIZE) return calls.map { denied("INVALID_TOOL_BATCH", "At most $MAX_BATCH_SIZE calls may be submitted in one response.") }
        if (structuralViolation) return errors.map { it ?: denied("BATCH_PREFLIGHT_BLOCKED", "Another call violated batch integrity. No calls in this batch were executed.") }
        if (errors.any { it != null } && !calls.all(ToolBatchPolicy::isReadOnly)) {
            return errors.map { it ?: denied("BATCH_PREFLIGHT_BLOCKED", "Another call failed preflight. No calls in this batch were executed. Correct the batch before proceeding.") }
        }
        // Preserve an invalid read's own error beside independent, schema-valid reads.
        // Any write, unknown effect, duplicate id or oversized batch remains fail-closed.
        return errors
    }

    private fun parse(raw: String): JsonElement? = try { Json.parseToJsonElement(raw) } catch (_: Exception) { null }
    /**
     * A declared action is matched the way the tools read it: every action-taking tool lowercases and trims the
     * value before dispatch, so "SEND_EMAIL" and " send_email " were accepted calls before the action list was
     * declared, and preflight must not be the thing that starts refusing them. Other enums stay exact.
     */
    private fun accepts(parameter: ToolParameter, key: String, value: String): Boolean =
        value in parameter.allowedValues ||
            (key in setOf("action", "operation") &&
                parameter.allowedValues.any { it.equals(value.trim(), ignoreCase = true) })

    private fun denied(code: String, detail: String, call: ToolCall? = null) = ToolExecutionResult(
        "$code: $detail No action executed. " +
            (call?.let { RefusedOperation.stillStands(it) } ?: RefusedOperation.STILL_STANDS_WITHOUT_CALL),
        true,
        classification = code, retryable = false
    )

    companion object {
        const val MAX_BATCH_SIZE = 8

        /** True for a tool that runs commands on a shell backend. */
        internal fun isShellToolName(name: String): Boolean = name in SHELL_TOOLS
        private val SHELL_TOOLS = setOf(
            "shizuku_command", "privileged_tool", "run_terminal", "advanced_terminal", "direct_terminal",
        )
        private val SHELL_ACTIONS = setOf("shell", "shell_script", "termux_run")
        private val SHELL_ARGUMENT_KEYS = setOf("command", "script", "action")
        private val COMPOUND_OPERATORS = listOf(";", "&&", "||", "|", ">", "<", "`", "$", "&", "\n", "\r")
        private const val LAUNCHER_CATEGORY = "android.intent.category.LAUNCHER"
        private val WHITESPACE = Regex("\\s+")
        private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    }
}
