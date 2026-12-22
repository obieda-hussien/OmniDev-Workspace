package com.omnidev.workspace.data.ipc

import com.omnidev.workspace.data.tools.DeleteFileEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalApprovalStoreTest {
    private var snapshot: String? = null
    private fun store() = ExternalApprovalStore({ snapshot }, { snapshot = it })
    private val effect = requireNotNull(DeleteFileEffect.named("/workspace/a.txt"))
    private val grant = ExternalEffectGrant("com.example.connected", effect)
    private val refusal = ExternalRefusal(1000L, grant.callerPackage, "Example", "delete_file", effect)

    @Test fun exactRefusalRoundTripsAndDuplicatesAreReplaced() {
        store().addRefusal(refusal)
        store().addRefusal(refusal.copy(atMs = 2000L))
        assertEquals(listOf(refusal.copy(atMs = 2000L)), store().refusals())
    }

    @Test fun storedExactGrantSurvivesRestartAndCanBeRemoved() {
        store().addGrant(grant)
        assertEquals(listOf(grant), store().grants())
        store().removeGrant(grant)
        assertTrue(store().grants().isEmpty())
    }

    @Test fun clearingQuestionsLeavesGrantsAlone() {
        store().addGrant(grant)
        store().addRefusal(refusal)
        store().clearRefusals()
        assertTrue(store().refusals().isEmpty())
        assertEquals(listOf(grant), store().grants())
    }

    @Test fun legacyDisplayTargetsAndCorruptSnapshotsGrantNothing() {
        snapshot = """{"grants":[{"callerPackage":"com.example.connected","capability":"FILE_DELETE","target":"/workspace/a.txt"}],"refusals":[{"package":"com.example.connected","capability":"FILE_DELETE","step":"delete something","target":"/workspace/a.txt"}]}"""
        assertTrue(store().grants().isEmpty())
        assertTrue(store().refusals().isEmpty())
        snapshot = "{not json"
        assertTrue(store().grants().isEmpty())
    }
}
