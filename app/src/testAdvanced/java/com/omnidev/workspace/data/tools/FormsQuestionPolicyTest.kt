package com.omnidev.workspace.data.tools

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FormsQuestionPolicyTest {
    @Test fun onlyExactPrivateDraftQuestionIsEligible() {
        val approved = FormsQuestionPolicy.select(form(), "draft", "q1")!!
        assertEquals("Draft", approved.formTitle)
        assertEquals("First question", approved.questionTitle)
        assertEquals(1, approved.index)
        assertNull(FormsQuestionPolicy.select(form(true), "draft", "q1"))
        assertNull(FormsQuestionPolicy.select(form(false, true), "draft", "q1"))
        assertNull(FormsQuestionPolicy.select(form(), "other", "q1"))
        assertNull(FormsQuestionPolicy.select(form(), "draft", "heading"))
        assertNull(FormsQuestionPolicy.select(form().apply { remove("revisionId") }, "draft", "q1"))
    }

    @Test fun deleteRequestUsesOnlyApprovedIndexAndExactRevision() {
        val approved = FormsQuestionPolicy.select(form(), "draft", "q1")!!
        val body = FormsQuestionPolicy.deleteBody(approved)
        assertEquals("rev", body.getJSONObject("writeControl").getString("requiredRevisionId"))
        val requests = body.getJSONArray("requests")
        assertEquals(1, requests.length())
        assertEquals(1, requests.getJSONObject(0).getJSONObject("deleteItem").getJSONObject("location").getInt("index"))
        assertFalse(FormsQuestionPolicy.verifiedDeletion(form(), approved))
        assertTrue(FormsQuestionPolicy.verifiedDeletion(form().apply {
            put("revisionId", "rev-new")
            getJSONArray("items").remove(1)
        }, approved))
        assertFalse(FormsQuestionPolicy.verifiedDeletion(form(true).apply {
            put("revisionId", "rev-new")
            getJSONArray("items").remove(1)
        }, approved))
    }

    @Test fun readExposesOnlyTitleAndValidatedItemId() {
        val form = form().put("responses", "not-for-agent")
        val items = form.getJSONArray("items")
        items.getJSONObject(0).put("itemId", "ab/cd")
        val rendered = GoogleInfoPolicy.render("google_forms", form)
        assertFalse(rendered.contains("not-for-agent"))
        assertFalse(rendered.contains("ab/cd"))
        assertTrue(rendered.contains("\"item_id\":\"q1\""))
        assertEquals("info(title),items(itemId,title)",
            GoogleInfoPolicy.request("google_forms", mapOf("form_id" to "draft"))!!.queryParameter("fields"))
    }

    private fun form(published: Boolean = false, accepting: Boolean = false) = JSONObject("""
        {"formId":"draft","revisionId":"rev","info":{"title":"Draft"},
        "publishSettings":{"publishState":{"isPublished":$published,"isAcceptingResponses":$accepting}},
        "items":[{"itemId":"heading","title":"Heading","textItem":{}},
        {"itemId":"q1","title":"First question","questionItem":{"question":{"questionId":"qid","textQuestion":{}}}}]}
    """.trimIndent())
}
