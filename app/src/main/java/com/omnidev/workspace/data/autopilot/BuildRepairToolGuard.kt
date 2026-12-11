package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin

/**
 * The repair path never pushes, never merges and never touches the remote: it leaves the fix in the
 * working tree and reports it, and the user decides what lands.
 *
 * This wraps the app's tool manager for one repair run: the git and GitHub tools are not offered,
 * and a terminal command that would push, merge or rewrite the remote is refused with the reason.
 */
internal class BuildRepairToolGuard(private val delegate: ToolManager) : ToolManager {

    companion object {
        val REMOTE_TOOLS = setOf("git_manager", "github_manager", "n8n_automation")
        const val REFUSAL =
            "The repair path never pushes, merges or touches the remote. The fix stays in the working tree for the user to decide on."

        // Options may sit between git and its subcommand ("git -C /p merge"), so they are skipped.
        private val REMOTE_COMMAND =
            Regex("""\bgit\b[^\n;&|]*?\b(push|merge|pull|fetch|remote|rebase|reset\s+--hard|clean\s+-[a-z]*[df])\b""")
        private val REMOTE_CLI = Regex("""\bgh\s+(pr|repo|api|release)\b""")
    }

    override fun getToolDefinitions(): List<ToolDefinition> =
        delegate.getToolDefinitions().filterNot { it.name in REMOTE_TOOLS }

    override suspend fun executeTool(
        name: String,
        arguments: Map<String, String>,
        scopePath: String?,
        origin: ToolOrigin?,
    ): ToolExecutionResult {
        if (name in REMOTE_TOOLS) return ToolExecutionResult(REFUSAL, isError = true)
        val command = arguments["command"] ?: arguments["cmd"] ?: arguments["script"].orEmpty()
        if (command.isNotBlank() && (REMOTE_COMMAND.containsMatchIn(command) || REMOTE_CLI.containsMatchIn(command))) {
            return ToolExecutionResult(REFUSAL, isError = true)
        }
        return delegate.executeTool(name, arguments, scopePath, origin)
    }
}
