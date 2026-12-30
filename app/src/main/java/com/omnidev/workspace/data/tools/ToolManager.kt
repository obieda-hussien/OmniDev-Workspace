package com.omnidev.workspace.data.tools

import kotlinx.serialization.Serializable

/**
 * Defines the contract for all tools available to the ReAct agent loop.
 * Each tool performs a discrete operation (e.g., file-system manipulation,
 * device administration, web scraping, or Shizuku shell commands).
 */
interface ToolManager {

    /**
     * Returns the list of all tool definitions available to the agent,
     * formatted for inclusion in the system prompt or JSON schema.
     */
    fun getToolDefinitions(): List<ToolDefinition>

    /**
     * Executes a tool by [name] with the given [arguments].
     *
     * @param name The tool name (e.g., "read_file_lines" or "device_admin").
     * @param arguments Key-value arguments provided by the LLM for the tool.
     * @param scopePath The user's active target context directory. File-based tools
     * must validate paths against this scope. Non-file tools
     * (e.g., system toggles, web search) can safely ignore it.
     * @param origin Optional provenance of the call for tools that persist derived data.
     * @return The [ToolExecutionResult] containing the outcome or error message.
     */
    suspend fun executeTool(
        name: String,
        arguments: Map<String, String>,
        scopePath: String? = null,
        origin: ToolOrigin? = null
    ): ToolExecutionResult
}

/**
 * Metadata describing a tool for the AI model's function-calling schema.
 */
@Serializable
data class ToolDefinition(
    val name: String,
    val description: String,
    val parameters: List<ToolParameter> = emptyList(),
    /**
     * The MCP `annotations.readOnlyHint` for this tool, when the server sent one.
     *
     * False when the server said nothing, which is the safe reading: an unannotated tool is treated
     * as a mutation, so a timeout reports the outcome as unknown and is not retried. Only a server
     * that says a tool reads may have it retried.
     */
    val readOnly: Boolean = false
)

/**
 * A single parameter for a tool definition.
 */
@Serializable
data class ToolParameter(
    val name: String,
    val type: String,
    val description: String,
    val required: Boolean = true,
    /** Explicit schema constraint; descriptions alone are never parsed as authority. */
    val allowedValues: List<String> = emptyList(),
    /** Required only when the tool action matches one of these exact values. */
    val requiredForActions: List<String> = emptyList(),
    /** Names that satisfy this parameter: a tool that reads `message` or its alias `text` says so here,
     *  so requiring the parameter does not refuse a call that supplied the other name. */
    val satisfiedBy: List<String> = emptyList()
)

/**
 * Result of executing a single tool.
 *
 * [isError] remains the backwards-compatible source of truth consumed by the
 * ReAct loop. The additional fields let the runtime distinguish semantic
 * failures from transport failures instead of treating "process exit 0" as
 * proof that the requested operation succeeded.
 */
/** What a tool result says when the run's model cannot receive an image at all. */
const val TOOL_IMAGE_UNSUPPORTED =
    "Selected model cannot view images. Use a vision model or review samples locally."

/**
 * An image a tool captured, carried beside its text instead of inside it.
 *
 * Deliberately not [com.omnidev.workspace.data.model.AttachmentMeta]: a tool image is transient
 * evidence for the current run, never something the user attached, so it must not be persistable
 * or replayable as one.
 */
@Serializable
data class ToolImage(
    val mimeType: String,
    /** Base64 without a data-URI prefix. */
    val base64: String,
    /** Short file-like name shown to the model and in diagnostics. */
    val label: String
)

@Serializable
data class ToolExecutionResult(
    /** Compact observation returned to the model / existing UI. */
    val output: String,
    /** True when the requested operation did not complete successfully. */
    val isError: Boolean = false,
    /** True when [output] was compacted to protect the LLM context window. */
    val truncated: Boolean = false,
    /** Stable machine-readable failure/success class (e.g. PERMISSION_DENIED). */
    val classification: String? = null,
    /** Process exit code when one exists. */
    val exitCode: Int? = null,
    /** Execution domain/backend (termux, shizuku-user-service, rish, root, etc.). */
    val backend: String? = null,
    /** Optional verification evidence, such as a settings read-back value. */
    val verification: String? = null,
    /** Whether retrying the exact same operation may reasonably succeed. */
    val retryable: Boolean = false,
    /** Infrastructure/configuration failure that should trip an agent circuit breaker. */
    val persistentFailure: Boolean = false,
    /**
     * Images this tool captured. They travel to the model as images, not as base64 text, and only
     * while the run's model can see them; [output] then carries a short marker instead of the bytes.
     */
    val images: List<ToolImage> = emptyList(),
    /** Structured verdict of the goal this action declared, when it declared one. */
    val postcondition: PostconditionReport? = null,
    /**
     * Machine-readable facts about what this call did, keyed by [ToolFacts]. Gates read these
     * instead of [output], whose wording is written for the model and may change at any time.
     */
    val facts: Map<String, String> = emptyMap()
) {
    val isSuccess: Boolean get() = !isError
}
