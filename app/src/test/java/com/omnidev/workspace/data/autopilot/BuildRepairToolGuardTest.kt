package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.ToolManager
import com.omnidev.workspace.data.tools.ToolOrigin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildRepairToolGuardTest {

    private class FakeTools : ToolManager {
        val calls = mutableListOf<String>()

        override fun getToolDefinitions(): List<ToolDefinition> = listOf(
            ToolDefinition("advanced_terminal", "run a command"),
            ToolDefinition("git_manager", "git"),
            ToolDefinition("github_manager", "github"),
            ToolDefinition("read_file", "read"),
        )

        override suspend fun executeTool(
            name: String,
            arguments: Map<String, String>,
            scopePath: String?,
            origin: ToolOrigin?,
        ): ToolExecutionResult {
            calls += name
            return ToolExecutionResult("ok", isError = false)
        }
    }

    @Test fun theRemoteToolsAreNotEvenOffered() {
        val offered = BuildRepairToolGuard(FakeTools()).getToolDefinitions().map { it.name }
        assertFalse(offered.contains("git_manager"))
        assertFalse(offered.contains("github_manager"))
        assertTrue(offered.contains("advanced_terminal"))
    }

    @Test fun aRemoteToolCallIsRefused() = runBlocking {
        val delegate = FakeTools()
        val result = BuildRepairToolGuard(delegate).executeTool("git_manager", mapOf("action" to "push"), "/p")
        assertTrue(result.isError)
        assertEquals(BuildRepairToolGuard.REFUSAL, result.output)
        assertTrue("the delegate must not be reached", delegate.calls.isEmpty())
    }

    @Test fun aPushThroughTheTerminalIsRefused() = runBlocking {
        val delegate = FakeTools()
        val guard = BuildRepairToolGuard(delegate)
        for (command in listOf(
            "git push origin main",
            "git -C /p merge other",
            "git remote add up url",
            "gh pr merge 5",
            "git --no-pager push",
            "git -C '/p' reset --hard HEAD",
            "git clean -fd",
        )) {
            val result = guard.executeTool("advanced_terminal", mapOf("command" to command), "/p")
            assertTrue("expected a refusal for $command", result.isError)
        }
        assertTrue(delegate.calls.isEmpty())
    }

    @Test fun aLocalBuildAndStatusStillRun() = runBlocking {
        val delegate = FakeTools()
        val guard = BuildRepairToolGuard(delegate)
        assertEquals("ok", guard.executeTool("advanced_terminal", mapOf("command" to "./gradlew assembleDebug"), "/p").output)
        assertEquals("ok", guard.executeTool("advanced_terminal", mapOf("command" to "git status --porcelain"), "/p").output)
        assertEquals(
            "ok",
            guard.executeTool(
                "advanced_terminal",
                mapOf("command" to "git -C '/p' status --porcelain; git -C '/p' diff --stat"),
                "/p",
            ).output,
        )
        assertEquals(listOf("advanced_terminal", "advanced_terminal", "advanced_terminal"), delegate.calls)
    }
}
