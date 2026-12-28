package com.omnidev.workspace.data.mcp

import com.omnidev.workspace.data.tools.GodModeFileRouter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The native MCP connection must ask whether God Mode is on, not decide for itself.
 *
 * [GodModeFileRouter] takes the flag as a parameter and never reads the setting, so the caller is
 * the whole protection. This connection used to pass a literal `true` to `readFile`, `writeFile`
 * and `listDirectory`, which handed a native MCP client protected-path access while the user had
 * God Mode switched off.
 *
 * These tests are written against the caller's value, not against the router: they construct the
 * connection with a setting and check what it does with it. Putting the hardcoded `true` back makes
 * the first test fail, because the router would no longer answer "God Mode is disabled".
 */
class NativeLocalMcpConnectionTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun file(name: String = "note.txt", body: String = "hello"): File =
        temporaryFolder.newFile(name).apply { writeText(body) }

    @Test
    fun `with God Mode off a read is refused rather than escalated`() = runTest {
        val target = file()
        val connection = NativeLocalMcpConnection(fileRouter = GodModeFileRouter, godMode = { false })

        val answer = connection.executeTool("native", "read_file", mapOf("path" to target.absolutePath))

        assertTrue(
            "A read with God Mode off must be refused by the router, not served. Got: $answer",
            answer.contains("God Mode is disabled", ignoreCase = true)
        )
        assertFalse("The file's content must not come back: $answer", answer.contains("hello"))
    }

    @Test
    fun `with God Mode off a write is refused`() = runTest {
        val target = temporaryFolder.newFile("write-target.txt").apply { writeText("before") }
        val connection = NativeLocalMcpConnection(fileRouter = GodModeFileRouter, godMode = { false })

        val answer = connection.executeTool("native", "write_file",
            mapOf("path" to target.absolutePath, "content" to "after"))

        assertTrue("A write with God Mode off must be refused. Got: $answer",
            answer.contains("God Mode is disabled", ignoreCase = true))
        assertTrue("The file must be untouched", target.readText() == "before")
    }

    @Test
    fun `with God Mode off a directory listing is refused`() = runTest {
        val connection = NativeLocalMcpConnection(fileRouter = GodModeFileRouter, godMode = { false })

        val answer = connection.executeTool("native", "list_directory",
            mapOf("path" to temporaryFolder.root.absolutePath))

        assertTrue("A listing with God Mode off must be refused. Got: $answer",
            answer.contains("God Mode is disabled", ignoreCase = true))
    }

    @Test
    fun `with God Mode on a readable file is served`() = runTest {
        val target = file(body = "hello")
        val connection = NativeLocalMcpConnection(fileRouter = GodModeFileRouter, godMode = { true })

        val answer = connection.executeTool("native", "read_file", mapOf("path" to target.absolutePath))

        assertTrue("With God Mode on the file is read. Got: $answer", answer.contains("hello"))
    }

    @Test
    fun `the setting is read on every call, not captured once`() = runTest {
        val target = file(body = "hello")
        var enabled = false
        val connection = NativeLocalMcpConnection(fileRouter = GodModeFileRouter, godMode = { enabled })

        val refused = connection.executeTool("native", "read_file", mapOf("path" to target.absolutePath))
        enabled = true
        val served = connection.executeTool("native", "read_file", mapOf("path" to target.absolutePath))

        assertTrue("First call, God Mode off: $refused", refused.contains("God Mode is disabled", true))
        assertTrue("Second call, God Mode on: $served", served.contains("hello"))
    }

    @Test
    fun `a caller that passes no setting falls back to the app setting, which is off here`() = runTest {
        // With no application under test, GodModeSetting reads as off; the point is that the default
        // is the real setting or a denial, never a literal grant.
        val target = file(body = "hello")
        val connection = NativeLocalMcpConnection(fileRouter = GodModeFileRouter)

        val answer = connection.executeTool("native", "read_file", mapOf("path" to target.absolutePath))

        assertTrue(
            "Without an application the setting reads as off, so the read is refused. Got: $answer",
            answer.contains("God Mode is disabled", ignoreCase = true)
        )
    }
}
