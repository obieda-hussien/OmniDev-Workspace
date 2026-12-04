package com.omnidev.workspace.data.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutofillHandoffMessageTest {
    @Test
    fun handoffIsNotVerificationOrAVaultLookup() {
        val text = AutofillHandoffMessage.waitingForBrowserUser(notificationPosted = true)
        assertTrue(text.startsWith("USER_ACTION_REQUIRED:"))
        assertTrue(text.contains("No saved credentials were checked or entered"))
        assertTrue(text.contains("sign-in is not verified"))
        assertTrue(text.contains("regular tab"))
        assertTrue(text.contains("Do not switch a private tab automatically"))
        assertFalse(text.contains("could not be posted"))
    }

    @Test
    fun unavailableNotificationStillGivesAUsableHandoff() {
        val text = AutofillHandoffMessage.waitingForBrowserUser(notificationPosted = false)
        assertTrue(text.contains("Open Browser Viewer manually"))
        assertTrue(text.startsWith("USER_ACTION_REQUIRED:"))
    }
}
