package com.omnidev.workspace.data.tools

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsReadPolicyTest {
    private val args = mapOf("action" to "search_contacts", "account" to " Owner@example.com ", "query" to "علي حسن")

    @Test fun acceptsOnlyExplicitBoundedSearch() {
        assertEquals("owner@example.com", ContactsReadPolicy.search(args)?.account)
        assertEquals("علي حسن", ContactsReadPolicy.search(args)?.query)
        for (extra in listOf("url", "page_token", "phone_numbers", "fields")) {
            assertNull(ContactsReadPolicy.search(args + (extra to "unexpected")))
        }
        for (query in listOf("", " ", "x", "x".repeat(81), "line\nquote", "right\u202Eleft")) {
            assertNull(ContactsReadPolicy.search(args + ("query" to query)))
        }
        assertNull(ContactsReadPolicy.search(args - "account"))
        assertNull(ContactsReadPolicy.search(args + ("action" to "create_contact")))
    }

    @Test fun fixedPeopleEndpointDoesNotInterpretQueryAsAParameter() {
        val query = "Mariam & readMask=phoneNumbers"
        val url = ContactsReadPolicy.searchUrl(query).toHttpUrl()
        assertEquals("people.googleapis.com", url.host)
        assertEquals("/v1/people:searchContacts", url.encodedPath)
        assertEquals(query, url.queryParameter("query"))
        assertEquals("names,emailAddresses", url.queryParameter("readMask"))
        assertEquals("READ_SOURCE_TYPE_CONTACT", url.queryParameter("sources"))
        assertEquals("5", url.queryParameter("pageSize"))
        assertEquals("", ContactsReadPolicy.searchUrl("").toHttpUrl().queryParameter("query"))
    }

    @Test fun excludesUnexpectedFieldsAndBoundsResults() {
        val results = JSONArray()
        for (i in 1..6) {
            val person = JSONObject().put("resourceName", "hidden resource")
                .put("names", JSONArray().put(JSONObject().put("displayName", "Fixture $i")))
                .put("phoneNumbers", JSONArray().put("hidden phone"))
                .put("biographies", JSONArray().put("hidden note"))
                .put("emailAddresses", JSONArray()
                    .put(JSONObject().put("value", "alternate@example.com"))
                    .put(JSONObject().put("value", "primary$i@example.com")
                        .put("metadata", JSONObject().put("primary", true))))
            results.put(JSONObject().put("person", person))
        }
        val output = ContactsReadPolicy.render(JSONObject().put("results", results))
        assertTrue(output.contains("Fixture 5"))
        assertTrue(output.contains("primary5@example.com"))
        for (value in listOf("Fixture 6", "alternate@example.com", "hidden resource", "hidden phone", "hidden note")) {
            assertFalse(output.contains(value))
        }
    }
    @Test fun doesNotCoerceStructuredFieldsOrChangeContactAddressCase() {
        val person = JSONObject()
            .put("names", JSONArray().put(JSONObject()
                .put("displayName", JSONObject().put("privateNote", "omit"))))
            .put("emailAddresses", JSONArray().put(JSONObject().put("value", "CaseSensitive@Example.com")))
        val response = JSONObject().put("results", JSONArray().put(JSONObject().put("person", person)))
        val output = ContactsReadPolicy.render(response)
        assertTrue(output.contains("CaseSensitive@Example.com"))
        assertFalse(output.contains("privateNote"))
    }
}
