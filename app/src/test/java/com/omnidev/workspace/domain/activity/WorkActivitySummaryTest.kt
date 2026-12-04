package com.omnidev.workspace.domain.activity

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkActivitySummaryTest {
    @Test fun recognizesOnlyPersistedStatesAndNeverInventsSuccess() {
        val summary = summarizeWorkActivity(sequenceOf("RUNNING", "RUNNING", "RECOVERING",
            "WAITING_NETWORK", "COMPLETED", "FAILED", "CANCELLED", "OTHER", " completed "))
        assertEquals(WorkActivitySummary(2, 1, 1, 1, 1, 1, 2), summary)
    }

    @Test fun anEmptyStoreHasNoRecordedRuns() {
        assertEquals(WorkActivitySummary(), summarizeWorkActivity(emptySequence()))
    }
}
