package com.omnidev.workspace.data.tools

import org.junit.Assert.*
import org.junit.Test

class BrowserRendererBudgetTest {
    private fun tab(id: String, time: Long, active: Boolean = false, attached: Boolean = false, loading: Boolean = false, busy: Boolean = false) =
        BrowserRendererBudget.Candidate(id, time, active, attached, loading, busy)

    @Test fun `least recently used eligible renderer is selected`() {
        assertEquals("old", BrowserRendererBudget.evictionCandidate(listOf(
            tab("visible", 1, attached = true), tab("active", 2, active = true),
            tab("loading", 3, loading = true), tab("busy", 4, busy = true),
            tab("new", 20), tab("old", 10)
        )))
    }

    @Test fun `in use renderers are never evicted`() {
        assertNull(BrowserRendererBudget.evictionCandidate(listOf(
            tab("active", 1, active = true), tab("busy", 2, busy = true),
            tab("visible", 3, attached = true), tab("loading", 4, loading = true)
        )))
    }
}
