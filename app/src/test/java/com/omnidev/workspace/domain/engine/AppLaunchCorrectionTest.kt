package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.tools.ToolDefinition
import com.omnidev.workspace.data.tools.ToolParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Opening an installed app must not depend on a shell backend (#560). Only a command that is exactly
 * a launcher launch is corrected; anything that could name a different screen, a user profile or an
 * extra is left for the normal path, because the correction cannot reproduce that intent.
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
    fun `a package launch becomes launch_app with the package`() {
        val corrected = preflight.correctAppLaunch(launch("am start -p com.google.android.youtube"))

        assertEquals("app_manager_tool", corrected.name)
        assertEquals(mapOf("action" to "launch_app", "packageName" to "com.google.android.youtube"), corrected.arguments)
        assertEquals("shell app launch, package=com.google.android.youtube", corrected.correctionOrigin)
        assertNull(preflight.check(corrected))
        assertSame(corrected, preflight.correctAppLaunch(corrected))
    }

    @Test
    fun `a launcher category and the harmless flags are still a plain launch`() {
        assertEquals(
            mapOf("action" to "launch_app", "packageName" to "com.spotify.music"),
            preflight.correctAppLaunch(
                launch("am start -W -S -p com.spotify.music -c android.intent.category.LAUNCHER")
            ).arguments
        )
        assertEquals(
            mapOf("action" to "launch_app", "packageName" to "com.spotify.music"),
            preflight.correctAppLaunch(
                launch("monkey -p com.spotify.music -c android.intent.category.LAUNCHER 1")
            ).arguments
        )
    }

    @Test
    fun `a launch script in agent_runtime is corrected as well`() {
        val corrected = preflight.correctAppLaunch(
            ToolCall("call-2", "agent_runtime", mapOf("action" to "shell_script", "script" to "am start -p com.whatsapp"))
        )

        assertEquals("app_manager_tool", corrected.name)
        assertEquals("com.whatsapp", corrected.arguments["packageName"])
    }

    @Test
    fun `a component launch is left alone because it may name another screen`() {
        val call = launch("am start -n com.android.settings/.wifi.WifiSettings")

        assertSame(call, preflight.correctAppLaunch(call))
    }

    @Test
    fun `intent, extras, another user, stray positionals and other flags are left alone`() {
        for (command in listOf(
            "am start -p com.google.android.youtube --user 10",
            "am start -p com.google.android.youtube -d https://youtu.be/dQw4w9WgXcQ",
            "am start -a android.intent.action.VIEW -p com.google.android.youtube",
            "am start -p com.google.android.youtube --es query cats",
            "am start -p com.google.android.youtube https://youtu.be/dQw4w9WgXcQ",
            "am start -p com.google.android.youtube -R 2",
            "am start -p com.google.android.youtube; rm -rf /sdcard/Download",
            "am start -p com.google.android.youtube && echo done",
            "am start -p com.google.android.youtube > /sdcard/out.txt",
            "am start -p com.google.android.youtube \$FLAGS",
            "monkey -p com.google.android.youtube 500",
            "monkey -p com.google.android.youtube -c android.intent.category.LAUNCHER 10",
            "monkey -p com.google.android.youtube -c android.intent.category.MONKEY 1",
            "monkey -p com.google.android.youtube -c android.intent.category.LAUNCHER 1 --throttle 100",
            "ls -la /sdcard",
        )) {
            val call = launch(command)
            assertSame(command, call, preflight.correctAppLaunch(call))
        }
    }

    @Test
    fun `a scheduled job and an explicit shell request keep their meaning`() {
        val scheduled = ToolCall(
            "call-4", "agent_runtime",
            mapOf("action" to "job_submit", "script" to "am start -p com.google.android.youtube")
        )
        assertSame(scheduled, preflight.correctAppLaunch(scheduled))

        val explicit = launch("am start -p com.google.android.youtube")
        assertSame(explicit, preflight.correctAppLaunch(explicit, shellExplicitlyRequested = true))
    }

    @Test
    fun `an extra argument or a malformed call is never rewritten`() {
        val withExtra = ToolCall(
            "call-5", "shizuku_command",
            mapOf("command" to "am start -p com.google.android.youtube", "timeout" to "30000")
        )
        assertSame(withExtra, preflight.correctAppLaunch(withExtra))

        val malformed = launch("am start -p com.google.android.youtube").copy(argumentError = "MALFORMED")
        assertSame(malformed, preflight.correctAppLaunch(malformed))
    }

    @Test
    fun `no correction without the app manager in the catalog`() {
        val withoutAppManager = ToolCallPreflight(listOf(shell, runtime))
        val call = launch("am start -p com.google.android.youtube")

        assertSame(call, withoutAppManager.correctAppLaunch(call))
    }

    @Test
    fun `a non-shell tool is never rewritten`() {
        val call = ToolCall("call-3", "web_search", mapOf("query" to "am start -p com.google.android.youtube"))

        assertSame(call, preflight.correctAppLaunch(call))
    }
}
