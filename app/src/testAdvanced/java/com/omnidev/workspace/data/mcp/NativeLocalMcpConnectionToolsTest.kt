package com.omnidev.workspace.data.mcp

import com.omnidev.workspace.data.tools.GodModeFileRouter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The native MCP server must not offer a tool it cannot answer.
 *
 * `search_files` was advertised with two required parameters and answered every call with
 * "Error: search_files is currently a stub in NativeLocalMcpConnection". A model that picked it
 * spent a turn to learn nothing, which reads as the app being broken rather than the tool being
 * absent.
 */
class NativeLocalMcpConnectionToolsTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `search_files is not advertised and not answered`() = runTest {
        val connection = NativeLocalMcpConnection(fileRouter = GodModeFileRouter, godMode = { true })

        val names = connection.getSupportedTools("native").map { it.name }
        assertFalse("search_files cannot search, so it must not be offered: $names",
            names.any { it.endsWith("_search_files") })
        assertTrue("The tools that do work are still offered: $names",
            names.any { it.endsWith("_read_file") } &&
                names.any { it.endsWith("_write_file") } &&
                names.any { it.endsWith("_list_directory") })

        val answer = connection.executeTool("native", "search_files",
            mapOf("path" to temporaryFolder.root.absolutePath, "pattern" to "*"))
        assertTrue("A tool this server does not have says so plainly: $answer",
            answer.contains("not found or unsupported", ignoreCase = true))
    }
}
