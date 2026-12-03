package com.omnidev.workspace.data.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ContactsCreatePolicyTest {
    private val args = mapOf("action" to "create_contact", "account" to "Owner@Example.com",
        "name" to "Jane Doe", "email" to "Jane@Example.net")
    private val draft get() = checkNotNull(ContactsCreatePolicy.create(args))

    @Test fun strictInputAndNormalizedPayload() {
        assertNull(ContactsCreatePolicy.create(args + ("phone" to "555")))
        assertNull(ContactsCreatePolicy.create(args + ("name" to "Jane\nDoe")))
        assertNull(ContactsCreatePolicy.create(args + ("email" to "one@x.net,two@x.net")))
        assertEquals("owner@example.com", draft.account)
        assertEquals("jane@example.net", draft.email)
        val body = ContactsCreatePolicy.payload(draft)
        assertEquals(setOf("names", "emailAddresses"), body.keys().asSequence().toSet())
        assertEquals("Jane Doe", body.getJSONArray("names").getJSONObject(0).getString("givenName"))
    }

    @Test fun exactDuplicateAndIncompleteSearchFailClosed() {
        assertFalse(ContactsCreatePolicy.clearToCreate(JSONObject("""{"results":[{"person":{"emailAddresses":[{"value":"JANE@EXAMPLE.NET"}]}}]}"""), draft))
        assertTrue(ContactsCreatePolicy.clearToCreate(JSONObject("""{"results":[{"person":{"emailAddresses":[{"value":"other@example.net"}]}}]}"""), draft))
        assertFalse(ContactsCreatePolicy.clearToCreate(JSONObject("""{"results":[{}]}"""), draft))
        assertFalse(ContactsCreatePolicy.clearToCreate(JSONObject().put("results", "bad"), draft))
        assertFalse(ContactsCreatePolicy.clearToCreate(JSONObject().put("results", org.json.JSONArray(List(30) {
            JSONObject("""{"person":{"emailAddresses":[]}}""")
        })), draft))
    }

    @Test fun verifiesExactReceipt() {
        val receipt = JSONObject("""{"resourceName":"people/c121","names":[{"givenName":"Jane Doe"}],"emailAddresses":[{"value":"jane@example.net"}]}""")
        assertTrue(ContactsCreatePolicy.confirmed(receipt, draft))
        receipt.getJSONArray("emailAddresses").getJSONObject(0).put("value", "other@example.net")
        assertFalse(ContactsCreatePolicy.confirmed(receipt, draft))
    }

    @Test fun refusesMissingApprovalAndDoesNotRetryUnknown() = runBlocking {
        var sends = 0
        suspend fun send() : ContactsCreateOutcome {
            sends++
            return ContactsCreateOutcome.UNVERIFIED
        }
        assertEquals(ContactsCreateOutcome.NOT_APPROVED,
            ContactsTool.approveAndCreate(draft, approve = { false }, send = ::send))
        assertEquals(0, sends)
        assertEquals(ContactsCreateOutcome.UNVERIFIED,
            ContactsTool.approveAndCreate(draft, approve = { true }, send = ::send))
        assertEquals(1, sends)
    }
}
