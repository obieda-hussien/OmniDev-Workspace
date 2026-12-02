package com.omnidev.workspace.data.tools

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GmailReplyHeadersTest {
    @Test fun usesReplyToAndPreservesTheOriginalThreadHeaders() {
        val reply = GmailReplyHeaders.from(message(
            "From" to "Original <original@example.com>",
            "Reply-To" to "Support <support@example.com>",
            "Subject" to "Status",
            "Message-ID" to "<message@example.com>",
            "References" to "<parent@example.com>"
        ))!!
        assertEquals("support@example.com", reply.to)
        assertEquals("Status", reply.subject)
        assertEquals("thread-1", reply.thread)
        assertEquals("<message@example.com>", reply.parent)
        assertEquals("<parent@example.com> <message@example.com>", reply.references)
    }

    @Test fun rejectsDuplicateOrInjectedRecipientsAndMissingParentIds() {
        assertNull(GmailReplyHeaders.from(message("From" to "hello@example.com")))
        assertNull(GmailReplyHeaders.from(message("From" to "hello@example.com", "Message-ID" to "<a@example.com>",
            "Reply-To" to "hi@example.com\r\nBcc: hidden@example.com")))
        assertNull(GmailReplyHeaders.from(message("From" to "a@example.com", "From" to "b@example.com",
            "Message-ID" to "<message@example.com>")))
    }

    private fun message(vararg fields: Pair<String, String>): JSONObject {
        val headers = JSONArray()
        fields.forEach { (name, value) -> headers.put(JSONObject().put("name", name).put("value", value)) }
        return JSONObject().put("threadId", "thread-1").put("payload", JSONObject().put("headers", headers))
    }
}
