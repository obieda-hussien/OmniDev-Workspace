package com.omnidev.workspace.data.auth

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GmailTrashPolicyTest {
    private val id = "message_12"
    private fun sample(trashed: Boolean, history: String = "12") = JSONObject().put("id", id)
        .put("historyId", history).put("internalDate", "1640995200000")
        .put("labelIds", org.json.JSONArray().put(if (trashed) "TRASH" else "INBOX"))
        .put("payload", JSONObject().put("Subject", "never show me"))

    @Test fun accountPermissionsAreDistinctAndGoogleTokenScopeIsMinimum() {
        assertNotEquals(GmailTrashPolicy.Operation.TRASH.grant, GmailTrashPolicy.Operation.RESTORE.grant)
        assertEquals(setOf(GmailTrashPolicy.MODIFY), GmailTrashPolicy.oauthScopes(
            setOf(GmailTrashPolicy.Operation.TRASH.grant, GmailTrashPolicy.Operation.RESTORE.grant)))
        assertFalse(GmailTrashPolicy.acceptMutationScopes(listOf(GmailTrashPolicy.MODIFY, "email", "https://mail.google.com/")))
        assertTrue(GmailTrashPolicy.acceptMutationScopes(listOf(GmailTrashPolicy.MODIFY, "email")))
        assertNull(GmailTrashPolicy.snapshot("other", sample(false)))
    }

    @Test fun missingApprovalOrChangedHistoryNeverDispatches() = runBlocking {
        val operation = GmailTrashPolicy.Operation.TRASH
        var sends = 0
        val denied = GmailTrashPolicy.perform(operation, id, { sample(false) }, { false }, { sends++ })
        assertEquals(GmailTrashPolicy.Outcome.NOT_APPROVED, denied)
        var reads = 0
        val changed = GmailTrashPolicy.perform(operation, id, { sample(false, (++reads).toString()) },
            { it.contains(id) && !it.contains("never show me") }, { sends++ })
        assertEquals(GmailTrashPolicy.Outcome.STATE_CHANGED, changed)
        assertEquals(0, sends)
    }

    @Test fun ambiguityChecksFinalStateWithoutRepeatingPost() = runBlocking {
        var sends = 0
        val operation = GmailTrashPolicy.Operation.RESTORE
        val verified = GmailTrashPolicy.perform(operation, id, { sample(sends == 0, if (sends == 0) "12" else "13") }, { true }) {
            sends++
            throw java.io.IOException()
        }
        assertEquals(GmailTrashPolicy.Outcome.CONFIRMED, verified)
        assertEquals(1, sends)
        val unknown = GmailTrashPolicy.perform(operation, id, { sample(true) }, { true }) { sends++ }
        assertEquals(GmailTrashPolicy.Outcome.UNVERIFIED, unknown)
        assertEquals(2, sends)
        val stale = GmailTrashPolicy.perform(operation, id, { sample(sends == 2) }, { true }) { sends++ }
        assertEquals(GmailTrashPolicy.Outcome.UNVERIFIED, stale)
        assertEquals(3, sends)
    }

    @Test fun alreadyAtDesiredStateDoesNotPromptOrDispatch() = runBlocking {
        val result = GmailTrashPolicy.perform(GmailTrashPolicy.Operation.TRASH, id, { sample(true) },
            { fail("No approval needed for a no-op"); false }, { fail("Must not dispatch") })
        assertEquals(GmailTrashPolicy.Outcome.ALREADY, result)
    }
}
