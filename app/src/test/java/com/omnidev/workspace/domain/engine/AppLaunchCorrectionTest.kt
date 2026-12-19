package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Opening an installed app must not depend on a shell backend (#560). A plain launch command is
 * corrected to the tool that opens apps; anything else is left for the normal path.
 */
class AppLaunchCorrectionTest {

    private val appManager = ToolDefinition(
        "app_manager_tool", "Manage installed applications",
        listOf(
            ToolParameter("action", "string", "Action", allowedValues = listOf("list_installed", "launch_app")),
            ToolParameter("packageName", "string", "Target package name.", required = false),
        )
    )
    private val shell = ToolDefinition(
        "shizuku_command", "Run a privileged command", listOf(ToolParameter("command", "string", "Command"))
    )
    private val runtime = ToolDefinition(
        "agent_runtime", "Runtime", listOf(
            ToolParameter("action", "string", "Action", allowedValues = listOf("shell_script", "termux_run")),
            ToolParameter("script", "string", "Script", required = false),
            ToolParameter("command", "string", "Command", required = false),
        )
    )
    private val preflight = ToolCallPreflight(listOf(appManager, shell, runtime))

    private fun launch(command: String, tool: String = "shizuku_command") =
        ToolCall("call-1", tool, mapOf("command" to command))

    @Test
    fun `an am start component launch becomes launch_app with the package`() {
        val corrected = preflight.correctAppLaunch(
            launch("am start -n com.google.android.youtube/com.google.android.apps.youtube.app.WatchWhileActivity")
        )

        assertEquals("app_manager_tool", corrected.name)
        assertEquals(mapOf("action" to "launch_app", "packageName" to "com.google.android.youtube"), corrected.arguments)
        assertEquals("shell app launch, package=com.google.android.youtube", corrected.correctionOrigin)
        assertNull(preflight.check(corrected))
        assertSame(corrected, preflight.correctAppLaunch(corrected))
    }

    @Test
    fun `a monkey launcher command and an explicit package flag are corrected too`() {
        assertEquals(
            mapOf("action" to "launch_app", "packageName" to "com.google.android.youtube"),
            preflight.correctAppLaunch(launch("monkey -p com.google.android.youtube -c android.intent.category.LAUNCHER 1")).arguments
        )
        assertEquals(
            mapOf("action" to "launch_app", "packageName" to "com.spotify.music"),
            preflight.correctAppLaunch(launch("am start -p com.spotify.music")).arguments
        )
    }

    @Test
    fun `a launch script in agent_runtime is corrected as well`() {
        val corrected = preflight.correctAppLaunch(
            ToolCall("call-2", "agent_runtime", mapOf("action" to "shell_script", "script" to "am start -n com.whatsapp/.Main"))
        )

        assertEquals("app_manager_tool", corrected.name)
        assertEquals("com.whatsapp", corrected.arguments["packageName"])
    }

    @Test
    fun `compound, unrelated and unresolvable commands are left alone`() {
        for (command in listOf(
            "am start -n com.google.android.youtube/.Main; rm -rf /sdcard/Download",
            "am start -n com.google.android.youtube/.Main && echo done",
            "am start -a android.intent.action.VIEW -d https://youtu.be/dQw4w9WgXcQ",
            "monkey -c android.intent.category.LAUNCHER 1",
            "ls -la /sdcard",
            "am start -n com.google.android.youtube/.Main > /sdcard/out.txt",
            "am start -n com.google.android.youtube/.Main -d https://youtu.be/dQw4w9WgXcQ",
            "am start -a android.intent.action.VIEW -n com.google.android.youtube/.Main",
            "am start -n com.google.android.youtube/.Main --es query cats",
            "am start -n com.google.android.youtube/.Main --activity-clear-top",
            "am start -n com.google.android.youtube/.Main \$FLAGS",
            "am start -n com.google.android.youtube/.Main &",
        )) {
            val call = launch(command)
            assertSame(command, call, preflight.correctAppLaunch(call))
        }
    }

    @Test
    fun `a scheduled job that happens to launch an app keeps its scheduling`() {
        val call = ToolCall(
            "call-4", "agent_runtime",
            mapOf("action" to "job_submit", "script" to "am start -n com.google.android.youtube/.Main")
        )

        assertSame(call, preflight.correctAppLaunch(call))
    }

    @Test
    fun `no correction without the app manager in the catalog`() {
        val withoutAppManager = ToolCallPreflight(listOf(shell, runtime))
        val call = launch("am start -n com.google.android.youtube/.Main")

        assertSame(call, withoutAppManager.correctAppLaunch(call))
    }

    @Test
    fun `a non-shell tool is never rewritten`() {
        val call = ToolCall("call-3", "web_search", mapOf("query" to "am start -n com.google.android.youtube/.Main"))

        assertSame(call, preflight.correctAppLaunch(call))
    }
}
