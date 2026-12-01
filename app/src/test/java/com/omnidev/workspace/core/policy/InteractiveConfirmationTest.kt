package com.omnidev.workspace.core.policy

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class InteractiveConfirmationTest {
    @Test fun irreversibleActionsWaitForTheirOwnApproval() = runTest {
        val gate = InteractiveConfirmation()
        gate.setHostActive(true)
        for (kind in listOf(ConfirmationKind.SHIZUKU_COMMAND, ConfirmationKind.ANDROID_INTENT,
            ConfirmationKind.CONNECTED_APP_ACTION, ConfirmationKind.GOD_MODE_FILE_DELETE)) {
            val result = async(start = CoroutineStart.UNDISPATCHED) { gate.await(kind, "test target") }
            val request = checkNotNull(gate.request.value)
            assertFalse(result.isCompleted)
            assertFalse(gate.await(kind, "another target"))
            gate.resolve(request, true)
            assertTrue(result.await())
            val next = async(start = CoroutineStart.UNDISPATCHED) { gate.await(kind, "next target") }
            gate.resolve(request, true)
            assertFalse(next.isCompleted)
            gate.resolve(checkNotNull(gate.request.value), false)
            assertFalse(next.await())
        }
    }

    @Test fun closingTheHostInvalidatesAnApprovalBeforeDispatch() = runTest {
        val gate = InteractiveConfirmation()
        gate.setHostActive(true)
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            gate.await(ConfirmationKind.ANDROID_INTENT, "test target")
        }
        gate.resolve(checkNotNull(gate.request.value), true)
        gate.setHostActive(false)
        gate.setHostActive(true)
        assertFalse(pending.await())
    }

    @Test fun uninitializedTierDeniesWithoutRecordingApprovalContent() = runTest {
        val kind = ConfirmationKind.GOD_MODE_FILE_PATCH
        val gate = DefaultFallbackTierPolicy.confirmationGate(ConfirmationGate { _, _, _ ->
            error("An uninitialized tier must deny without invoking the UI")
        })
        assertFalse(gate.request(kind, "private fixture target", "+ private fixture content"))
        val event = OmniAuditLog.snapshot().last { it.tier == "UNINITIALIZED" && it.kind == kind }
        assertEquals("[UNINITIALIZED TIER — DENIED]", event.preview)
        assertNull(event.diffContent)
    }

    @Test fun absentHostBackgroundingAndTimeoutDeny() = runTest {
        val gate = InteractiveConfirmation()
        val kind = ConfirmationKind.GOD_MODE_FILE_DELETE
        assertFalse(gate.await(kind, "test target"))
        gate.setHostActive(true)
        val result = async(start = CoroutineStart.UNDISPATCHED) { gate.await(kind, "test target") }
        gate.setHostActive(false)
        assertFalse(result.await())
        gate.setHostActive(true)
        assertFalse(gate.await(kind, "test target"))
        assertNull(gate.request.value)
    }
}
