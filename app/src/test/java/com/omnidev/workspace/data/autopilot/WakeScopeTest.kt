package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.autopilot.WakeScope.Capability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The scope a wake acts on is the task the owner armed. These are the readings he would recognise:
 * a task that says to clean old build files may delete them, a task that says to reply to messages
 * may not touch a file at all.
 */
class WakeScopeTest {

    @Test
    fun cleanupTaskGrantsDeletionAndNothingElse() {
        val scope = WakeScope.of("Clean up the old build files in /sdcard/OmniDev/builds")
        assertTrue(scope.covers(Capability.FILE_DELETE))
        assertEquals("clean", scope.why(Capability.FILE_DELETE))
        assertFalse(scope.covers(Capability.SEND))
        assertFalse(scope.covers(Capability.PAYMENT))
        assertFalse(scope.covers(Capability.MEMORY_DELETE))
    }

    @Test
    fun replyTaskGrantsRepliesAndNoFileWork() {
        val scope = WakeScope.of("Reply to any new message in the family group and tell me what you sent")
        assertTrue(scope.covers(Capability.SEND))
        assertTrue(scope.covers(Capability.CONNECTED_APP_ACTION))
        assertFalse(scope.covers(Capability.FILE_DELETE))
        assertFalse(scope.covers(Capability.FILE_OVERWRITE))
        assertFalse(scope.covers(Capability.SHELL))
    }

    @Test
    fun arabicTaskIsReadTheSameWay() {
        val scope = WakeScope.of("نضف ملفات البيلد القديمة")
        assertTrue(scope.covers(Capability.FILE_DELETE))
        assertFalse(scope.covers(Capability.SEND))
    }

    @Test
    fun namingAnObjectIsNotNamingAnAct() {
        // Files are mentioned, but nothing says to touch one.
        val scope = WakeScope.of("Check whether the files in the reports folder changed and tell me")
        assertFalse(scope.covers(Capability.FILE_DELETE))
        assertFalse(scope.covers(Capability.FILE_OVERWRITE))
        assertFalse(scope.covers(Capability.SHELL))
        assertTrue(scope.covers(Capability.SEND))
    }

    @Test
    fun aBuildTaskMayRunCommands() {
        // A build is run by a command, so the verb that names it grants the shell as well.
        val scope = WakeScope.of("Build the project and tell me if it fails")
        assertTrue(scope.covers(Capability.SHELL))
        assertFalse(scope.covers(Capability.FILE_DELETE))
    }

    @Test
    fun wordsAreMatchedWhole() {
        val scope = WakeScope.of("Reorder the playlist")
        assertFalse(scope.covers(Capability.PAYMENT))
    }

    @Test
    fun blankTaskGrantsNothing() {
        val scope = WakeScope.of("   ")
        assertTrue(scope.capabilities.isEmpty())
        assertNull(scope.why(Capability.FILE_DELETE))
    }

    @Test
    fun aPhraseTheParserDoesNotKnowGrantsNothing() {
        val scope = WakeScope.of("Tidy up a bit")
        assertFalse(scope.covers(Capability.FILE_DELETE))
        assertFalse(scope.covers(Capability.FILE_OVERWRITE))
    }

    @Test
    fun toolsThatNeverSeeAGateAreMappedToo() {
        assertEquals(Capability.FILE_DELETE, toolCapabilityFor("delete_file"))
        assertEquals(Capability.FILE_DELETE, toolCapabilityFor("god_delete_file"))
        assertEquals(Capability.FILE_OVERWRITE, toolCapabilityFor("patch_file_content"))
        assertEquals(Capability.FILE_OVERWRITE, toolCapabilityFor("create_file"))
        assertEquals(Capability.SHELL, toolCapabilityFor("run_terminal"))
        assertEquals(Capability.SHELL, toolCapabilityFor("python_runner"))
        assertNull(toolCapabilityFor("read_file_lines"))
    }
}
