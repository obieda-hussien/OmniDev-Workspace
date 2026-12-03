package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ExecutionDomainGuard

/** Local conservative policy deciding whether one model-emitted tool batch may run concurrently. */
object ToolBatchPolicy {

    fun canRunBatchInParallel(calls: List<ToolCall>): Boolean {
        if (calls.size <= 1) return false
        return calls.all(::isReadOnly)
    }

    internal fun isReadOnly(call: ToolCall): Boolean {
        val name = call.name.lowercase()
        if (name.startsWith("mcp_")) return false

        when (name) {
            "read_notifications" -> return call.arguments["operation"]?.trim()?.lowercase()
                .orEmpty().ifBlank { "read" } in setOf("read", "summary", "status")

            "planner_tool" -> return call.arguments["action"]?.trim()?.lowercase() == "next_alarm"

            "semantic_ui" -> {
                val action = call.arguments["action"]?.lowercase().orEmpty()
                return action in setOf("routine_wait", "dump_tree", "get_node", "find_node", "list_nodes",
                    "get_summary", "find_element", "get_text", "describe", "verify", "wait_for", "macro_list")
            }

            "sms_reader_tool", "call_log_tool" -> return true

            "system_settings_tool" ->
                return call.arguments["action"]?.lowercase() == "get"

            "execution_diagnostics" -> {
                return when (call.arguments["action"]?.lowercase()) {
                    "full_check" -> true
                    "test_command" -> call.arguments["command"]
                        ?.let(ExecutionDomainGuard::isReadOnlyPrivilegedCommand) == true
                    else -> false
                }
            }

            "run_terminal", "shizuku_command", "privileged_tool" -> {
                val command = call.arguments["command"]
                if (!command.isNullOrBlank()) {
                    return ExecutionDomainGuard.isReadOnlyPrivilegedCommand(command)
                }
            }

            "google_calendar" -> return call.arguments["action"] == "list_upcoming"

            "google_tasks" -> return call.arguments["action"] in setOf("list_lists", "list_tasks")

            "google_contacts" -> return call.arguments["action"] == "search_contacts"

            "google_editors" -> return call.arguments["action"] in setOf("list_accounts", "read_document", "read_cells", "read_slides")

            "google_forms", "google_youtube", "google_chat" -> return true

            "google_drive" -> return call.arguments["action"] in setOf("list_accounts", "search_files", "read_text", "list_trash")

            "headless_browser" -> return call.arguments["action"]?.trim()?.lowercase() == "list_sessions"

            "github_manager" -> return call.arguments["action"] in setOf("policy_status", "whoami", "get_repo", "list_repos", "list_contents", "read_file")

            "git_manager" -> return call.arguments["action"] in setOf("status", "diff", "log", "remote_status")

            "omni_link" -> return com.omnidev.workspace.data.tools.OmniLinkActionSemantics.isReadOnly(call.arguments)

            "agent_runtime" -> {
                val action = call.arguments["action"]?.lowercase().orEmpty()
                if (action in setOf("bootstrap_status", "job_status", "job_list", "tools_status", "tools_list",
                    "file_read", "file_list", "file_stat", "file_find", "file_grep",
                    "git_status", "git_log", "git_diff", "git_remote", "proc_list", "proc_top", "proc_find",
                    "script_list", "script_get", "env_get", "env_list", "env_list_profiles")) return true
                if (action in setOf("shell_script", "termux_run")) {
                    val script = call.arguments["script"] ?: call.arguments["command"]
                    if (!script.isNullOrBlank() &&
                        ExecutionDomainGuard.isReadOnlyPrivilegedCommand(script)
                    ) return true
                }
            }
        }

        if (name in EXPLICIT_READ_TOOLS) return true
        if (MUTATION_HINTS.any(name::contains)) return false


        // Unknown capabilities are serialized and executed at-most-once. Correctness beats
        // speculative parallelism/retry after an uncertain side effect.
        return false
    }

    private val EXPLICIT_READ_TOOLS = setOf(
        "read_file_lines", "search_codebase", "list_directory", "web_search", "web_search_deep",
        "web_scraper", "fetch_page", "scrape_multiple", "grep_search", "find_files",
        "get_device_info", "read_notifications", "vector_search", "vector_similar",
        "browser_get_dom", "sms_reader_tool", "call_log_tool",
        "device_info_tool", "get_trust_profile", "list_earned_capabilities",
        "read_file", "repo_find_context", "repo_context", "search_messages", "read_chat_session",
        "read_chat_message", "list_chat_sessions", "search_knowledge", "discover_tools"
    )

    private val MUTATION_HINTS = listOf(
        "write", "patch", "create", "delete", "remove", "update", "set_", "execute", "terminal",
        "shell", "install", "uninstall", "deploy", "commit", "push", "merge", "rename", "move",
        "click", "type", "tap", "scroll", "press", "grant", "revoke", "communicate", "planner"
    )
}
