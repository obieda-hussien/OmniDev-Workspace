package com.omnidev.workspace.data.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FormsDraftPolicyTest {
    @Test fun exactIntentUsesExplicitUnpublishedAndTitleOnly() {
        assertTrue(FormsDraftPolicy.createUrl.toString().endsWith("/v1/forms?unpublished=true"))
        assertEquals("Example form", FormsDraftPolicy.body("Example form").getJSONObject("info").getString("title"))
        assertEquals(setOf("info"), FormsDraftPolicy.body("Example form").keys().asSequence().toSet())
        assertNull(FormsDraftPolicy.title("A\nFake line"))
        assertNull(FormsDraftPolicy.title("hidden\u202e"))
        assertNull(FormsDraftPolicy.title(" leading whitespace"))
    }

    @Test fun publishedMissingOrStringStatesAreNotDraftProof() {
        assertTrue(FormsDraftPolicy.verified(receipt(false, false), "id", "Example"))
        assertFalse(FormsDraftPolicy.verified(receipt(true, false), "id", "Example"))
        assertFalse(FormsDraftPolicy.verified(receipt(false, true), "id", "Example"))
        assertFalse(FormsDraftPolicy.verified(receipt("false", "false"), "id", "Example"))
        assertFalse(FormsDraftPolicy.verified(receipt(false, false), "wrong", "Example"))
        assertFalse(FormsDraftPolicy.verified(receipt(false, false), "id", "Wrong"))
        assertFalse(FormsDraftPolicy.verified(JSONObject("""{"formId":"id","info":{"title":"Example"}}"""), "id", "Example"))
    }

    @Test fun deniedConfirmationAndAbsentGrantNeverDispatch() = runBlocking {
        var calls = 0
        val denied = FormsDraftPolicy.execute({ "generation" }, { false }) { calls++; "id" }
        assertEquals(FormsDraftPolicy.Outcome.NotApproved, denied)
        val absent = FormsDraftPolicy.execute({ null }, { fail("No preview for absent grant"); true }) {
            calls++; "id"
        }
        assertEquals(FormsDraftPolicy.Outcome.PermissionRequired, absent)
        assertEquals(0, calls)
    }

    @Test fun unverifiedOutcomeNeverRetriesAndKeepsExactGeneration() = runBlocking {
        var calls = 0
        val result = FormsDraftPolicy.execute({ "known-generation" }, { true }) { generation ->
            assertEquals("known-generation", generation)
            calls++
            throw java.io.IOException()
        }
        assertEquals(FormsDraftPolicy.Outcome.Unverified, result)
        assertEquals(1, calls)
    }

    @Test fun omittedCreateStateRequiresExactSafeReadback() {
        val initial = JSONObject("""{"formId":"id","info":{"title":"Example"}}""")
        assertEquals("id", FormsDraftPolicy.createdId(initial, "Example"))
        assertTrue(FormsDraftPolicy.needsReadback(initial))
        assertFalse(FormsDraftPolicy.needsReadback(receipt(true, false)))
        assertNull(FormsDraftPolicy.createdId(receipt(false, false), "Wrong"))
    }

    private fun receipt(published: Any, receiving: Any) = JSONObject()
        .put("formId", "id").put("info", JSONObject().put("title", "Example"))
        .put("publishSettings", JSONObject().put("publishState", JSONObject()
            .put("isPublished", published).put("isAcceptingResponses", receiving)))
}
