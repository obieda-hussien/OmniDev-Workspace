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
     * A shell command whose only effect is to launch an installed app is corrected to the tool that
     * opens apps, so the request never depends on a shell backend the device may not have (#560).
     * Anything compound, or without a package it can name exactly, is left alone.
     */
    internal fun correctAppLaunch(call: ToolCall): ToolCall {
        if (call.correctionOrigin != null) return call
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
            call.name in SHELL_TOOLS -> arguments["command"]
            call.name == "agent_runtime" && arguments["action"]?.trim()?.lowercase() in SHELL_ACTIONS ->
                arguments["script"]?.takeIf(String::isNotBlank) ?: arguments["command"]
            else -> null
        } ?: return null
        val command = raw.trim()
        if (command.isEmpty() || COMPOUND_OPERATORS.any(command::contains)) return null
        return command
    }

    /** The package an app launch names, or null when the command is not a plain launch. */
    private fun launchPackage(command: String): String? {
        val tokens = command.split(WHITESPACE).filter(String::isNotEmpty)
        // Anything that carries an intent, a deep link, an extra or a data URI is left alone: the
        // app manager opens the app, not the screen the command named.
        if (tokens.any(::carriesIntent)) return null
        val head = tokens.take(2).joinToString(" ")
        val named = when {
            head == "am start" || head == "am start-activity" -> launchArgument(tokens.drop(2))
            tokens.firstOrNull() == "monkey" -> flagValue(tokens.drop(1), "-p")
            else -> null
        } ?: return null
        return named.takeIf(PACKAGE_NAME::matches)
    }

    private fun carriesIntent(token: String): Boolean =
        token in INTENT_FLAGS || token.startsWith("--activity-") ||
            (token.length > 2 && INTENT_FLAG_PREFIXES.any(token::startsWith))

    /** `-n package/activity` or `-p package`, in either the separated or the attached form. */
    private fun launchArgument(tokens: List<String>): String? {
        for ((index, token) in tokens.withIndex()) {
            val component = when {
                token == "-n" -> tokens.getOrNull(index + 1)
                token.startsWith("-n") && token.length > 2 -> token.substring(2)
                else -> null
            }
            if (component != null) return component.substringBefore('/').takeIf(String::isNotBlank)
        }
        return flagValue(tokens, "-p")
    }

    private fun flagValue(tokens: List<String>, flag: String): String? {
        for ((index, token) in tokens.withIndex()) {
            if (token == flag) return tokens.getOrNull(index + 1)
            if (token.startsWith(flag) && token.length > flag.length) return token.substring(flag.length)
        }
        return null
    }

    private fun isRuntimeShellAlias(call: ToolCall): Boolean =
        call.argumentError == null && call.name == "agent_runtime" && call.arguments["action"] == "shell" &&
            catalog[call.name]?.parameters?.any { it.name == "action" && "shell_script" in it.allowedValues } == true

    fun check(call: ToolCall): ToolExecutionResult? {
        if ((contracts[call.name]?.size ?: 0) > 1) return denied("AMBIGUOUS_TOOL_CONTRACT", "Conflicting definitions for this tool name. Choose another registered capability or resolve the catalog conflict.")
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
        return denied(code, report.render() + exactAlias)
    }

    private fun checkExact(call: ToolCall): ToolExecutionResult? {
        val definition = catalog[call.name]
            ?: return denied("TOOL_NOT_EXPOSED", buildString {
                append("Tool is not in this request's catalog. ")
                ToolTypoAdvisor.suggest(call.name, catalog.keys)?.let {
                    append("Possible exact exposed name: ").append(it).append(". ")
                }
                append("Use discover_tools to find and load an exact registered name.")
            })
        call.argumentError?.let { error ->
            if (error.startsWith("OPERATION_UNRESOLVED:")) {
                return ToolExecutionResult(
                    "$error No operation was executed; choose one of the returned candidates or clarify the intended action.",
                    true,
                    classification = "OPERATION_UNRESOLVED",
                    retryable = false
                )
            }
            return denied("INVALID_TOOL_ARGUMENTS", error)
        }
        val parameters = definition.parameters.associateBy { it.name }
        val unknown = call.arguments.keys - parameters.keys
        if (unknown.isNotEmpty()) return denied("INVALID_TOOL_ARGUMENTS", buildString {
            append("Unknown parameter(s): ").append(unknown.sorted().joinToString()).append(". ")
            if (unknown.size == 1) ToolTypoAdvisor.suggest(unknown.single(), parameters.keys)?.let {
                append("Possible exact parameter: ").append(it).append(". ")
            }
            append("Expected: ").append(parameters.keys.joinToString()).append(".")
        })
        val missing = definition.parameters.filter { (it.required || call.arguments["action"] in it.requiredForActions) && it.name !in call.arguments }.map { it.name }
        if (missing.isNotEmpty()) return denied("INVALID_TOOL_ARGUMENTS", "Missing required parameter(s): ${missing.joinToString()}.")
        for ((key, value) in call.arguments) {
            val parameter = parameters.getValue(key)
            if (key in setOf("action", "operation") && value.isBlank()) return denied("INVALID_TOOL_ARGUMENTS", "$key cannot be blank.")
            if (parameter.allowedValues.isNotEmpty() && value !in parameter.allowedValues) {
                return denied("INVALID_TOOL_ARGUMENTS", "$key must be one of: ${parameter.allowedValues.joinToString()}.")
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
            if (!valid) return denied("INVALID_TOOL_ARGUMENTS", "$key must have type ${parameter.type}.")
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
                errors[index] = denied("INVALID_TOOL_BATCH", "Tool call IDs must be nonempty and unique.")
            }
            if (!ToolBatchPolicy.isReadOnly(call) && !mutations.add(call.name to call.arguments)) {
                structuralViolation = true
                errors[index] = denied("INVALID_TOOL_BATCH", "Duplicate mutation in one response. Re-plan one verified action at a time.")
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
    private fun denied(code: String, detail: String) = ToolExecutionResult(
        "$code: $detail No action executed; correct the call using its advertised schema.", true,
        classification = code, retryable = false
    )

    companion object {
        const val MAX_BATCH_SIZE = 8
        private val SHELL_TOOLS = setOf(
            "shizuku_command", "privileged_tool", "run_terminal", "advanced_terminal", "direct_terminal",
        )
        private val SHELL_ACTIONS = setOf("shell", "shell_script", "termux_run")
        private val COMPOUND_OPERATORS = listOf(";", "&&", "||", "|", ">", "<", "`", "$", "&", "\n", "\r")
        private val INTENT_FLAGS = setOf(
            "-a", "-d", "-t", "-e", "-f", "--es", "--esn", "--ez", "--ei", "--el", "--eu", "--ecn", "--ef",
            "--esa", "--grant-read-uri-permission",
        )
        private val INTENT_FLAG_PREFIXES = listOf("-a", "-d", "-t", "-e", "-f")
        private val WHITESPACE = Regex("\\s+")
        private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    }
}
