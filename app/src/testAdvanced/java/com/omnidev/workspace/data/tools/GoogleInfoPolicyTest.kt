package com.omnidev.workspace.data.tools

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GoogleInfoPolicyTest {
    @Test fun formCannotRedirectToAUserSuppliedUrl() {
        assertNull(GoogleInfoPolicy.request("google_forms", mapOf("form_id" to "../responses")))
        assertNull(GoogleInfoPolicy.request("google_forms", mapOf("form_id" to "abc", "extra" to "1")))
        val good = GoogleInfoPolicy.request("google_forms", mapOf("form_id" to "aBc_123"))!!
        assertEquals("forms.googleapis.com", good.host)
        assertFalse(good.toString().contains("responses"))
    }

    @Test fun channelReadUsesMineAndSpaceListHasNoMessageEndpoint() {
        val yt = GoogleInfoPolicy.request("google_youtube", emptyMap())!!
        assertEquals("true", yt.queryParameter("mine"))
        assertEquals("/youtube/v3/channels", yt.encodedPath)
        assertEquals("/v1/spaces", GoogleInfoPolicy.request("google_chat", emptyMap())!!.encodedPath)
        assertNull(GoogleInfoPolicy.request("google_chat", mapOf("space" to "x")))
    }

    @Test fun formRenderingOmitsNotesAndResponses() {
        val input = JSONObject("""{"info":{"title":"Demo","description":"private"}, "items":[{"title":"Question","answer":"private"}],"responses":[{"email":"private"}]}""")
        val output = GoogleInfoPolicy.render("google_forms", input)
        assertTrue(output.contains("Question"))
        assertFalse(output.contains("private"))
    }

    @Test fun scopeSetsCannotReceiveWritePermissionOrAnotherServiceScope() {
        val service = GoogleInfoPolicy.Service.CHAT
        assertTrue(GoogleInfoPolicy.authorizedScopes(service, listOf(service.scope, "email")))
        assertFalse(GoogleInfoPolicy.authorizedScopes(service, listOf(service.scope, GoogleInfoPolicy.Service.YOUTUBE.scope)))
    }
}
