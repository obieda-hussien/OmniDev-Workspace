package com.omnidev.workspace.data.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GoogleChatSendPolicyTest {
    private val target = "spaces/AA-A_0"
    private val space = JSONObject("""{"name":"spaces/AA-A_0","displayName":"Release Ops","spaceType":"SPACE"}""")

    @Test fun exactNamedDestinationOnly() {
        assertEquals("Release Ops", GoogleChatSendPolicy.namedSpace(space, target))
        assertNull(GoogleChatSendPolicy.namedSpace(space, "spaces/wrong"))
        assertNull(GoogleChatSendPolicy.namedSpace(space.put("spaceType", "DIRECT_MESSAGE"), target))
        assertNull(GoogleChatSendPolicy.spaceId("spaces/AA/other"))
        assertNull(GoogleChatSendPolicy.spaceId("https://chat.google.com/room/AA"))
        assertEquals("AA-A_0", GoogleChatSendPolicy.spaceId(target))
        assertEquals("/v1/spaces/AA-A_0/messages", GoogleChatSendPolicy.messageUrl(target).encodedPath)
    }

    @Test fun bodyNeverIncludesMentionsOrBindingData() {
        assertNull(GoogleChatSendPolicy.text("<users/all>"))
        assertNull(GoogleChatSendPolicy.text("A\u202eB"))
        assertNull(GoogleChatSendPolicy.text("first\nsecond"))
        assertEquals("Hello Team", GoogleChatSendPolicy.body("Hello Team").getString("text"))
        assertEquals(1, GoogleChatSendPolicy.body("Hello Team").length())
    }

    @Test fun receiptMustMatchExactDestinationAndEcho() {
        fun receipt(name: String, text: String) = JSONObject().put("name", name).put("text", text)
        assertEquals("spaces/AA-A_0/messages/m1.m1", GoogleChatSendPolicy.receipt(
            receipt("spaces/AA-A_0/messages/m1.m1", "yes"), target, "yes"))
        assertNull(GoogleChatSendPolicy.receipt(receipt("spaces/OTHER/messages/m1", "yes"), target, "yes"))
        assertNull(GoogleChatSendPolicy.receipt(receipt("spaces/AA-A_0/messages/m1.m1", "no"), target, "yes"))
    }

    @Test fun approvalFailureDoesNotSendAndUnknownDoesNotRetry() = runBlocking {
        var sends = 0
        suspend fun send(g: String?, approval: Boolean): GoogleChatSendPolicy.Outcome =
            GoogleChatSendPolicy.execute({ g }, { "Release Ops" }, { approval }) { _, _ ->
                sends++
                error("indeterminate")
            }
        assertEquals(GoogleChatSendPolicy.Outcome.PermissionRequired, send(null, true))
        assertEquals(GoogleChatSendPolicy.Outcome.NotApproved, send("generation", false))
        assertEquals(0, sends)
        assertEquals(GoogleChatSendPolicy.Outcome.Unverified, send("generation", true))
        assertEquals(1, sends)
    }
}
