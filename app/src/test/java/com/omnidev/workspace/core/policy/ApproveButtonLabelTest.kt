package com.omnidev.workspace.core.policy

import org.junit.Assert.assertEquals
import org.junit.Test

class ApproveButtonLabelTest {

    @Test
    fun `a connected-app action never promises a single call`() {
        // The button used to read "Approve once" while the tool remembered the approval for the
        // whole session. The word is the promise, so this is the assertion that keeps it honest.
        assertEquals("Approve", approveButtonLabel(ConfirmationKind.CONNECTED_APP_ACTION))
    }

    @Test
    fun `every other kind keeps the single-call wording`() {
        ConfirmationKind.values()
            .filter { it != ConfirmationKind.CONNECTED_APP_ACTION }
            .forEach { kind ->
                assertEquals("Approve once", approveButtonLabel(kind))
            }
    }
}
