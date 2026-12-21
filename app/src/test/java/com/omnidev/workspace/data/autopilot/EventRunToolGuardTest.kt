package com.omnidev.workspace.data.autopilot

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A wake has nobody watching the money and nobody to approve changing what already exists.
 */
class EventRunToolGuardTest {
    @get:Rule val folder = TemporaryFolder()

    // A getter, not a field: the rule creates the folder after the test instance is built.
    private val guard get() = EventRunToolGuard(folder.root.absolutePath)

    @Test
    fun spendingBookingAndCancellingAreNotOfferedAtAll() {
        val withheld = guard.withheld()
        listOf("media_generation", "headless_browser", "omni_link").forEach {
            assertTrue("$it must be withheld from a wake", it in withheld)
        }
        // The work a standing task exists for is still offered.
        listOf("create_file", "append_to_file", "read_file", "web_search", "planner_tool").forEach {
            assertFalse("$it must stay available to a wake", it in withheld)
        }
    }

    @Test
    fun drivingTheDeviceOrRunningCodeIsNotOfferedAtAll() {
        val withheld = guard.withheld()
        listOf(
            "ui_automation", "semantic_ui", "autofill_assist",
            "network_request", "api_request",
            "python_runner", "python_runtime", "run_script",
            "run_terminal", "direct_terminal", "agent_runtime", "install_tool",
            "system_launcher_tool",
        ).forEach { assertTrue("$it must be withheld from a wake", it in withheld) }
    }

    @Test
    fun anotherPersonsScreenIsNotReachedFromAWake() {
        val withheld = guard.withheld()
        listOf("gmail", "whatsapp", "telegram_bot", "sendgrid_email", "google_chat_send").forEach {
            assertTrue("$it must be withheld from a wake", it in withheld)
            val denial = guard.denial(it, mapOf("action" to "send_message"))
            assertNotNull("$it must be refused", denial)
            assertEquals("WAKE_NOT_ALLOWED", denial!!.classification)
        }
    }

    @Test
    fun everyToolThatCanOverwriteAnExistingFileIsRefused() {
        val existing = folder.newFile("plan.md")
        listOf(
            "patch_file_content", "multi_patch_file_content", "delete_file", "insert_lines",
            "replace_lines", "delete_lines", "clear_file", "god_write_file", "secure_delete",
        ).forEach { assertNotNull("$it must be refused", guard.denial(it, mapOf("path" to existing.absolutePath))) }
    }

    @Test
    fun anExecutionCallIsRefusedWithItsReason() {
        val denial = guard.denial("ui_automation", mapOf("action" to "tap"))
        assertNotNull(denial)
        assertEquals("WAKE_NOT_ALLOWED", denial!!.classification)
        assertTrue(denial.isError)
    }

    @Test
    fun readingSearchingAndRememberingStayAvailable() {
        listOf("read_file", "read_file_lines", "web_search", "fetch_page", "remember_fact", "search_knowledge")
            .forEach { assertNull(guard.denial(it, mapOf("path" to "notes.txt"))) }
    }

    @Test
    fun aSpendingCallIsRefusedWithItsReason() {
        val denial = guard.denial("media_generation", mapOf("prompt" to "a poster"))
        assertNotNull(denial)
        assertEquals("WAKE_NOT_ALLOWED", denial!!.classification)
        assertTrue(denial.isError)
    }

    @Test
    fun changingOrRemovingAnExistingFileIsRefused() {
        val existing = folder.newFile("notes.txt")
        assertNotNull(guard.denial("patch_file_content", mapOf("path" to existing.absolutePath)))
        assertNotNull(guard.denial("delete_file", mapOf("path" to existing.absolutePath)))
    }

    @Test
    fun creatingANewFileIsAllowed() {
        assertNull(guard.denial("create_file", mapOf("path" to File(folder.root, "summary.txt").absolutePath)))
        assertNull(guard.denial("append_to_file", mapOf("path" to File(folder.root, "summary.txt").absolutePath)))
    }

    @Test
    fun overwritingAFileThatAlreadyExistsIsRefused() {
        folder.newFile("today.txt")
        val denial = guard.denial("create_file", mapOf("path" to "today.txt"))
        assertNotNull(denial)
        assertEquals("WAKE_NOT_ALLOWED", denial!!.classification)
    }

    @Test
    fun anAbsolutePathOutsideTheScopeIsStillChecked() {
        val existing = folder.newFile("outside.txt")
        assertNotNull(guard.denial("create_file", mapOf("path" to existing.absolutePath)))
    }

    @Test
    fun ordinaryRunsAreUnaffected() {
        // No guard is installed for an in-app run, so the same call is not refused here.
        assertNull(guard.denial("read_file", mapOf("path" to "notes.txt")))
    }
}
