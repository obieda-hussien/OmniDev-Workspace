package com.omnidev.workspace.data.autopilot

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

class WakeScopeGateTest {
    @Test fun pathWithOverlappingWordsDoesNotDispatch() {
        val history = mutableListOf<String>()
        val gate = WakeScopeGate(WakeScope.of("Delete /workspace/archive/report.txt"), history::add)
        val dispatched = mutableListOf<String>()
        fun dispatch(path: String) = RestrictedEffects.atDelete(requireNotNull(DeleteFileEffect.named(path)), gate::authorizeDelete) {
            dispatched += path
            ToolExecutionResult("Deleted")
        }
        assertTrue(dispatch("/workspace/report/archive.txt").isError)
        assertTrue(dispatched.isEmpty())
        assertTrue(history.single().startsWith("Refused:"))
        assertFalse(dispatch("/workspace/archive/report.txt").isError)
        assertEquals(listOf("/workspace/archive/report.txt"), dispatched)
        assertTrue(history.last().contains("names this exact file"))
    }

    @Test fun noTypedEffectCanBeApprovedFromDisplayText() = runBlocking {
        val gate = WakeScopeGate(WakeScope.of("Delete /workspace/report.txt")) {}
        assertFalse(gate.request(ConfirmationKind.GOD_MODE_FILE_DELETE, "Delete /workspace/report.txt", null))
        assertNotNull(gate.checkTool("unregistered_operation", emptyMap()))
        assertNotNull(gate.checkTool("delete_file", mapOf("path" to "/workspace/report.txt")))
        assertNull(gate.checkTool("read_file_lines", emptyMap()))
    }
}
