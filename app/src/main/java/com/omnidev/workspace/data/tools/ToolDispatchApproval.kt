package com.omnidev.workspace.data.tools

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.core.policy.GateRefusal

internal object ToolDispatchApproval {
    private val privilegedReads = setOf("status", "dumpsys", "getprop", "meminfo", "cpuinfo", "ps",
        "netstat", "settings_get", "settings_list", "pkg_list", "pkg_info")

    suspend fun denial(
        name: String, arguments: Map<String, String>, gate: ConfirmationGate?
    ): ToolExecutionResult? {
        val action = arguments["action"].orEmpty().trim().lowercase()
        val kind = when (name) {
            "delete_memory" -> ConfirmationKind.MEMORY_DELETE
            "root_shell_tool", "execute_terminal_command" -> ConfirmationKind.SHIZUKU_COMMAND
            "privileged_tool" -> when (action) {
                in privilegedReads -> return null
                "app_launch", "app_broadcast" -> ConfirmationKind.ANDROID_INTENT
                else -> ConfirmationKind.SHIZUKU_COMMAND
            }
            "agent_runtime" -> {
                val script = arguments["script"] ?: arguments["command"] ?: return null
                if (ExecutionDomainGuard.findViolation(script) == null) return null
                ConfirmationKind.SHIZUKU_COMMAND
            }
            else -> return null
        }
        val shownArguments = arguments.filterKeys { key ->
            listOf("password", "token", "secret", "credential").none { key.contains(it, ignoreCase = true) }
        }
        val preview = shownArguments.entries.joinToString("\n", prefix = "$name\n") { (key, value) -> "$key: $value" }
        if (gate?.request(kind, preview, null) == true) return null
        // A gate that refuses in its own words (a woken run, where nobody can be asked) says what
        // it means; every other refusal keeps the sentence the app has always shown.
        val refusal = (gate as? GateRefusal)?.refusal(preview)
        return ToolExecutionResult(refusal ?: "User approval required. No action was dispatched.",
            isError = true,
            classification = if (refusal != null) "TASK_SCOPE_DENIED" else "USER_ACTION_REQUIRED",
            retryable = false)
    }
}
