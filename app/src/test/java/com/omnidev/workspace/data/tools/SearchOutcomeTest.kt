package com.omnidev.workspace.data.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #550: a total provider outage and a genuine empty result must not look the same. */
class SearchOutcomeTest {

    private fun hit(title: String) = WebSearchHit(title, "https://example.test/$title", "snippet", "Example")

    @Test fun `every provider failing is not an empty result`() {
        val outage = SearchOutcome(emptyList(), providersAsked = 6, providersFailed = 6)
        assertTrue(outage.allProvidersFailed)
        assertFalse(outage.matchedNothing)
    }

    @Test fun `one provider answering is enough to call it an empty result`() {
        val empty = SearchOutcome(emptyList(), providersAsked = 6, providersFailed = 5)
        assertFalse(empty.allProvidersFailed)
        assertTrue(empty.matchedNothing)
    }

    @Test fun `hits are never an empty result, whatever failed`() {
        val partial = SearchOutcome(listOf(hit("Orion")), providersAsked = 6, providersFailed = 5)
        assertFalse(partial.allProvidersFailed)
        assertFalse(partial.matchedNothing)
    }

    @Test fun `a search that asked nobody proves nothing either way`() {
        val none = SearchOutcome(emptyList(), providersAsked = 0, providersFailed = 0)
        assertFalse(none.allProvidersFailed)
        assertTrue(none.matchedNothing)
    }
}
