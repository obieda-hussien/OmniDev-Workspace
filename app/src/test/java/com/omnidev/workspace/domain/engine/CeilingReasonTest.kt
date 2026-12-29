package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The reason a run gives when the ceiling refuses its next request. The order is the point: the source
 * closest to the cause wins, and a run that knows nothing says nothing rather than inventing one.
 */
class CeilingReasonTest {
    @Test fun `planning's own diagnostic comes first`() {
        assertEquals(
            "planning said MALFORMED_JSON",
            CeilingReason.of("MALFORMED_JSON", RuntimeNotice.ToolFailure("open_app", "not installed", false), "a draft")
        )
    }

    @Test fun `a step failure is the reason when planning had none`() {
        assertEquals(
            "the last step failed: open_app: not installed",
            CeilingReason.of(null, RuntimeNotice.ToolFailure("open_app", "not installed", false), "a draft")
        )
    }

    @Test fun `the last refused answer is the reason when nothing else is set`() {
        assertEquals(
            "the last answer it refused was about the finish gate wanted evidence",
            CeilingReason.of("  ", null, "the finish gate wanted evidence")
        )
    }

    @Test fun `a run that knows nothing says nothing`() {
        assertNull(CeilingReason.of(null, null, "   "))
    }

    @Test fun `a spent recovery budget still names the tool that failed`() {
        assertEquals(
            "the last step failed: read_file: permission denied",
            CeilingReason.of(
                null,
                RuntimeNotice.Exhausted(RuntimeNotice.ToolFailure("read_file", "permission denied", false)),
                null
            )
        )
    }

    @Test fun `a notice with no detail is still a reason`() {
        assertEquals(
            "the last step failed: Android refused the step for a missing permission",
            CeilingReason.of(null, RuntimeNotice.Permission, null)
        )
    }
}
