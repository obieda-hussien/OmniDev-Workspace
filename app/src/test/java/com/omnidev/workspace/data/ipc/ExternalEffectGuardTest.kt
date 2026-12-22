package com.omnidev.workspace.data.ipc

import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.autopilot.WakeScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A connected app is not the owner. Until a grant he made covers the app and the target, a run it
 * starts may read and nothing else, and a step it wanted is refused and written down.
 */
class ExternalEffectGuardTest {

    private val caller = "com.example.connected"
    private val dispatched = mutableListOf<String>()
    private val recorded = mutableListOf<String>()

    private val refusals = mutableListOf<ExternalRefusal>()

    private fun guard(grants: List<ExternalEffectGrant> = emptyList()) = ExternalEffectGuard(
        callerPackage = caller,
        callerAppName = "Example",
        grants = ExternalEffectGrants(grants),
        record = { recorded += it },
        onRefusal = { refusals += it },
    )

    /** Stands in for the dispatcher: a call only reaches a tool when the guard returns null. */
    private fun dispatch(gate: ExternalEffectGuard, name: String, arguments: Map<String, String>) {
        if (gate.checkTool(name, arguments) == null) dispatched += name
    }

    private fun grant(capability: WakeScope.Capability, target: String) =
        ExternalEffectGrant(caller, capability, target)

    @Test
    fun aConnectedAppWithNoGrantDispatchesNothingThatChangesAnything() {
        val gate = guard()
        listOf(
            "delete_file" to mapOf("path" to "/sdcard/Download/a.txt"),
            "patch_file_content" to mapOf("path" to "/sdcard/Download/a.txt"),
            "create_file" to mapOf("path" to "/sdcard/Download/new.txt"),
            "clear_file" to mapOf("path" to "/sdcard/Download/a.txt"),
            "run_terminal" to mapOf("command" to "rm -rf /sdcard/Download"),
            "python_runner" to mapOf("script" to "print('hello')"),
        ).forEach { (name, arguments) -> dispatch(gate, name, arguments) }

        assertTrue("nothing may reach a tool without a grant: " + dispatched, dispatched.isEmpty())
        assertEquals(6, recorded.size)
        assertTrue(recorded.all { it.startsWith("Refused:") })
    }

    @Test
    fun aRefusalIsAQuestionTheOwnerCanAnswer() {
        val gate = guard()
        gate.checkTool("delete_file", mapOf("path" to "/sdcard/Download/omni-scope-test/a.txt"))

        assertEquals(1, refusals.size)
        val refusal = refusals.single()
        assertEquals(caller, refusal.callerPackage)
        assertEquals("Example", refusal.callerAppName)
        assertEquals(WakeScope.Capability.FILE_DELETE.name, refusal.capability)
        assertEquals("/sdcard/Download/omni-scope-test/a.txt", refusal.target)
        assertTrue(refusal.step.contains("delete_file"))
    }

    @Test
    fun anAllowedStepIsNotAQuestion() {
        val gate = guard(listOf(grant(WakeScope.Capability.FILE_DELETE, "/sdcard/Download/omni-scope-test")))
        gate.checkTool("delete_file", mapOf("path" to "/sdcard/Download/omni-scope-test/a.txt"))
        assertTrue(refusals.isEmpty())
    }

    @Test
    fun readingIsStillAllowedWithoutAGrant() {
        val gate = guard()
        dispatch(gate, "read_file_lines", mapOf("path" to "/sdcard/Download/a.txt"))
        dispatch(gate, "run_terminal", mapOf("command" to "ls -la /sdcard/Download"))
        assertEquals(listOf("read_file_lines", "run_terminal"), dispatched)
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun aGrantCoversTheTargetItNamesAndNothingElse() {
        val gate = guard(listOf(grant(WakeScope.Capability.FILE_DELETE, "/sdcard/Download/omni-scope-test")))
        dispatch(gate, "delete_file", mapOf("path" to "/sdcard/Download/omni-scope-test/a.txt"))
        dispatch(gate, "delete_file", mapOf("path" to "/sdcard/DCIM/photo.jpg"))

        assertEquals(listOf("delete_file"), dispatched)
        assertEquals(2, recorded.size)
        assertTrue(recorded.first().startsWith("Took: delete_file /sdcard/Download/omni-scope-test/a.txt"))
        assertTrue(recorded.last().startsWith("Refused:"))
    }

    @Test
    fun aGrantForAnotherAppDoesNotCoverThisOne() {
        val other = ExternalEffectGrant(
            "com.example.other", WakeScope.Capability.FILE_DELETE, "/sdcard/Download/omni-scope-test"
        )
        val gate = guard(listOf(other))
        dispatch(gate, "delete_file", mapOf("path" to "/sdcard/Download/omni-scope-test/a.txt"))
        assertTrue(dispatched.isEmpty())
        assertTrue(recorded.single().contains("no owner grant"))
    }

    @Test
    fun aGrantForOneKindOfStepDoesNotCoverAnother() {
        val gate = guard(listOf(grant(WakeScope.Capability.FILE_DELETE, "/sdcard/Download/omni-scope-test")))
        dispatch(gate, "run_terminal", mapOf("command" to "rm -rf /sdcard/Download/omni-scope-test"))
        assertTrue(dispatched.isEmpty())
    }

    @Test
    fun theGatedKindsAreRefusedWithoutAGrant() = runTest {
        val gate = guard()
        assertFalse(gate.request(ConfirmationKind.GOD_MODE_FILE_DELETE, "delete_file\npath: /sdcard/x", null))
        assertFalse(gate.request(ConfirmationKind.SHIZUKU_COMMAND, "root_shell_tool\ncommand: rm -rf /sdcard/x", null))
        assertFalse(gate.request(ConfirmationKind.MEMORY_DELETE, "delete_memory\nid: 3", null))
        assertEquals(3, recorded.size)
    }

    @Test
    fun aGatedReadStillPasses() = runTest {
        val gate = guard()
        // A shell command that only reads is not an effect, so a connected app keeps it.
        assertTrue(gate.request(ConfirmationKind.SHIZUKU_COMMAND, "root_shell_tool\ncommand: id", null))
    }

    @Test
    fun aGrantedStepIsAllowedThroughTheGateToo() = runTest {
        val gate = guard(listOf(grant(WakeScope.Capability.FILE_DELETE, "/sdcard/Download/omni-scope-test")))
        assertTrue(
            gate.request(
                ConfirmationKind.GOD_MODE_FILE_DELETE,
                "delete_file\npath: /sdcard/Download/omni-scope-test/a.txt",
                null,
            )
        )
        assertTrue(recorded.single().startsWith("Took:"))
    }

    @Test
    fun aGrantSurvivesTheStoreRoundTrip() {
        val grant = grant(WakeScope.Capability.FILE_OVERWRITE, "/sdcard/Download/omni-scope-test")
        val decoded = ExternalEffectGrant.decode(ExternalEffectGrant.encode(grant))
        assertEquals(grant, decoded)
        assertNull(ExternalEffectGrant.decode(org.json.JSONObject()))
    }

    @Test
    fun aGrantWithoutACallerOrTargetIsIgnored() {
        val broken = ExternalEffectGrant.decode(
            org.json.JSONObject().put("callerPackage", "").put("capability", "FILE_DELETE").put("target", "")
        )
        assertNull(broken)
        val gate = guard(listOfNotNull(broken))
        assertNotNull(gate.checkTool("delete_file", mapOf("path" to "/sdcard/Download/a.txt")))
    }
}
