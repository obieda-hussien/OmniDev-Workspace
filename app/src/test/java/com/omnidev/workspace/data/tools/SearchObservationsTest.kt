package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #550: a search that matched nothing is an empty observation, not a failed tool call. */
class SearchObservationsTest {

    @Test fun `a zero-result search is not an error`() {
        val result = SearchObservations.noResults("Orion Lab")
        assertFalse(result.isError)
        assertEquals("NO_MATCHES", result.classification)
        assertTrue(result.output, result.output.startsWith("NO_MATCHES"))
        assertTrue(result.output, result.output.contains("Orion Lab"))
        assertTrue(result.output, result.output.contains("not proof the topic is absent"))
    }

    @Test fun `deep research names its own tool and stays a success`() {
        val result = SearchObservations.noResults("Orion Lab", "web_search_deep")
        assertFalse(result.isError)
        assertTrue(result.output, result.output.contains("web_search_deep"))
        assertFalse(result.output, result.output.contains("web_search ran"))
    }

    @Test fun `an empty search is recognised as an empty observation`() {
        assertTrue(ToolExecutionSemantics.isEmptyObservation(SearchObservations.noResults("Orion Lab").output))
    }

    @Test fun `normalising keeps it a success and reports the class`() {
        val normalized = ToolExecutionSemantics.normalize("web_search", SearchObservations.noResults("Orion Lab"))
        assertFalse(normalized.isError)
        assertEquals("NO_MATCHES", normalized.classification)
        assertTrue(normalized.output, normalized.output.contains("status=PASS"))
        assertTrue(normalized.output, normalized.output.contains("class=NO_MATCHES"))
    }

    @Test fun `a search that reached no provider is a retryable failure, not an empty result`() {
        val result = SearchObservations.unreachable("Orion Lab")
        assertTrue(result.isError)
        assertEquals(ToolExecutionSemantics.TRANSIENT_CLASSIFICATION, result.classification)
        assertTrue(result.retryable)
        assertFalse(result.output, result.output.startsWith("NO_MATCHES"))
        assertTrue(result.output, result.output.contains("nothing was searched"))
    }

    @Test fun `a real outage from the same tool is still a retryable transient failure`() {
        val normalized = ToolExecutionSemantics.normalize(
            "web_search", ToolExecutionResult("HTTP 503 Service Unavailable", isError = true)
        )
        assertTrue(normalized.isError)
        assertEquals(ToolExecutionSemantics.TRANSIENT_CLASSIFICATION, normalized.classification)
        assertTrue(normalized.retryable)
    }
}
