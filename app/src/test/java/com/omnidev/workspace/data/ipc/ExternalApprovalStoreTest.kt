package com.omnidev.workspace.data.ipc

import com.omnidev.workspace.data.autopilot.WakeScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The owner's side of the gateway: a refusal is the question, a grant is the answer, and both
 * survive a restart so the panel can show them and the guard can honour them.
 */
class ExternalApprovalStoreTest {

    private var snapshot: String? = null

    private fun store() = ExternalApprovalStore(
        readSnapshot = { snapshot },
        writeSnapshot = { snapshot = it },
    )

    private val refusal = ExternalRefusal(
        atMs = 1_000L,
        callerPackage = "com.example.connected",
        callerAppName = "Example",
        capability = WakeScope.Capability.FILE_DELETE.name,
        step = "delete_file /sdcard/Download/omni-scope-test/a.txt",
        target = "/sdcard/Download/omni-scope-test/a.txt",
    )

    @Test
    fun aRefusalSurvivesARestartAndIsOfferedToTheOwner() {
        store().addRefusal(refusal)
        val read = store().refusals()
        assertEquals(1, read.size)
        assertEquals("com.example.connected", read.single().callerPackage)
        assertEquals("Example", read.single().callerAppName)
        assertEquals(WakeScope.Capability.FILE_DELETE.name, read.single().capability)
        assertEquals("/sdcard/Download/omni-scope-test/a.txt", read.single().target)
    }

    @Test
    fun theSameQuestionIsAskedOnce() {
        val first = refusal
        val second = refusal.copy(atMs = 2_000L, step = "delete_file /sdcard/Download/omni-scope-test/a.txt")
        store().addRefusal(first)
        store().addRefusal(second)
        assertEquals(1, store().refusals().size)
        assertEquals(2_000L, store().refusals().single().atMs)
    }

    @Test
    fun aGrantIsStoredAndHonouredByTheGuard() {
        val grant = ExternalEffectGrant(
            "com.example.connected",
            WakeScope.Capability.FILE_DELETE,
            "/sdcard/Download/omni-scope-test",
        )
        store().addGrant(grant)
        assertEquals(listOf(grant), store().grants())

        val guard = ExternalEffectGuard(
            callerPackage = "com.example.connected",
            callerAppName = "Example",
            grants = ExternalEffectGrants(store().grants()),
            record = {},
        )
        assertNull(guard.checkTool("delete_file", mapOf("path" to "/sdcard/Download/omni-scope-test/a.txt")))
    }

    @Test
    fun revokingAGrantTakesTheAuthorityBack() {
        val grant = ExternalEffectGrant(
            "com.example.connected",
            WakeScope.Capability.FILE_DELETE,
            "/sdcard/Download/omni-scope-test",
        )
        store().addGrant(grant)
        store().removeGrant(grant)
        assertTrue(store().grants().isEmpty())
    }

    @Test
    fun clearingTheQuestionsLeavesTheGrantsAlone() {
        val grant = ExternalEffectGrant(
            "com.example.connected",
            WakeScope.Capability.FILE_DELETE,
            "/sdcard/Download/omni-scope-test",
        )
        store().addGrant(grant)
        store().addRefusal(refusal)
        store().clearRefusals()
        assertTrue(store().refusals().isEmpty())
        assertEquals(listOf(grant), store().grants())
    }

    @Test
    fun aBrokenFileIsNotAFreeGrant() {
        snapshot = "{not json"
        assertTrue(store().grants().isEmpty())
        assertTrue(store().refusals().isEmpty())
    }

    @Test
    fun aGrantWithNoCallerIsIgnoredOnRead() {
        snapshot = "{\"grants\":[{\"callerPackage\":\"\",\"capability\":\"FILE_DELETE\",\"target\":\"x\"}]," +
            "\"refusals\":[]}"
        assertTrue(store().grants().isEmpty())
    }
}
