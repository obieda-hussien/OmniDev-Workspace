package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.tools.ToolDispatchApproval
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two directions the owner asked to see proved: a wake armed to clean old build files deletes
 * them without asking anyone, and a wake armed only to reply to messages that tries to delete a
 * file is refused and reported.
 */
class WakeScopeGateTest {

    private val recorded = mutableListOf<String>()

    private fun gate(task: String): WakeScopeGate =
        WakeScopeGate(WakeScope.of(task)) { recorded += it }

    @Test
    fun aCleanupWakeDeletesWithoutAsking() = runTest {
        val gate = gate("Clean up the old build files in the builds folder")
        assertTrue(gate.request(ConfirmationKind.GOD_MODE_FILE_DELETE, "delete_file\npath: builds/app.apk", null))
        assertEquals(1, recorded.size)
        assertTrue(recorded.single().startsWith("Took: delete_file path: builds/app.apk"))
        assertTrue(recorded.single().contains("required by the task (\"clean\")"))
    }

    @Test
    fun aReplyWakeCannotDeleteAFile() = runTest {
        val gate = gate("Reply to any new message in the family group")
        assertFalse(gate.request(ConfirmationKind.GOD_MODE_FILE_DELETE, "delete_file\npath: notes.txt", null))
        assertTrue(recorded.single().startsWith("Refused: delete_file path: notes.txt"))
        assertTrue(recorded.single().contains("the task does not ask for it"))
    }

    @Test
    fun theSameRuleCoversTheToolsThatNeverSeeAGate() {
        val reply = gate("Reply to any new message in the family group")
        assertNotNull(reply.checkTool("delete_file", mapOf("path" to "notes.txt")))
        assertNotNull(reply.checkTool("run_terminal", mapOf("command" to "rm -rf /sdcard/x")))
        assertNull(reply.checkTool("read_file_lines", mapOf("path" to "notes.txt")))
        assertEquals(2, recorded.size)
        assertTrue(recorded.all { it.startsWith("Refused:") })

        recorded.clear()
        val cleanup = gate("Delete the old reports in the exports folder")
        assertNull(cleanup.checkTool("delete_file", mapOf("path" to "exports/report.csv")))
        assertNotNull(cleanup.checkTool("run_terminal", mapOf("command" to "rm -rf exports")))
        assertEquals(2, recorded.size)
        assertTrue(recorded.first().startsWith("Took: delete_file exports/report.csv"))
        assertTrue(recorded.last().startsWith("Refused: run_terminal rm -rf exports"))
    }

    @Test
    fun aKindWithNoCapabilityIsRefused() = runTest {
        val gate = gate("Clean up the old build files")
        assertFalse(gate.request(ConfirmationKind.LEARNED_TASK, "reuse a recipe", null))
        assertTrue(recorded.single().startsWith("Refused:"))
    }

    @Test
    fun aRefusalTellsTheModelTheTruthInsteadOfWaitingForAnOwner() = runTest {
        val gate = gate("Reply to any new message in the family group")
        val denial = ToolDispatchApproval.denial(
            "root_shell_tool", mapOf("command" to "rm -rf /sdcard/x"), gate
        )
        assertNotNull(denial)
        assertEquals("TASK_SCOPE_DENIED", denial!!.classification)
        assertFalse(denial.output.contains("User approval required"))
    }

    @Test
    fun aRefusalNamesTheStepAndTheTaskItBreaks() = runTest {
        val gate = gate("Reply to any new message in the family group")
        val denial = ToolDispatchApproval.denial(
            "root_shell_tool", mapOf("command" to "rm -rf /sdcard/x"), gate
        )
        assertNotNull(denial)
        assertTrue(denial!!.output.contains("root_shell_tool"))
        assertTrue(denial.output.contains("Reply to any new message in the family group"))
        assertTrue(denial.output.contains("Nothing was dispatched"))
    }

    @Test
    fun aTaskNothingInTheScopeUnderstandsSaysSoInWords() {
        val task = "ظبط الدنيا شوية"
        assertTrue(WakeScope.of(task).capabilities.isEmpty())
        val line = WakeScopeGate.unreadableLine(task)
        assertTrue(line.startsWith("Could not read the armed task"))
        assertTrue(line.contains(task))
        assertTrue(line.contains("no step in it matched"))
        assertTrue(line.contains("Re-arm it with words"))
        assertTrue(line.contains("delete"))
    }

    @Test
    fun theHistoryLineIsOneShortLine() {
        val long = "delete_file\npath: " + "/very/long/path/".repeat(20)
        val line = WakeScopeGate.oneLine(long)
        assertTrue(line.length <= 90)
        assertFalse(line.contains("\n"))
    }
}
