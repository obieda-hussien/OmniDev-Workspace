package com.omnidev.workspace.ui.settings

import com.omnidev.workspace.data.auth.GmailAccess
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
}
