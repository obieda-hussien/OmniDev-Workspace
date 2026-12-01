package com.omnidev.workspace.data.tools

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ToolDispatchApprovalTest {
    @Test fun sensitiveDispatchFailsClosed() = runTest {
        val calls = listOf(
            Triple("privileged_tool", mapOf("action" to "shell", "command" to "id"), ConfirmationKind.SHIZUKU_COMMAND),
            Triple("privileged_tool", mapOf("action" to "app_launch"), ConfirmationKind.ANDROID_INTENT),
            Triple("root_shell_tool", mapOf("command" to "id"), ConfirmationKind.SHIZUKU_COMMAND),
            Triple("agent_runtime", mapOf("action" to "termux_run", "command" to "settings list system"), ConfirmationKind.SHIZUKU_COMMAND),
            Triple("delete_memory", mapOf("id" to "3"), ConfirmationKind.MEMORY_DELETE)
        )
        for ((name, args, expected) in calls) {
            assertEquals("USER_ACTION_REQUIRED", ToolDispatchApproval.denial(name, args, null)?.classification)
            assertNotNull(ToolDispatchApproval.denial(name, args, ConfirmationGate { _, _, _ -> false }))
            assertNull(ToolDispatchApproval.denial(name, args, ConfirmationGate { kind, _, _ ->
                assertEquals(expected, kind)
                true
            }))
        }
    }

    @Test fun structuredReadDoesNotRequireApproval() = runTest {
        assertNull(ToolDispatchApproval.denial("privileged_tool", mapOf("action" to "status"), null))
    }
}
