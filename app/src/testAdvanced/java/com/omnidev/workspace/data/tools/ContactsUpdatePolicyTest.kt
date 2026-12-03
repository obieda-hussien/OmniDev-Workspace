package com.omnidev.workspace.data.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ContactsUpdatePolicyTest {
    private val id = "people/c12"
    private val args = mapOf("action" to "update_contact", "resource_name" to id, "account" to "owner@example.com",
        "name" to "New Name", "email" to "New@example.com")
    private val update get() = checkNotNull(ContactsUpdatePolicy.parse(args))
    private fun person() = JSONObject("""{"resourceName":"people/c12","metadata":{"sources":[{"type":"CONTACT","id":"12","etag":"old-v1"}]},"names":[{"givenName":"Old","familyName":"Name","displayName":"Old Name"}],"emailAddresses":[{"value":"old@example.com"}]}""")

    @Test fun scopesPatchToChosenContactAndExactSourceVersion() {
        assertNull(ContactsUpdatePolicy.parse(args + ("resource_name" to "https://attacker.invalid")))
        assertNull(ContactsUpdatePolicy.parse(args + ("delete" to "true")))
        val original = checkNotNull(ContactsUpdatePolicy.snapshot(person(), id))
        val request = ContactsUpdatePolicy.payload(update, original)
        assertEquals(setOf("resourceName", "metadata", "names", "emailAddresses"), request.keys().asSequence().toSet())
        val source = request.getJSONObject("metadata").getJSONArray("sources").getJSONObject(0)
        assertEquals("old-v1", source.getString("etag"))
        assertEquals("12", source.getString("id"))
        val endpoint = ContactsUpdatePolicy.updateUrl(id)
        assertEquals("/v1/people/c12:updateContact", endpoint.encodedPath)
        assertEquals("names,emailAddresses", endpoint.queryParameter("updatePersonFields"))
    }

    @Test fun doesNotReplaceMultipleAddressesOrLinkedProfiles() {
        val record = person()
        record.getJSONArray("emailAddresses").put(JSONObject().put("value", "other@example.com"))
        assertNull(ContactsUpdatePolicy.snapshot(record, id))
        val linked = person()
        linked.getJSONObject("metadata").getJSONArray("sources").put(JSONObject().put("type", "PROFILE"))
        assertNull(ContactsUpdatePolicy.snapshot(linked, id))
        val stale = person()
        stale.getJSONObject("metadata").getJSONArray("sources").getJSONObject(0).remove("etag")
        assertNull(ContactsUpdatePolicy.snapshot(stale, id))
    }

    @Test fun approvalShowsOldAndNewAndRefusalNeverDispatches() = runBlocking {
        var dispatches = 0
        val before = checkNotNull(ContactsUpdatePolicy.snapshot(person(), id))
        val result = ContactsTool.approveAndUpdate(update, before, approve = { preview ->
            assertTrue(preview.contains("old@example.com"))
            assertTrue(preview.contains("new@example.com"))
            assertTrue(preview.contains("people/c12"))
            false
        }, send = { dispatches++; ContactsCreateOutcome.UNVERIFIED })
        assertEquals(ContactsCreateOutcome.NOT_APPROVED, result)
        assertEquals(0, dispatches)
    }

    @Test fun requiresExactReturnedChangeAndSameContactSource() {
        val original = checkNotNull(ContactsUpdatePolicy.snapshot(person(), id))
        val changed = ContactsUpdatePolicy.payload(update, original)
        changed.getJSONObject("metadata").getJSONArray("sources").getJSONObject(0).put("etag", "new-v2")
        assertTrue(ContactsUpdatePolicy.confirmed(changed, update, original))
        changed.getJSONObject("metadata").getJSONArray("sources").getJSONObject(0).put("id", "different")
        assertFalse(ContactsUpdatePolicy.confirmed(changed, update, original))
    }
}
