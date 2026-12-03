package com.omnidev.workspace.data.auth

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DocsAppendPolicyTest {
    @Test fun readAndWriteScopesAreNotInterchangeable() {
        val email = GoogleEditorPolicy.EMAIL_SCOPE
        assertTrue(DocsAppendPolicy.acceptScopes(listOf(DocsAppendPolicy.WRITE_SCOPE, email)))
        assertFalse(DocsAppendPolicy.acceptScopes(listOf(GoogleEditorService.DOCS.scope, email)))
        assertFalse(GoogleEditorPolicy.acceptScopes(GoogleEditorService.DOCS, listOf(DocsAppendPolicy.WRITE_SCOPE, email)))
        assertFalse(DocsAppendPolicy.acceptScopes(listOf(DocsAppendPolicy.WRITE_SCOPE, email, GoogleEditorService.DOCS.scope)))
    }

    @Test fun invalidTextCannotBeSilentlyStrippedOrTruncated() {
        assertFalse(DocsAppendPolicy.validText("a\u0000b"))
        assertFalse(DocsAppendPolicy.validText("a\u202eb"))
        assertFalse(DocsAppendPolicy.validText("a\uE000b"))
        assertFalse(DocsAppendPolicy.validText("\uD800"))
        assertFalse(DocsAppendPolicy.validText("x".repeat(1201)))
        assertTrue(DocsAppendPolicy.validText("one\ntwo"))
    }

    @Test fun onlyTheApprovedRevisionIsWrittenAndDenialDoesNotDispatch() = runBlocking {
        val doc = DocsAppendPolicy.Target("AB_12", "Notes", "revision-1")
        val text = "\nexact text\n"
        var count = 0
        val blocked = DocsAppendPolicy.submit(doc, text, { false }) { _ -> count++; JSONObject() }
        assertEquals(DocsAppendPolicy.Outcome.NOT_APPROVED, blocked)
        assertEquals(0, count)
        val ok = DocsAppendPolicy.submit(doc, text, { preview ->
            preview.contains("AB_12") && preview.endsWith(text)
        }) { request ->
            count++
            assertEquals("revision-1", request.getJSONObject("writeControl").getString("requiredRevisionId"))
            val insert = request.getJSONArray("requests").getJSONObject(0).getJSONObject("insertText")
            assertEquals(text, insert.getString("text"))
            assertEquals(0, insert.getJSONObject("endOfSegmentLocation").length())
            JSONObject("""{"documentId":"AB_12","replies":[{}],"writeControl":{"requiredRevisionId":"revision-2"}}""")
        }
        assertEquals(DocsAppendPolicy.Outcome.CONFIRMED, ok)
        assertEquals(1, count)
    }

    @Test fun ambiguousResponseIsNotRetriedOrReportedAsSuccess() = runBlocking {
        val target = DocsAppendPolicy.Target("AB_12", "Notes", "rev")
        var count = 0
        val result = DocsAppendPolicy.submit(target, "body", { true }) {
            count++
            throw java.io.IOException()
        }
        assertEquals(DocsAppendPolicy.Outcome.UNVERIFIED, result)
        assertEquals(1, count)
        assertFalse(DocsAppendPolicy.confirms(target, JSONObject("""{"documentId":"other","replies":[{}]}""")))
    }

    @Test fun creatingBlankDocumentRequiresExactTitleAndDoesNotRepeatOnUncertainty() = runBlocking {
        assertFalse(DocsAppendPolicy.validTitle("bad\nname"))
        assertFalse(DocsAppendPolicy.validTitle("x".repeat(141)))
        val title = "New notes"
        var count = 0
        val denied = DocsAppendPolicy.create(title, { false }) { count++; JSONObject() }
        assertEquals(DocsAppendPolicy.Creation(DocsAppendPolicy.Outcome.NOT_APPROVED), denied)
        assertEquals(0, count)
        val created = DocsAppendPolicy.create(title, { it.endsWith(title) }) { body ->
            count++
            assertEquals(setOf("title"), body.keys().asSequence().toSet())
            assertEquals(title, body.getString("title"))
            JSONObject().put("title", title).put("documentId", "New_doc")
        }
        assertEquals(DocsAppendPolicy.Creation(DocsAppendPolicy.Outcome.CONFIRMED, "New_doc"), created)
        val ambiguous = DocsAppendPolicy.create(title, { true }) {
            count++
            JSONObject().put("title", "other").put("documentId", "New_doc")
        }
        assertEquals(DocsAppendPolicy.Creation(DocsAppendPolicy.Outcome.UNVERIFIED), ambiguous)
        assertEquals(2, count)
    }
}
