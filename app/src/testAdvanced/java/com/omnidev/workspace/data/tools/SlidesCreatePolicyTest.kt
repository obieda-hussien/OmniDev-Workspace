package com.omnidev.workspace.data.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SlidesCreatePolicyTest {
    @Test fun fixedEndpointUsesOnlyExactTitle() {
        assertEquals("https://slides.googleapis.com/v1/presentations?fields=presentationId%2Ctitle", SlidesCreatePolicy.createUrl.toString())
        assertEquals(setOf("title"), SlidesCreatePolicy.body("Quarterly review").keys().asSequence().toSet())
        assertEquals("Quarterly review", SlidesCreatePolicy.body("Quarterly review").getString("title"))
        for (value in listOf("A\nB", "A\u202eB", " prefixed", "X".repeat(201), "")) {
            assertNull(value, SlidesCreatePolicy.title(value))
        }
    }

    @Test fun receiptRequiresMatchingServerTitleAndValidStringId() {
        fun reply(id: Any, title: Any) = JSONObject().put("presentationId", id).put("title", title)
        assertEquals("id_AX-2", SlidesCreatePolicy.createdId(reply("id_AX-2", "Budget"), "Budget"))
        assertNull(SlidesCreatePolicy.createdId(reply("id_AX-2", "Changed"), "Budget"))
        assertNull(SlidesCreatePolicy.createdId(reply(123, "Budget"), "Budget"))
        assertNull(SlidesCreatePolicy.createdId(reply("id/link", "Budget"), "Budget"))
        assertNull(SlidesCreatePolicy.createdId(JSONObject(), "Budget"))
    }

    @Test fun absentGrantDoesNotPromptAndDeniedApprovalDoesNotDispatch() = runBlocking {
        var mutations = 0
        val absent = SlidesCreatePolicy.execute({ null }, { fail("Must not prompt"); true }) { mutations++; "ID" }
        val denied = SlidesCreatePolicy.execute({ "generation" }, { false }) { mutations++; "ID" }
        assertEquals(SlidesCreatePolicy.Outcome.PermissionRequired, absent)
        assertEquals(SlidesCreatePolicy.Outcome.NotApproved, denied)
        assertEquals(0, mutations)
    }

    @Test fun ambiguousDispatchNeverRetriesAndUsesCapturedGeneration() = runBlocking {
        var mutations = 0
        val state = SlidesCreatePolicy.execute({ "local-generation" }, { true }) {
            assertEquals("local-generation", it)
            mutations++
            throw java.io.IOException()
        }
        assertEquals(SlidesCreatePolicy.Outcome.Unverified, state)
        assertEquals(1, mutations)
    }
}
