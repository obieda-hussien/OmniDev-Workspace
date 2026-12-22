package com.omnidev.workspace.data.ipc

import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.data.tools.DeleteFileEffect
import com.omnidev.workspace.data.tools.RestrictedEffects
import com.omnidev.workspace.data.tools.ToolExecutionResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalEffectGuardTest {
    private val caller = "com.example.connected"
    private val exact = effect("/workspace/approved.txt")
    private val dispatched = mutableListOf<String>()
    private val refusals = mutableListOf<ExternalRefusal>()
    private val history = mutableListOf<String>()
    private fun guard(grants: () -> List<ExternalEffectGrant> = { emptyList() }) =
        ExternalEffectGuard(caller, "Example", grants, history::add, refusals::add)

    @Test fun unreviewedOperationDoesNotReachTheDispatcherOrBecomeApprovable() {
        val gate = guard()
        val unknown = "future_operation"
        if (gate.checkTool(unknown, emptyMap()) == null) dispatched += unknown
        assertTrue(dispatched.isEmpty())
        assertEquals(unknown, refusals.single().operation)
        assertNull(refusals.single().effect)
        assertNull(gate.checkTool("read_file_lines", emptyMap()))
        assertNotNull(gate.checkTool("delete_file", mapOf("filePath" to "relative.txt")))
    }

    @Test fun missingGrantRefusesBeforeFakeEffectDispatch() {
        assertTrue(delete(guard(), exact).isError)
        assertTrue(dispatched.isEmpty())
        assertEquals(exact, refusals.single().effect)
    }

    @Test fun sameRunDeniesNextMatchingStepAfterGrantIsRevoked() {
        var payload: String? = null
        val store = ExternalApprovalStore({ payload }, { payload = it })
        val grant = ExternalEffectGrant(caller, exact)
        store.addGrant(grant)
        val gate = guard(store::grants)

        assertFalse(delete(gate, exact).isError)
        store.removeGrant(grant)
        assertTrue(delete(gate, exact).isError)
        assertEquals(listOf(exact.path), dispatched)
        assertTrue(history.first().contains("exact owner grant"))
        assertTrue(history.last().contains("no current exact owner grant"))
    }

    @Test fun sameValueFromAnotherCallerOrDifferentValueFromSameCallerIsDenied() {
        val gate = guard { listOf(ExternalEffectGrant(caller, exact), ExternalEffectGrant("com.example.other", effect("/workspace/other.txt"))) }
        assertTrue(delete(gate, effect("/workspace/other.txt")).isError)
        assertTrue(delete(gate, effect("/workspace/approved.txt.bak")).isError)
        assertTrue(dispatched.isEmpty())
    }

    @Test fun legacyInteractivePreviewDoesNotGrantAnEffectEvenWithAnExactGrant() = runBlocking {
        val gate = guard { listOf(ExternalEffectGrant(caller, exact)) }
        assertFalse(gate.request(ConfirmationKind.GOD_MODE_FILE_DELETE, exact.path, null))
        assertNull(refusals.single().effect)
    }

    private fun delete(gate: ExternalEffectGuard, effect: DeleteFileEffect) =
        RestrictedEffects.atDelete(effect, gate::authorizeDelete) {
            dispatched += effect.path
            ToolExecutionResult("Deleted")
        }

    private fun effect(path: String) = requireNotNull(DeleteFileEffect.named(path))
}
