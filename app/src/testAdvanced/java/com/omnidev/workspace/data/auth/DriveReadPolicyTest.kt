package com.omnidev.workspace.data.auth

import org.junit.Assert.*
import org.junit.Test

class DriveReadPolicyTest {
    @Test fun scopeMustBeReadOnlyAndAccountBoundWithoutGmail() {
        val scopes = listOf(DriveReadPolicy.READ_SCOPE, DriveReadPolicy.EMAIL_SCOPE)
        assertTrue(DriveReadPolicy.acceptScopes(scopes))
        assertFalse(DriveReadPolicy.acceptScopes(listOf(DriveReadPolicy.READ_SCOPE)))
        assertFalse(DriveReadPolicy.acceptScopes(scopes + "https://www.googleapis.com/auth/gmail.send"))
        assertFalse(DriveReadPolicy.acceptScopes(scopes + "https://www.googleapis.com/auth/drive"))
    }

    @Test fun treatsFilenameAsLiteralAndRejectsEmptyOrMultilineInput() {
        assertEquals("trashed = false and name contains 'Sam\\'s \\\\ report'",
            DriveReadPolicy.query("Sam's \\ report"))
        assertNull(DriveReadPolicy.query(""))
        assertNull(DriveReadPolicy.query("report\ncontracts"))
        assertNull(DriveReadPolicy.query("a".repeat(257)))
    }

    @Test fun acceptsDriveIdsNotUrlsPathsOrTraversal() {
        assertTrue(DriveReadPolicy.acceptId("abc-123_Z"))
        assertFalse(DriveReadPolicy.acceptId("../123"))
        assertFalse(DriveReadPolicy.acceptId("https://drive.google.com/file/d/123"))
        assertFalse(DriveReadPolicy.acceptId("abc%2f123"))
    }

    @Test fun onlyTextAndDocsCanBeReadAsText() {
        assertEquals("media", DriveReadPolicy.mode("text/plain"))
        assertEquals("export", DriveReadPolicy.mode("application/vnd.google-apps.document"))
        assertNull(DriveReadPolicy.mode("application/pdf"))
        assertNull(DriveReadPolicy.mode("application/vnd.google-apps.shortcut"))
        assertNull(DriveReadPolicy.mode("application/vnd.google-apps.folder"))
    }
}
