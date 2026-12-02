package com.omnidev.workspace.data.auth

import org.junit.Assert.*
import org.junit.Test

class GoogleEditorPolicyTest {
    @Test fun scopesAreDistinctAndRejectForeignPermissions() {
        for (service in GoogleEditorService.entries) {
            val scopes = listOf(service.scope, GoogleEditorPolicy.EMAIL_SCOPE)
            assertTrue(GoogleEditorPolicy.acceptScopes(service, scopes))
            assertFalse(GoogleEditorPolicy.acceptScopes(service, listOf(service.scope)))
            for (other in GoogleEditorService.entries.filter { it != service }) {
                assertFalse(GoogleEditorPolicy.acceptScopes(service, scopes + other.scope))
            }
            assertFalse(GoogleEditorPolicy.acceptScopes(service, scopes + "https://www.googleapis.com/auth/drive.readonly"))
        }
    }

    @Test fun exactResourceIdsNotUrlsOrPathExpressions() {
        assertTrue(GoogleEditorPolicy.resourceId("1_abc-DEf"))
        assertFalse(GoogleEditorPolicy.resourceId("../x"))
        assertFalse(GoogleEditorPolicy.resourceId("https://docs.google.com/document/d/x"))
    }

    @Test fun onlyBoundedExplicitCellRangesAndTabIsQuoted() {
        assertEquals("A1:B2", GoogleEditorPolicy.range("a1:b2", null))
        assertEquals("'Sam''s data'!C2", GoogleEditorPolicy.range("c2", "Sam's data"))
        assertEquals("A1:T10", GoogleEditorPolicy.range("A1:T10", null))
        listOf("A:A", "A1:Z100000", "A2:A1", "A0", "A1:A", "'Other'!A1").forEach {
            assertNull(GoogleEditorPolicy.range(it, null))
        }
        assertNull(GoogleEditorPolicy.range("A1", "x\ny"))
    }
}
