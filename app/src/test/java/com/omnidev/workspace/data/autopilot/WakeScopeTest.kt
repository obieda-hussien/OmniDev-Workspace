package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.autopilot.WakeScope.Capability
import com.omnidev.workspace.data.autopilot.WakeScope.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The scope is the necessity the owner asked for, not a list of capabilities. A verb only counts
 * when the task also names what it is done to, and a step is only allowed on that thing.
 */
class WakeScopeTest {

    private fun refusalOf(scope: WakeScope, capability: Capability, step: String): String {
        val decision = scope.decide(capability, step)
        assertTrue("expected a refusal for " + step, decision is Decision.Refused)
        return (decision as Decision.Refused).reason
    }

    @Test
    fun aCleanupTaskIsBoundToTheFolderItNames() {
        val scope = WakeScope.of("Clean up the old build files in /sdcard/OmniDev/builds")
        assertTrue(scope.covers(Capability.FILE_DELETE))

        val allowed = scope.decide(Capability.FILE_DELETE, "delete_file /sdcard/OmniDev/builds/app.apk")
        assertTrue(allowed is Decision.Allowed)
        assertEquals("/sdcard/OmniDev/builds", (allowed as Decision.Allowed).target?.text)

        assertEquals(
            "the task names a different target",
            refusalOf(scope, Capability.FILE_DELETE, "delete_file /sdcard/DCIM/photo.jpg"),
        )
    }

    @Test
    fun aVerbWithNoTargetLicensesNothing() {
        val scope = WakeScope.of("Delete the old files")
        assertTrue(scope.covers(Capability.FILE_DELETE))
        assertEquals(
            "the task names no target for it",
            refusalOf(scope, Capability.FILE_DELETE, "delete_file /sdcard/DCIM/photo.jpg"),
        )
    }

    @Test
    fun aNegatedTaskGrantsNothing() {
        val english = WakeScope.of("Do not delete anything")
        assertTrue(english.isUnreadable)
        assertFalse(english.covers(Capability.FILE_DELETE))

        val apostrophe = WakeScope.of("Don't remove the build files in builds")
        assertFalse(apostrophe.covers(Capability.FILE_DELETE))

        val arabic = WakeScope.of("متمسحش أي ملفات")
        assertFalse(arabic.covers(Capability.FILE_DELETE))
    }

    @Test
    fun aTaskNamingOnePathDoesNotLicenseAnother() {
        val scope = WakeScope.of("Delete the logs in /sdcard/logs")
        assertTrue(scope.decide(Capability.FILE_DELETE, "delete_file /sdcard/logs/a.log") is Decision.Allowed)
        assertEquals(
            "the task names a different target",
            refusalOf(scope, Capability.FILE_DELETE, "delete_file /sdcard/backups/a.log"),
        )
    }

    @Test
    fun theArabicCleanupTaskBindsToTheFolderItNames() {
        val scope = WakeScope.of("نضف ملفات البيلد القديمة في builds")
        assertTrue(scope.covers(Capability.FILE_DELETE))
        assertTrue(scope.decide(Capability.FILE_DELETE, "delete_file builds/app.apk") is Decision.Allowed)
        assertEquals(
            "the task names a different target",
            refusalOf(scope, Capability.FILE_DELETE, "delete_file photos/a.jpg"),
        )
    }

    @Test
    fun aQuotedNameBindsTheStepToThatName() {
        val scope = WakeScope.of("Delete \"old-notes.txt\" from the workspace")
        assertTrue(scope.decide(Capability.FILE_DELETE, "delete_file old-notes.txt") is Decision.Allowed)
        assertTrue(scope.decide(Capability.FILE_DELETE, "delete_file other-notes.txt") is Decision.Refused)
    }

    @Test
    fun namingAnObjectIsNotNamingAnAct() {
        val scope = WakeScope.of("Check whether the files in the reports folder changed and tell me")
        assertFalse(scope.covers(Capability.FILE_DELETE))
        assertFalse(scope.covers(Capability.FILE_OVERWRITE))
        assertFalse(scope.covers(Capability.SHELL))
        assertTrue(scope.covers(Capability.SEND))
    }

    @Test
    fun aBuildTaskMayRunCommandsButNotDestroyWithThem() {
        val scope = WakeScope.of("Build the project and tell me if it fails")
        assertTrue(scope.covers(Capability.SHELL))

        // Reading commands change nothing, so they need no target.
        assertTrue(scope.decide(Capability.SHELL, "./gradlew assembleDebug", destructive = false) is Decision.Allowed)
        // A command that destroys needs a target the task names, and this task names none.
        assertEquals(
            "the task names no target for it",
            refusalOf(scope, Capability.SHELL, "rm -rf /sdcard/OmniDev/builds"),
        )
    }

    @Test
    fun aPaymentNeedsTheAmountTheTaskNames() {
        val scope = WakeScope.of("Pay the electricity bill of 200 EGP")
        assertTrue(scope.covers(Capability.PAYMENT))
        assertTrue(scope.decide(Capability.PAYMENT, "pay 200 EGP to the electricity company") is Decision.Allowed)
        assertEquals(
            "the task names a different target",
            refusalOf(scope, Capability.PAYMENT, "pay 900 EGP to the electricity company"),
        )

        val open = WakeScope.of("Pay the electricity bill")
        assertEquals(
            "the task names no target for it",
            refusalOf(open, Capability.PAYMENT, "pay 200 EGP"),
        )
    }

    @Test
    fun wordsAreMatchedWhole() {
        val scope = WakeScope.of("Reorder the playlist")
        assertFalse(scope.covers(Capability.PAYMENT))
    }

    @Test
    fun blankTaskGrantsNothing() {
        val scope = WakeScope.of("   ")
        assertTrue(scope.isUnreadable)
        assertNull(scope.grants[Capability.FILE_DELETE])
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

    @Test
    fun onlyChangingCommandsAreDestructive() {
        assertFalse(isDestructiveCommand("ls -la"))
        assertFalse(isDestructiveCommand("./gradlew assembleDebug"))
        assertTrue(isDestructiveCommand("rm -rf /sdcard/builds"))
        assertTrue(isDestructiveCommand("truncate -s 0 notes.txt"))
        assertTrue(isDestructiveCommand("git clean -fdx"))
    }
}
