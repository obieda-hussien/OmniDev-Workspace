package com.omnidev.workspace.ui.settings

import com.omnidev.workspace.data.auth.GmailAccess
import com.omnidev.workspace.data.auth.GmailTrashPolicy
import org.junit.Assert.*
import org.junit.Test

class GmailConsentSelectionTest {
    @Test fun restoresOnlyTheOriginalAccountAndSelectedPermissions() {
        val email = "user@example.com"
        assertEquals(email to setOf(GmailAccess.READ), restoreGmailConsentSelection(arrayListOf(email, GmailAccess.READ)))
        assertEquals(email to setOf(GmailAccess.SEND), restoreGmailConsentSelection(arrayListOf(email, GmailAccess.SEND)))
        assertEquals(email to setOf(GmailAccess.READ, GmailAccess.SEND),
            restoreGmailConsentSelection(arrayListOf(email, GmailAccess.SEND, GmailAccess.READ)))
    }

    @Test fun rejectsMissingInvalidOrExpandedSavedSelections() {
        val email = "user@example.com"
        assertNull(restoreGmailConsentSelection(emptyList()))
        assertNull(restoreGmailConsentSelection(listOf(email)))
        assertNull(restoreGmailConsentSelection(listOf("invalid", GmailAccess.READ)))
        assertNull(restoreGmailConsentSelection(listOf(email, GmailAccess.READ, GmailAccess.READ)))
        assertNull(restoreGmailConsentSelection(listOf(email, "https://mail.google.com/")))
        assertNull(restoreGmailConsentSelection(listOf(email, GmailAccess.SEND, "unexpected")))
    }

    @Test fun restoresLocalTrashAndRestoreIndependentlyNotRawModifyScope() {
        val email = "reader@example.com"
        val trash = GmailTrashPolicy.Operation.TRASH.grant
        val restore = GmailTrashPolicy.Operation.RESTORE.grant
        assertEquals(email to setOf(trash), restoreGmailConsentSelection(listOf(email, trash)))
        assertEquals(email to setOf(restore), restoreGmailConsentSelection(listOf(email, restore)))
        assertEquals(email to setOf(GmailAccess.READ, GmailAccess.SEND, trash, restore),
            restoreGmailConsentSelection(listOf(email, GmailAccess.READ, GmailAccess.SEND, trash, restore)))
        assertNull(restoreGmailConsentSelection(listOf(email, GmailTrashPolicy.MODIFY)))
        assertNull(restoreGmailConsentSelection(listOf(email, trash, trash)))
    }
}
